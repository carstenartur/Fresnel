package org.fresnel.measurement.photometry;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import de.regelsuche.sdk.optimization.MeasurementPlanning;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Migration contract for the integrated scanner, using the preview.2 qualification's first pixel.
 *
 * <p>The inputs and bounded-noise result come from the synthetic 13 December 2026 benchmark,
 * whose complete input fixture remains in frontend/e2e/fixtures/robust-synthetic-comparison.json.
 * The sequence and exact planner result were also replayed with the original preview.2 JAR
 * (SHA-256 fc158dbc24dfbc4cc6cda9fdeef1413d21bb71362237b331f1255460c64cda43).
 * These fixed inputs are independent of the currently selected SDK; no new timings or optical
 * accuracy claim are inferred from them. Budget and cancellation contracts live in
 * {@link RobustPhotometryTest} and are deliberately reused.
 */
class RegelsucheSdkCompatibilityTest {
    private static final DisplayGeometry GEOMETRY = new DisplayGeometry(
            500, 300, 360, 240, 450, 0, 0, 8, 12, 200, 2.2);
    private static final RobustLightBundle.Plan PLAN = RobustLightBundle.plan(GEOMETRY);
    private static final double[] TRUTH = {.08, .12, -.06, .45};

    @Test void selectedPlanPreservesPreviewSequenceMatrixAndExactConditionBound() {
        List<MeasurementPlanning.Light> expected = List.of(
                light("inner-1", ".225182391", "0", ".881148487"),
                light("inner-2", "0", ".146369791", ".954585595"),
                light("inner-3", "-.225182391", "0", ".881148487"),
                light("inner-4", "0", "-.146369791", ".954585595"),
                light("outer-1", ".286831974", ".091506759", ".730928932"),
                light("outer-3", "-.286831974", "-.091506759", ".730928932"));
        assertEquals(expected, PLAN.lights());
        assertEquals(expected.stream().map(MeasurementPlanning.Light::id).toList(),
                PLAN.manifest().patterns().stream().map(DisplayIlluminationSequenceGenerator.Pattern::id).toList());
        assertEquals("f59a363588bc3f982dfca4fb72c8bbb1f142a30da4c87120234421c5e90bcf13",
                PLAN.manifest().sequenceId());
        assertEquals("17511466197557285000000000/188682621720526266056447",
                PLAN.worstInverseInfinityNorm());
        assertEquals(28, PLAN.subsets());
        assertEquals(28, PLAN.robust());
    }

    @Test void selectedPlanReconstructsTheHistoricalCleanPixel() {
        var result = reconstruct(cleanReadings(), 0);
        assertValid(result, 0);
        assertBounds(result, TRUTH, TRUTH);
        assertArrayEquals(new double[]{.25555062599997597, -.12777531299998798, .9583148474999099},
                result.normals(), 1e-14);
    }

    @Test void selectedPlanReconstructsTheHistoricalPixelWithOneArbitraryOutlier() {
        double[][] readings = cleanReadings();
        readings[0][0] = .77353870607;
        var result = reconstruct(readings, 0);
        assertValid(result, 1);
        assertBounds(result, TRUTH, TRUTH);
    }

    @Test void selectedPlanPreservesHistoricalNonzeroErrorEnclosures() {
        double[][] readings = {{.77343870607}, {.50078133029}, {.44959493223},
                {.51824570521}, {.43784745074}, {.38008858806}};
        var result = reconstruct(readings, .0005);
        assertValid(result, 1);
        assertBounds(result,
                new double[]{.07660872371528675, .11704228486263007, -.06307440488181064, .44508174724041194},
                new double[]{.08414489323687174, .12219097843188058, -.05624239403334257, .4540240249851175});
    }

    @Test void selectedPlanKeepsTheHistoricalIncompatiblePairInvalid() {
        double[][] readings = cleanReadings();
        readings[0][0] = .77353870607;
        readings[1][0] = .37078133029;
        var result = reconstruct(readings, 0);
        assertEquals("COMPLETE", result.termination());
        assertArrayEquals(new String[]{"MODEL_MISMATCH"}, result.status());
        assertEquals(1, result.processedPixels());
        assertEquals(0, result.validPixels());
        assertArrayEquals(new double[3], result.normals());
    }

    private static MeasurementPlanning.Light light(String id, String x, String y, String z) {
        return MeasurementPlanning.Light.decimal(id, new BigDecimal(x), new BigDecimal(y), new BigDecimal(z));
    }

    private static double[][] cleanReadings() {
        return new double[][]{{.50353870607}, {.50078133029}, {.44949493223},
                {.51834570521}, {.43784745074}, {.37998858806}};
    }

    private static RobustPhotometry.Result reconstruct(double[][] readings, double error) {
        return RobustPhotometry.reconstruct(PLAN.lights(), 1, 1, readings,
                new RobustPhotometry.Options(error, 1, 10_000, 2_000_000), () -> false);
    }

    private static void assertValid(RobustPhotometry.Result result, int expectedOutlierMask) {
        assertEquals("COMPLETE", result.termination());
        assertArrayEquals(new String[]{"VALID"}, result.status());
        assertEquals(1, result.processedPixels());
        assertEquals(1, result.validPixels());
        assertEquals(expectedOutlierMask, result.outlierMask()[0]);
    }

    private static void assertBounds(RobustPhotometry.Result result, double[] lower, double[] upper) {
        for (int c = 0; c < TRUTH.length; c++) {
            assertEquals(lower[c], result.lower()[c][0], 1e-14, "lower coefficient " + c);
            assertEquals(upper[c], result.upper()[c][0], 1e-14, "upper coefficient " + c);
            assertTrue(result.lower()[c][0] <= TRUTH[c], "truth below lower coefficient " + c);
            assertTrue(result.upper()[c][0] >= TRUTH[c], "truth above upper coefficient " + c);
        }
    }
}
