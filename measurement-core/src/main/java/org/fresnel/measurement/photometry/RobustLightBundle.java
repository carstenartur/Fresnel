package org.fresnel.measurement.photometry;

import de.regelsuche.sdk.optimization.MeasurementPlanning;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.MathContext;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.HexFormat;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Opt-in two-ring calibration patterns and the corresponding linear, camera-frame light matrix. */
public final class RobustLightBundle {
    public static final String VERSION = "display-photometric-stereo/robust-six-1";

    /** The six actual captures, exact matrix and planner evidence used by the scanner. */
    public record Plan(DisplayIlluminationSequenceGenerator.Manifest manifest,
                       List<MeasurementPlanning.Light> lights, String worstInverseInfinityNorm,
                       long subsets, long robust) {
        public Plan { lights = List.copyOf(lights); }
    }

    private RobustLightBundle() {}

    /** Ambient is fitted by the four-parameter model, so this sequence needs no separate dark frame. */
    public static Plan plan(DisplayGeometry geometry) {
        var candidates = new ArrayList<MeasurementPlanning.Light>();
        var patterns = new ArrayList<DisplayIlluminationSequenceGenerator.Pattern>();
        var hashes = new HashSet<String>();
        for (int i = 0; i < 8; i++) {
            var pattern = candidatePattern(geometry, i);
            byte[] pixels = DisplayIlluminationSequenceGenerator.raster(geometry, pattern);
            String hash = DisplayIlluminationSequenceGenerator.pixelHash(geometry, pixels);
            if (!hasLitPixel(pixels) || !hashes.add(hash))
                throw new IllegalArgumentException("The screen raster cannot resolve all eight light patches. Increase its resolution.");
            patterns.add(new DisplayIlluminationSequenceGenerator.Pattern(pattern.id(), pattern.role(),
                    pattern.screenXmm(), pattern.screenYmm(), pattern.diameterMm(), pattern.direction(),
                    pattern.relativeIntensity(), hash));
            candidates.add(light(pattern));
        }
        var search = MeasurementPlanning.selectLights(candidates);
        var best = search.best().orElseThrow(() -> new IllegalArgumentException("NO_ROBUST_PLAN"));
        var selected = patterns.stream().filter(p -> best.lightIds().contains(p.id())).toList();
        MessageDigest hash;
        try { hash = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
        hash.update((VERSION + "\n" + geometry + "\n").getBytes(StandardCharsets.UTF_8));
        for (var pattern : selected) {
            hash.update((pattern.id() + "\n" + pattern.pixelSha256() + "\n").getBytes(StandardCharsets.UTF_8));
        }
        // A conservative condition bound for the augmented four-column matrix, not the legacy
        // three-column spectral condition number. The exact amplification bound is exposed separately.
        double maximumRow = best.lights().stream().mapToDouble(l -> 1 + Math.abs(value(l.x()))
                + Math.abs(value(l.y())) + Math.abs(value(l.z()))).max().orElseThrow();
        var manifest = new DisplayIlluminationSequenceGenerator.Manifest(VERSION,
                HexFormat.of().formatHex(hash.digest()),
                "Screen centers: right/up as seen facing the monitor. Normals: camera image right/up, +Z toward camera.",
                geometry, maximumRow * value(best.worstInverseInfinityNorm()), selected);
        return new Plan(manifest, best.lights(), best.worstInverseInfinityNorm().toString(), search.subsets(), search.robust());
    }

    /** Render the same two-ring raster as the archive and executable plan. */
    public static byte[] png(DisplayGeometry geometry, String patternId) {
        if ("dark".equals(patternId) || "flat".equals(patternId))
            return DisplayIlluminationSequenceGenerator.png(geometry, patternId);
        for (int i = 0; i < 8; i++) {
            var pattern = candidatePattern(geometry, i);
            if (!pattern.id().equals(patternId)) continue;
            try (var out = new ByteArrayOutputStream()) {
                DisplayIlluminationSequenceGenerator.writePng(geometry,
                        DisplayIlluminationSequenceGenerator.raster(geometry, pattern), out);
                return out.toByteArray();
            } catch (IOException e) { throw new UncheckedIOException(e); }
        }
        throw new IllegalArgumentException("Unknown illumination pattern: " + patternId);
    }

    public static byte[] generate(DisplayGeometry geometry) {
        var bytes = new ByteArrayOutputStream();
        try (var archive = new ZipOutputStream(bytes)) {
            var lights = new StringBuilder("id\tx\ty\tz\n");
            var patterns = new StringBuilder("id\tscreenXmm\tscreenYmm\tdiameterMm\tpixelSha256\n");
            var hashes = new HashSet<String>();
            var candidates = new ArrayList<MeasurementPlanning.Light>();

            for (String reference : new String[]{"dark", "flat"}) {
                entry(archive, reference + ".png");
                archive.write(DisplayIlluminationSequenceGenerator.png(geometry, reference));
                archive.closeEntry();
            }
            for (int i = 0; i < 8; i++) {
                var pattern = candidatePattern(geometry, i);
                String id = pattern.id();
                byte[] pixels = DisplayIlluminationSequenceGenerator.raster(geometry, pattern);
                String hash = DisplayIlluminationSequenceGenerator.pixelHash(geometry, pixels);
                if (!hasLitPixel(pixels) || !hashes.add(hash))
                    throw new IllegalArgumentException("The screen raster cannot resolve all eight light patches. Increase its resolution.");
                entry(archive, id + ".png");
                DisplayIlluminationSequenceGenerator.writePng(geometry, pixels, archive);
                archive.closeEntry();
                var direction = pattern.direction();
                double weight = pattern.relativeIntensity();
                String x = coefficient(weight * direction.x());
                String y = coefficient(weight * direction.y());
                String z = coefficient(weight * direction.z());
                lights.append(id).append('\t').append(x).append('\t').append(y).append('\t').append(z).append('\n');
                candidates.add(MeasurementPlanning.Light.decimal(id, new BigDecimal(x), new BigDecimal(y), new BigDecimal(z)));
                patterns.append(id).append('\t').append(pattern.screenXmm()).append('\t')
                        .append(pattern.screenYmm()).append('\t').append(pattern.diameterMm()).append('\t')
                        .append(hash).append('\n');
            }
            writeText(archive, "lights.tsv", lights.toString());
            writeText(archive, "plan.tsv", selectPlan(candidates));
            writeText(archive, "patterns.tsv", patterns.toString());
            writeText(archive, "setup.txt", "display-photometric-stereo/two-ring-1\n" + geometry + "\n");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    private static String coefficient(double value) {
        return String.format(Locale.ROOT, "%.9f", value);
    }

    private static DisplayIlluminationSequenceGenerator.Pattern candidatePattern(DisplayGeometry geometry, int i) {
        boolean inner = i < 4;
        String id = (inner ? "inner-" : "outer-") + (i % 4 + 1);
        double radius = inner ? .23 : .40;
        double angle = StrictMath.toRadians(90 * (i % 4) + (inner ? 0 : 28));
        return DisplayIlluminationSequenceGenerator.directional(geometry, id,
                radius * geometry.screenWidthMm() * StrictMath.cos(angle),
                radius * geometry.screenHeightMm() * StrictMath.sin(angle));
    }

    private static MeasurementPlanning.Light light(DisplayIlluminationSequenceGenerator.Pattern pattern) {
        return MeasurementPlanning.Light.decimal(pattern.id(),
                new BigDecimal(coefficient(pattern.relativeIntensity() * pattern.direction().x())),
                new BigDecimal(coefficient(pattern.relativeIntensity() * pattern.direction().y())),
                new BigDecimal(coefficient(pattern.relativeIntensity() * pattern.direction().z())));
    }

    private static double value(MeasurementPlanning.Ratio ratio) {
        return new BigDecimal(ratio.numerator()).divide(new BigDecimal(ratio.denominator()), MathContext.DECIMAL128).doubleValue();
    }

    private static String selectPlan(List<MeasurementPlanning.Light> candidates) {
        var result = MeasurementPlanning.selectLights(candidates);
        var plan = new StringBuilder("status\t").append(result.best().isPresent() ? "OPTIMUM" : "NO_ROBUST_PLAN")
                .append("\nsubsets\t").append(result.subsets())
                .append("\nrobust\t").append(result.robust()).append('\n');
        result.best().ifPresent(best -> {
            plan.append("worstInverseInfinityNorm\t").append(best.worstInverseInfinityNorm()).append('\n');
            for (var id : best.lightIds()) plan.append("light\t").append(id).append('\n');
        });
        return plan.toString();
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
