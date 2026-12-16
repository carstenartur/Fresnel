package org.fresnel.measurement.photometry;

import org.junit.jupiter.api.Test;
import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.zip.ZipInputStream;
import static org.junit.jupiter.api.Assertions.*;

class RobustLightBundleTest {
    private final DisplayGeometry centered = new DisplayGeometry(500,300,360,240,450,0,0,8,12,200,2.2);

    @Test void archiveContainsProjectableDiscsAndTheirCameraFrameCoefficients() throws Exception {
        var files = unpack(RobustLightBundle.generate(centered));
        assertEquals(14, files.size());
        assertTrue(files.containsKey("plan.tsv"));
        assertTrue(files.containsKey("dark.png"));
        assertTrue(files.containsKey("flat.png"));
        assertTrue(new String(files.get("setup.txt"), StandardCharsets.UTF_8).contains("objectDistanceMm=450.0"));
        var rows = new String(files.get("lights.tsv"), StandardCharsets.UTF_8).lines().toList();
        assertEquals("id\tx\ty\tz", rows.getFirst());
        assertEquals(9, rows.size());
        var projections = new String(files.get("patterns.tsv"), StandardCharsets.UTF_8).lines().skip(1).toList();
        var unique = new HashSet<String>();
        for (int i = 0; i < projections.size(); i++) {
            String[] pattern = projections.get(i).split("\t");
            String[] light = rows.get(i + 1).split("\t");
            assertEquals(pattern[0], light[0]);
            assertTrue(unique.add(pattern[4]));
            double sx = Double.parseDouble(pattern[1]), sy = Double.parseDouble(pattern[2]);
            var image = ImageIO.read(new ByteArrayInputStream(files.get(light[0] + ".png")));
            assertEquals(centered.widthPx(), image.getWidth());
            assertEquals(centered.heightPx(), image.getHeight());
            var pixels = new byte[image.getWidth()*image.getHeight()];
            for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++) {
                double dx = ((x + .5) / image.getWidth() - .5) * centered.screenWidthMm() - sx;
                double dy = (.5 - (y + .5) / image.getHeight()) * centered.screenHeightMm() - sy;
                int gray = image.getRaster().getSample(x, y, 0);
                assertEquals(StrictMath.hypot(dx, dy) < Double.parseDouble(pattern[3]) / 2 ? 255 : 0, gray);
                pixels[y*image.getWidth()+x] = (byte) gray;
            }
            assertEquals(pattern[4], DisplayIlluminationSequenceGenerator.pixelHash(centered, pixels));
            double d = centered.objectDistanceMm();
            double distance = StrictMath.sqrt(sx*sx + sy*sy + d*d);
            double intensity = StrictMath.pow(d / distance, 3);
            assertEquals(-sx/distance*intensity, Double.parseDouble(light[1]), 5.01e-10);
            assertEquals(sy/distance*intensity, Double.parseDouble(light[2]), 5.01e-10);
            assertEquals(d/distance*intensity, Double.parseDouble(light[3]), 5.01e-10);
        }
        assertEquals(8, unique.size());
    }

    @Test void cameraRotationChangesMatrixAndPreservesPatternsAndDefaultSequenceIdentity() throws Exception {
        var uphill = new DisplayGeometry(500,300,360,240,450,0,150,8,12,200,2.2);
        var a = unpack(RobustLightBundle.generate(centered));
        var b = unpack(RobustLightBundle.generate(uphill));
        assertArrayEquals(a.get("patterns.tsv"), b.get("patterns.tsv"));
        assertFalse(java.util.Arrays.equals(a.get("lights.tsv"), b.get("lights.tsv")));
        var original = new DisplayGeometry(500,300,120,80,450,0,150,8,12,200,2.2);
        assertEquals("da0296e0eec8997d747c70885982a4a4d03b7473ddaa47f4bba3cca693993f07",
                DisplayIlluminationSequenceGenerator.generate(original).sequenceId());
        assertArrayEquals(RobustLightBundle.generate(original), RobustLightBundle.generate(original));
    }

    @Test void rejectsUndersampledDiscs() {
        var coarse = new DisplayGeometry(500,100,64,64,300,0,0,8,4,200,2.2);
        assertThrows(IllegalArgumentException.class, () -> RobustLightBundle.generate(coarse));
    }

    @Test void executablePlanUsesExactlyTheSelectedArchiveLightsAndMatchingRasters() throws Exception {
        var archive = unpack(RobustLightBundle.generate(centered));
        var plan = RobustLightBundle.plan(centered);
        var selected = new String(archive.get("plan.tsv"), StandardCharsets.UTF_8).lines()
                .filter(line -> line.startsWith("light\t")).map(line -> line.substring(6)).toList();
        assertEquals(6, plan.manifest().patterns().size());
        assertEquals(selected, plan.lights().stream().map(de.regelsuche.sdk.optimization.MeasurementPlanning.Light::id).toList());
        assertEquals(selected, plan.manifest().patterns().stream().map(DisplayIlluminationSequenceGenerator.Pattern::id).toList());
        assertEquals(28, plan.subsets());
        assertTrue(plan.robust() > 0);
        for (var pattern : plan.manifest().patterns()) {
            assertArrayEquals(archive.get(pattern.id() + ".png"), RobustLightBundle.png(centered, pattern.id()));
            assertNotNull(pattern.pixelSha256());
        }
        assertArrayEquals(archive.get("dark.png"), RobustLightBundle.png(centered, "dark"));
        assertThrows(IllegalArgumentException.class, () -> RobustLightBundle.png(centered, "light-01"));
    }

    @Test void robustSequenceIdentityIncludesCalibrationAndDiffersFromLegacySequence() {
        var first = RobustLightBundle.plan(centered);
        assertEquals(first, RobustLightBundle.plan(centered));
        var moved = new DisplayGeometry(500,300,360,240,450,0,50,8,12,200,2.2);
        assertNotEquals(first.manifest().sequenceId(), RobustLightBundle.plan(moved).manifest().sequenceId());
        assertNotEquals(first.manifest().sequenceId(), DisplayIlluminationSequenceGenerator.generate(centered).sequenceId());
    }

    private static Map<String, byte[]> unpack(byte[] bytes) throws IOException {
        var files = new HashMap<String, byte[]>();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry())
                assertNull(files.put(entry.getName(), zip.readAllBytes()));
        }
        return files;
    }
}
