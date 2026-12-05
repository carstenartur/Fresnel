package org.fresnel.measurement.photometry;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Opt-in two-ring calibration patterns and the corresponding linear, camera-frame light matrix. */
public final class RobustLightBundle {
    private RobustLightBundle() {}

    public static byte[] generate(DisplayGeometry geometry) {
        var bytes = new ByteArrayOutputStream();
        try (var archive = new ZipOutputStream(bytes)) {
            var lights = new StringBuilder("id\tx\ty\tz\n");
            var patterns = new StringBuilder("id\tscreenXmm\tscreenYmm\tdiameterMm\tpixelSha256\n");
            var hashes = new HashSet<String>();

            for (String reference : new String[]{"dark", "flat"}) {
                entry(archive, reference + ".png");
                archive.write(DisplayIlluminationSequenceGenerator.png(geometry, reference));
                archive.closeEntry();
            }
            for (int i = 0; i < 8; i++) {
                boolean inner = i < 4;
                String id = (inner ? "inner-" : "outer-") + (i % 4 + 1);
                double radius = inner ? 0.23 : 0.40;
                double angle = StrictMath.toRadians(90 * (i % 4) + (inner ? 0 : 28));
                var pattern = DisplayIlluminationSequenceGenerator.directional(geometry, id,
                        radius * geometry.screenWidthMm() * StrictMath.cos(angle),
                        radius * geometry.screenHeightMm() * StrictMath.sin(angle));
                byte[] pixels = DisplayIlluminationSequenceGenerator.raster(geometry, pattern);
                String hash = DisplayIlluminationSequenceGenerator.pixelHash(geometry, pixels);
                if (!hasLitPixel(pixels) || !hashes.add(hash))
                    throw new IllegalArgumentException("The screen raster cannot resolve all eight light patches. Increase its resolution.");
                entry(archive, id + ".png");
                DisplayIlluminationSequenceGenerator.writePng(geometry, pixels, archive);
                archive.closeEntry();
                var direction = pattern.direction();
                double weight = pattern.relativeIntensity();
                lights.append(String.format(Locale.ROOT, "%s\t%.9f\t%.9f\t%.9f\n", id,
                        weight * direction.x(), weight * direction.y(), weight * direction.z()));
                patterns.append(id).append('\t').append(pattern.screenXmm()).append('\t')
                        .append(pattern.screenYmm()).append('\t').append(pattern.diameterMm()).append('\t')
                        .append(hash).append('\n');
            }
            writeText(archive, "lights.tsv", lights.toString());
            writeText(archive, "patterns.tsv", patterns.toString());
            writeText(archive, "setup.txt", "display-photometric-stereo/two-ring-1\n" + geometry + "\n");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    private static boolean hasLitPixel(byte[] pixels) {
        for (byte sample : pixels) if (sample != 0) return true;
        return false;
    }

    private static void entry(ZipOutputStream archive, String name) throws IOException {
        var entry = new ZipEntry(name);
        entry.setTimeLocal(LocalDateTime.of(2000, 1, 1, 0, 0));
        archive.putNextEntry(entry);
    }

    private static void writeText(ZipOutputStream archive, String name, String contents) throws IOException {
        entry(archive, name);
        archive.write(contents.getBytes(StandardCharsets.UTF_8));
        archive.closeEntry();
    }
}
