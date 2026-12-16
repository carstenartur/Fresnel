package org.fresnel.measurement.photometry;

import static org.junit.jupiter.api.Assertions.*;

import de.regelsuche.sdk.optimization.MeasurementPlanning;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/** Reproducible, opt-in measurement: mvn -pl measurement-core -am -Dfresnel.photometry.benchmark=true test. */
@EnabledIfSystemProperty(named = "fresnel.photometry.benchmark", matches = "true")
class RobustPhotometryBenchmarkTest {
    private static final DisplayGeometry GEOMETRY = new DisplayGeometry(500, 300, 360, 240, 450, 0, 0, 8, 12, 200, 2.2);

    @Test void measureSyntheticEightBitCameraGammaInputsWithoutRoundingSdkReadings() throws IOException {
        var lights = RobustLightBundle.plan(GEOMETRY).lights();
        var truth = truth(64);
        for (int p = 0; p < 64; p++) {
            truth[1][p] = new BigDecimal("0.10").add(BigDecimal.valueOf(p, 3)).doubleValue();
            truth[3][p] = new BigDecimal("0.35").add(BigDecimal.valueOf(p, 3)).doubleValue();
        }
        double[][] raw = frames(lights, truth, 1, false);
        int longestDecimal = 0;
        for (double[] frame : raw) for (int p = 0; p < frame.length; p++) {
            long encoded = Math.round(255*Math.pow(frame[p], 1/2.2));
            frame[p] = Math.pow(encoded/255.0, 2.2);
            longestDecimal = Math.max(longestDecimal, BigDecimal.valueOf(frame[p]).precision());
        }
        long start = System.nanoTime();
        var result = RobustPhotometry.reconstruct(lights, 8, 8, raw,
                new RobustPhotometry.Options(.005, 64, 120_000, 2_000_000), () -> false);
        var output = summary(result, System.nanoTime() - start);
        output.put("provenance", "SYNTHETIC_8BIT_GAMMA_QUANTIZATION_NO_OPTICAL_MEASUREMENTS");
        output.put("sdk", RegelsucheSdk.coordinates());
        output.put("gamma", 2.2); output.put("errorTolerance", .005);
        output.put("maximumInputDecimalPrecision", longestDecimal);
        output.put("pixels", 64); output.put("truth", truth); output.put("frames", raw);
        int contained = 0;
        for (int p = 0; p < 64; p++) {
            boolean inside = true;
            for (int c = 0; c < 4; c++) inside &= result.lower()[c][p] <= truth[c][p] && result.upper()[c][p] >= truth[c][p];
            if (inside) contained++;
        }
        output.put("truthContainedPixels", contained);
        assertEquals(64, contained);
        assertTrue(longestDecimal >= 16);
        Files.writeString(Path.of("target", "robust-photometry-camera-benchmark.json"), json(output) + "\n", StandardCharsets.UTF_8);
    }

    @Test void compareKnownSyntheticModelsAndMeasureDistinctPixelsAtIncreasingSizes() throws IOException {
        var plan = RobustLightBundle.plan(GEOMETRY);
        List<MeasurementPlanning.Light> lights = plan.lights();
        var output = new LinkedHashMap<String, Object>();
        output.put("provenance", "SYNTHETIC_LINEAR_MODEL_NO_OPTICAL_MEASUREMENTS");
        output.put("sdk", RegelsucheSdk.coordinates());
        output.put("javaVersion", System.getProperty("java.version"));
        output.put("processors", Runtime.getRuntime().availableProcessors());
        output.put("parallelism", 1);
        output.put("geometry", Map.of("screenWidthMm", 500, "screenHeightMm", 300, "objectDistanceMm", 450,
                "cameraOffsetXmm", 0, "cameraOffsetYmm", 0, "cameraGamma", 2.2));
        output.put("selectedLights", lights.stream().map(l -> Map.of("id", l.id(), "x", decimal(l.x()),
                "y", decimal(l.y()), "z", decimal(l.z()))).toList());
        output.put("worstInverseInfinityNorm", plan.worstInverseInfinityNorm());
        output.put("midpointMeaning", "Illustrative center of coordinate bounds; not necessarily a feasible model");
        var comparisons = new ArrayList<Map<String, Object>>();
        for (String name : List.of("clean_exact", "single_outlier_exact", "single_outlier_bounded_noise", "two_outliers_exact")) {
            int corruption = name.startsWith("two") ? 2 : name.startsWith("single") ? 1 : 0;
            boolean noisy = name.endsWith("noise");
            double[][] truth = truth(16);
            double[][] frames = frames(lights, truth, corruption, noisy);
            long start = System.nanoTime();
            var result = RobustPhotometry.reconstruct(lights, 4, 4, frames,
                    new RobustPhotometry.Options(noisy ? .0005 : 0, 16, 120_000, 2_000_000), () -> false);
            var row = summary(result, System.nanoTime() - start);
            row.put("name", name); row.put("width", 4); row.put("height", 4);
            row.put("truth", truth); row.put("frames", frames); row.put("errorTolerance", noisy ? .0005 : 0);
            row.put("lower", result.lower()); row.put("upper", result.upper()); row.put("normals", result.normals());
            row.put("ambient", result.ambient()); row.put("albedo", result.albedo()); row.put("status", result.status());
            row.put("outlierMask", result.outlierMask());
            double maximumError = 0, maximumAngle = 0;
            int contained = 0;
            for (int p = 0; p < 16; p++) {
                if (!"VALID".equals(result.status()[p]) && !"AMBIGUOUS".equals(result.status()[p])) continue;
                boolean inside = true;
                for (int c = 0; c < 4; c++) {
                    inside &= result.lower()[c][p] <= truth[c][p] && result.upper()[c][p] >= truth[c][p];
                    maximumError = Math.max(maximumError, Math.abs((result.lower()[c][p]+result.upper()[c][p])/2 - truth[c][p]));
                }
                if (inside) contained++;
                if ("VALID".equals(result.status()[p])) {
                    double length = Math.hypot(Math.hypot(truth[1][p], truth[2][p]), truth[3][p]);
                    double dot = 0;
                    for (int c = 0; c < 3; c++) dot += truth[c+1][p]/length * result.normals()[3*p+c];
                    maximumAngle = Math.max(maximumAngle, Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, dot)))));
                }
            }
            row.put("truthContainedPixels", contained); row.put("maximumCoefficientMidpointError", maximumError);
            row.put("maximumNormalAngleDegrees", maximumAngle); comparisons.add(row);
            if (corruption <= 1) assertEquals(16, contained, name);
            if (corruption <= 1 && !noisy) assertTrue(maximumError < 1e-10, name);
        }
        output.put("comparisonCases", comparisons);
        // Warm both exact and nonzero-tolerance paths before reporting scaling. No pixel cache is used.
        for (double tolerance : new double[]{0, .001})
            RobustPhotometry.reconstruct(lights, 4, 4, frames(lights, truth(16), 1, false),
                    new RobustPhotometry.Options(tolerance, 16, 120_000, 2_000_000), () -> false);
        var scales = new ArrayList<Map<String, Object>>();
        for (double tolerance : new double[]{0, .001}) for (int side : new int[]{16, 32, 64}) {
            double[][] frames = frames(lights, truth(side*side), 1, false);
            long start = System.nanoTime();
            var result = RobustPhotometry.reconstruct(lights, side, side, frames,
                    new RobustPhotometry.Options(tolerance, side*side, 120_000, 2_000_000), () -> false);
            var row = summary(result, System.nanoTime() - start);
            row.put("side", side); row.put("requestedPixels", side*side); row.put("errorTolerance", tolerance);
            if (result.processedPixels() > 0) row.put("extrapolated20MegapixelSeconds",
                    result.elapsedMillis()/1000.0/result.processedPixels()*20_000_000);
            scales.add(row);
            System.out.printf(java.util.Locale.ROOT, "ROBUST_SYNTHETIC side=%d epsilon=%.4f processed=%d valid=%d ms=%d work=%d termination=%s%n",
                    side, tolerance, result.processedPixels(), result.validPixels(), result.elapsedMillis(), result.work(), result.termination());
        }
        output.put("scaling", scales);
        output.put("limitations", List.of("Serial measured wall time includes SDK and adapter but excludes decoding and HTTP transfer.",
                "20 MP times are linear extrapolations, not measured large-image results.",
                "Every pixel has a distinct known model. No repeated-pixel cache shortcuts.",
                "Geometry/radiometry are assumed exact. No camera, lens, monitor or optical object was measured."));
        Path target = Path.of("target", "robust-photometry-benchmark.json");
        Files.createDirectories(target.getParent());
        Files.writeString(target, json(output) + "\n", StandardCharsets.UTF_8);
    }

    private static LinkedHashMap<String, Object> summary(RobustPhotometry.Result result, long elapsedNanos) {
        var row = new LinkedHashMap<String, Object>();
        row.put("elapsedMillis", result.elapsedMillis()); row.put("wallNanos", elapsedNanos);
        row.put("processedPixels", result.processedPixels()); row.put("validPixels", result.validPixels());
        row.put("work", result.work()); row.put("termination", result.termination());
        var counts = new LinkedHashMap<String, Integer>();
        for (var status : result.status()) counts.merge(status, 1, Integer::sum);
        row.put("statusCounts", counts); return row;
    }

    private static double[][] truth(int n) {
        double[][] truth = new double[4][n];
        for (int p = 0; p < n; p++) {
            // Distinct bounded decimal fixtures at every resolution, independent of the solver.
            truth[0][p] = new BigDecimal("0.08").add(BigDecimal.valueOf(p, 6)).doubleValue();
            truth[1][p] = new BigDecimal("0.12").add(BigDecimal.valueOf(p, 5)).doubleValue();
            truth[2][p] = new BigDecimal("-0.06").add(BigDecimal.valueOf(p, 6)).doubleValue();
            truth[3][p] = new BigDecimal("0.45").add(BigDecimal.valueOf(p, 5)).doubleValue();
        }
        return truth;
    }

    private static double[][] frames(List<MeasurementPlanning.Light> lights, double[][] truth, int corrupted, boolean noisy) {
        double[][] frames = new double[6][truth[0].length];
        for (int i = 0; i < 6; i++) {
            var light = lights.get(i);
            BigDecimal[] row = {BigDecimal.ONE, decimal(light.x()), decimal(light.y()), decimal(light.z())};
            for (int p = 0; p < truth[0].length; p++) {
                var reading = BigDecimal.ZERO;
                for (int c = 0; c < 4; c++) reading = reading.add(row[c].multiply(BigDecimal.valueOf(truth[c][p])));
                if (noisy) reading = reading.add(BigDecimal.valueOf(((p+i)%3)-1, 4));
                if (corrupted > 0 && i == p%6) reading = reading.add(new BigDecimal(".27"));
                if (corrupted > 1 && i == (p+1)%6) reading = reading.subtract(new BigDecimal(".13"));
                frames[i][p] = reading.doubleValue();
                assertEquals(0, reading.compareTo(BigDecimal.valueOf(frames[i][p])),
                        "Synthetic exact fixture must survive decimal transport without introducing noise");
            }
        }
        return frames;
    }

    private static BigDecimal decimal(MeasurementPlanning.Ratio value) {
        return new BigDecimal(value.numerator()).divide(new BigDecimal(value.denominator()));
    }

    private static String json(Object value) {
        if (value == null) return "null";
        if (value instanceof String text) return '"' + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + '"';
        if (value instanceof Number || value instanceof Boolean) return value.toString();
        if (value instanceof Map<?, ?> map) return "{" + String.join(",", map.entrySet().stream()
                .map(e -> json(e.getKey().toString()) + ":" + json(e.getValue())).toList()) + "}";
        if (value instanceof List<?> list) return "[" + String.join(",", list.stream().map(RobustPhotometryBenchmarkTest::json).toList()) + "]";
        if (value.getClass().isArray()) {
            var elements = new ArrayList<String>();
            for (int i = 0; i < java.lang.reflect.Array.getLength(value); i++) elements.add(json(java.lang.reflect.Array.get(value, i)));
            return "[" + String.join(",", elements) + "]";
        }
        throw new IllegalArgumentException("Unsupported JSON value " + value.getClass());
    }
}
