package org.fresnel.measurement.photometry;

import static org.junit.jupiter.api.Assertions.*;

import de.regelsuche.sdk.optimization.MeasurementPlanning;
import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class RobustPhotometryTest {
    // A six-point moment curve gives independent augmented four-row submatrices.
    // Integer-scaled decimal coordinates let the known readings below be exact.
    private static List<MeasurementPlanning.Light> lights() {
        return java.util.stream.IntStream.rangeClosed(1, 6).mapToObj(i ->
                MeasurementPlanning.Light.decimal("l" + i, BigDecimal.valueOf(i, 1),
                        BigDecimal.valueOf(i * i, 2), BigDecimal.valueOf(i * i * i, 3))).toList();
    }

    private static double[][] readings() {
        return new double[][]{{.1213}, {.1464}, {.1771}, {.2152}, {.2625}, {.3208}};
    }

    @Test void integrationMustExposeAnExecutablePlanRatherThanOnlyAnArchive() {
        assertDoesNotThrow(() -> RobustLightBundle.class.getMethod("plan", DisplayGeometry.class));
    }

    @Test void recoversKnownAmbientAndResponseWithAnArbitraryOutlierAtEveryPosition() {
        for (int rejected = 0; rejected < 6; rejected++) {
            double[][] values = readings();
            values[rejected][0] = BigDecimal.valueOf(values[rejected][0]).add(new BigDecimal("0.27")).doubleValue();
            var result = RobustPhotometry.reconstruct(lights(), 1, 1, values,
                    new RobustPhotometry.Options(0, 1, 10_000, 2_000_000), () -> false);
            assertEquals("COMPLETE", result.termination());
            assertEquals("VALID", result.status()[0]);
            assertEquals(1, result.validPixels());
            double[] expected = {.1, .2, .1, .3};
            for (int c = 0; c < 4; c++) {
                assertTrue(result.lower()[c][0] <= expected[c], "lower bound " + c);
                assertTrue(result.upper()[c][0] >= expected[c], "upper bound " + c);
                assertEquals(expected[c], result.lower()[c][0], 1e-12);
                assertEquals(expected[c], result.upper()[c][0], 1e-12);
            }
            assertEquals(1 << rejected, result.outlierMask()[0]);
        }
    }

    @Test void closedNoiseIntervalsEncloseTheKnownModelAndAreNotConfidenceProbabilities() {
        var values = readings();
        values[0][0] += .27;
        var result = RobustPhotometry.reconstruct(lights(), 1, 1, values,
                new RobustPhotometry.Options(.0001, 1, 10_000, 2_000_000), () -> false);
        double[] expected = {.1, .2, .1, .3};
        for (int c = 0; c < 4; c++) {
            assertTrue(result.lower()[c][0] < expected[c]);
            assertTrue(result.upper()[c][0] > expected[c]);
        }
        assertTrue(result.uncertainty()[0] > 0);
    }

    @Test void multipleIncompatibleOutliersDoNotProduceAnApparentlyValidSurface() {
        var values = readings();
        values[0][0] += .27;
        values[1][0] -= .1;
        var result = RobustPhotometry.reconstruct(lights(), 1, 1, values,
                new RobustPhotometry.Options(0, 1, 10_000, 2_000_000), () -> false);
        assertEquals("MODEL_MISMATCH", result.status()[0]);
        assertEquals(0, result.validPixels());
        assertArrayEquals(new double[3], result.normals());
    }

    @Test void incompleteCalculationsHaveDistinctMasksAndNeverPretendToProveAnEmptyModel() {
        var limited = RobustPhotometry.reconstruct(lights(), 1, 1, readings(),
                new RobustPhotometry.Options(0, 1, 10_000, 1), () -> false);
        assertEquals("WORK_LIMIT", limited.status()[0]);
        assertEquals("PARTIAL", limited.termination());
        assertEquals(0, limited.validPixels());
        var cancelled = RobustPhotometry.reconstruct(lights(), 1, 1, readings(),
                RobustPhotometry.Options.DEFAULT, () -> true);
        assertEquals("CANCELLED", cancelled.termination());
        assertEquals("CANCELLED", cancelled.status()[0]);
        assertEquals(0, cancelled.processedPixels());
    }

    @Test void pixelLimitAndMalformedDimensionsAreRejectedBeforeAnyExactSolve() {
        var calls = new AtomicInteger();
        assertThrows(IllegalArgumentException.class, () -> RobustPhotometry.reconstruct(lights(),
                65, 65, new double[6][65 * 65], RobustPhotometry.Options.DEFAULT,
                () -> { calls.incrementAndGet(); return false; }));
        assertEquals(0, calls.get());
        assertThrows(IllegalArgumentException.class, () -> RobustPhotometry.reconstruct(lights(),
                Integer.MAX_VALUE, Integer.MAX_VALUE, readings(), RobustPhotometry.Options.DEFAULT, () -> false));
        assertThrows(IllegalArgumentException.class, () -> RobustPhotometry.reconstruct(lights(),
                1, 1, new double[5][1], RobustPhotometry.Options.DEFAULT, () -> false));
    }

    @Test void multipleClippedSamplesAndNonfiniteInputsAreClearlyMasked() {
        var clipped = readings(); clipped[0][0] = 1; clipped[1][0] = 1;
        assertEquals("SATURATED", RobustPhotometry.reconstruct(lights(), 1, 1, clipped,
                RobustPhotometry.Options.DEFAULT, () -> false).status()[0]);
        var invalid = readings(); invalid[0][0] = Double.NaN;
        assertEquals("NONFINITE", RobustPhotometry.reconstruct(lights(), 1, 1, invalid,
                RobustPhotometry.Options.DEFAULT, () -> false).status()[0]);
    }

    @Test void oneClippedExposureCanBeTheSingleArbitraryOutlier() {
        var values = readings(); values[2][0] = 1;
        var result = RobustPhotometry.reconstruct(lights(), 1, 1, values,
                new RobustPhotometry.Options(0, 1, 10_000, 2_000_000), () -> false);
        assertEquals("VALID", result.status()[0]);
        assertEquals(4, result.outlierMask()[0]);
        assertEquals(.3, result.lower()[3][0], 1e-12);
    }

    @Test void backFacingAndUncertainDirectionsRemainMasked() {
        double[][] backward = {{.1207}, {.1416}, {.1609}, {.1768}, {.1875}, {.1912}};
        var result = RobustPhotometry.reconstruct(lights(), 1, 1, backward,
                new RobustPhotometry.Options(0, 1, 10_000, 2_000_000), () -> false);
        assertEquals("NON_PHYSICAL", result.status()[0]);
        assertEquals(0, result.validPixels());
        var ambiguous = RobustPhotometry.reconstruct(lights(), 1, 1, readings(),
                new RobustPhotometry.Options(.1, 1, 10_000, 2_000_000), () -> false);
        assertEquals("AMBIGUOUS", ambiguous.status()[0]);
        assertEquals(0, ambiguous.validPixels());
        assertTrue(ambiguous.lower()[3][0] < 0 && ambiguous.upper()[3][0] > 0);
    }

    @Test void overallDeadlineIsNotReportedAsAnInvalidOpticalModel() {
        var result = RobustPhotometry.reconstruct(lights(), 1, 1, readings(),
                new RobustPhotometry.Options(0, 1, 1, 2_000_000), () -> {
                    java.util.concurrent.locks.LockSupport.parkNanos(10_000_000); return false;
                });
        assertEquals("TIME_LIMIT", result.termination());
        assertEquals("TIME_LIMIT", result.status()[0]);
        assertEquals(0, result.processedPixels());
    }

    @Test void cancellationInsideTheExactSdkMasksTheCurrentAndRemainingPixels() {
        double[][] values = readings();
        for (int i = 0; i < values.length; i++) values[i] = new double[]{values[i][0], values[i][0]};
        var calls = new AtomicInteger();
        var result = RobustPhotometry.reconstruct(lights(), 2, 1, values,
                new RobustPhotometry.Options(.001, 2, 10_000, 2_000_000), () -> calls.incrementAndGet() >= 3);
        assertEquals("CANCELLED", result.termination());
        assertEquals(1, result.processedPixels());
        assertArrayEquals(new String[]{"CANCELLED", "CANCELLED"}, result.status());
        assertEquals(0, result.validPixels());
    }

    @Test void invalidTolerancesBudgetsAndDuplicateIlluminationsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> new RobustPhotometry.Options(Double.NaN, 1, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new RobustPhotometry.Options(-.1, 1, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new RobustPhotometry.Options(.001, 4097, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new RobustPhotometry.Options(.001, 1, 120001, 1));
        assertThrows(IllegalArgumentException.class, () -> new RobustPhotometry.Options(.001, 1, 1, 20000001));
        var repeated = java.util.Collections.nCopies(6, lights().getFirst());
        assertThrows(IllegalArgumentException.class, () -> RobustPhotometry.reconstruct(repeated, 1, 1,
                readings(), RobustPhotometry.Options.DEFAULT, () -> false));
        var malformed = readings(); malformed[2] = new double[0];
        assertThrows(IllegalArgumentException.class, () -> RobustPhotometry.reconstruct(lights(), 1, 1,
                malformed, RobustPhotometry.Options.DEFAULT, () -> false));
    }

    @Test void unrepresentableVectorMagnitudeNeverLeaksInfinityIntoResultJson() {
        var tiny = java.util.stream.IntStream.rangeClosed(1, 6).mapToObj(i ->
                MeasurementPlanning.Light.decimal("l" + i,
                        BigDecimal.valueOf(i, 1).multiply(new BigDecimal("3e-309")),
                        BigDecimal.valueOf(i*i, 2).multiply(new BigDecimal("3e-309")),
                        BigDecimal.valueOf(i*i*i, 3).multiply(new BigDecimal("3e-309")))).toList();
        double[][] values = {{.13663}, {.18184}, {.23761}, {.30592}, {.38875}, {.48808}};
        var result = RobustPhotometry.reconstruct(tiny, 1, 1, values,
                new RobustPhotometry.Options(0, 1, 10_000, 2_000_000), () -> false);
        assertEquals("NONFINITE_RESULT", result.status()[0]);
        assertTrue(Double.isFinite(result.albedo()[0]));
        assertEquals(0, result.validPixels());
    }
}
