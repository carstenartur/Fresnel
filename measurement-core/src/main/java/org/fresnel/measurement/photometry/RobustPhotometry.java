package org.fresnel.measurement.photometry;

import de.regelsuche.sdk.optimization.MeasurementPlanning;
import de.regelsuche.sdk.optimization.OptimizationBudget;
import java.math.BigDecimal;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * Bounded image adapter to Regelsuche's exact six-exposure reconstruction.
 *
 * <p>Inputs are raw linear luminances, including ambient light. The SDK owns all inversion and
 * feasible-set calculations. Bounds describe the assumed linear model with at most one arbitrary
 * bad reading and a closed absolute error tolerance; they are not statistical confidence intervals
 * or a calibration of physical accuracy. Coordinate-wise interval midpoints are display estimates
 * and need not be a feasible four-dimensional point. Invalid or interrupted pixels are never filled.
 */
public final class RobustPhotometry {
    public static final int MAXIMUM_PIXELS = 4096;
    private static final double SATURATION = .98;

    public record Options(double errorTolerance, int maximumPixels, long maximumMillis,
                          long maximumWorkPerPixel) {
        public static final Options DEFAULT = new Options(.005, 1024, 60_000, 2_000_000);
        public Options {
            if (!Double.isFinite(errorTolerance) || errorTolerance < 0 || errorTolerance > .1
                    || maximumPixels < 1 || maximumPixels > MAXIMUM_PIXELS
                    || maximumMillis < 1 || maximumMillis > 120_000
                    || maximumWorkPerPixel < 1 || maximumWorkPerPixel > 20_000_000)
                throw new IllegalArgumentException("Invalid robust reconstruction limits");
        }
    }

    /**
     * Bounds have shape [ambient,gx,gy,gz][pixel]; normals use three consecutive entries per pixel.
     * Only status VALID supports a displayed surface. AMBIGUOUS bounds are still model evidence.
     * outlierMask is conservative evidence from the enclosing coordinate box; a zero bit does not
     * prove an exposure was correct. suspectMask only describes residuals of the illustrative center.
     * All arrays must be interpreted together with status; zero-filled invalid cells are not data.
     */
    public record Result(int width, int height, double[][] lower, double[][] upper,
                         double[] normals, double[] albedo, double[] ambient, double[] uncertainty,
                         int[] outlierMask, int[] suspectMask, String[] status,
                         int validPixels, int processedPixels, long work, long elapsedMillis,
                         String termination) {}

    private RobustPhotometry() {}

    public static Result reconstruct(List<MeasurementPlanning.Light> lights, int width, int height,
            double[][] frames, Options options, BooleanSupplier cancelled) {
        Objects.requireNonNull(lights); Objects.requireNonNull(frames);
        Objects.requireNonNull(options); Objects.requireNonNull(cancelled);
        long cells = (long) width * height;
        if (width < 1 || height < 1 || cells > options.maximumPixels() || frames.length != 6 || lights.size() != 6)
            throw new IllegalArgumentException("Require six mapped exposures and a bounded positive image grid");
        int n = (int) cells;
        for (double[] frame : frames)
            if (frame == null || frame.length != n) throw new IllegalArgumentException("Exposure dimensions differ");
        if (new HashSet<>(lights.stream().map(MeasurementPlanning.Light::id).toList()).size() != 6)
            throw new IllegalArgumentException("Duplicate illumination identifiers");
        List<MeasurementPlanning.Light> exactLights = List.copyOf(lights);
        var error = MeasurementPlanning.Ratio.decimal(BigDecimal.valueOf(options.errorTolerance()));
        double[][] rows = rows(exactLights);
        double[][] lower = new double[4][n], upper = new double[4][n];
        double[] normals = new double[3*n], albedo = new double[n], ambient = new double[n], uncertainty = new double[n];
        int[] outliers = new int[n], suspects = new int[n];
        String[] statuses = new String[n];
        Arrays.fill(statuses, "NOT_PROCESSED");
        int valid = 0, processed = 0;
        long work = 0, start = System.nanoTime();
        long duration = TimeUnit.MILLISECONDS.toNanos(options.maximumMillis());
        String termination = "COMPLETE";
        boolean partial = false;
        for (int p = 0; p < n; p++) {
            if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) {
                termination = "CANCELLED"; Arrays.fill(statuses, p, n, termination); break;
            }
            long remaining = duration - (System.nanoTime() - start);
            if (remaining <= 0) {
                termination = "TIME_LIMIT"; Arrays.fill(statuses, p, n, termination); break;
            }
            processed++;
            int clipped = 0;
            boolean malformed = false;
            var readings = new ArrayList<MeasurementPlanning.Ratio>(6);
            for (double[] frame : frames) {
                double reading = frame[p];
                if (!Double.isFinite(reading) || reading < 0 || reading > 1) { malformed = true; break; }
                if (reading >= SATURATION) clipped++;
                readings.add(MeasurementPlanning.Ratio.decimal(BigDecimal.valueOf(reading)));
            }
            if (malformed) { statuses[p] = "NONFINITE"; continue; }
            if (clipped > 1) { statuses[p] = "SATURATED"; continue; }
            var budget = new OptimizationBudget(options.maximumWorkPerPixel(), 2048, 32,
                    Math.max(1, Math.min(5000, TimeUnit.NANOSECONDS.toMillis(remaining))));
            var calculation = MeasurementPlanning.reconstructPhotometry(exactLights, readings, error,
                    budget, () -> cancelled.getAsBoolean() || System.nanoTime() - start >= duration);
            work += calculation.work();
            if (calculation.status() != MeasurementPlanning.CalculationStatus.COMPLETE) {
                statuses[p] = calculation.status().name(); partial = true;
                if (calculation.status() == MeasurementPlanning.CalculationStatus.CANCELLED) {
                    termination = System.nanoTime() - start >= duration ? "TIME_LIMIT" : "CANCELLED";
                    Arrays.fill(statuses, p, n, termination); break;
                }
                continue;
            }
            if (calculation.value().isEmpty()) { statuses[p] = "MODEL_MISMATCH"; continue; }
            var bounds = calculation.value().orElseThrow();
            double[] center = new double[4];
            boolean finite = true;
            for (int c = 0; c < 4; c++) {
                // One outward ULP encloses the DECIMAL128-to-double conversion. Returned JSON
                // never contains Infinity or NaN: an unrepresentable result becomes a masked cell.
                double lo = Math.nextDown(value(bounds.lower().get(c)));
                double hi = Math.nextUp(value(bounds.upper().get(c)));
                center[c] = lo/2 + hi/2;
                if (!Double.isFinite(lo) || !Double.isFinite(hi) || !Double.isFinite(center[c])) { finite = false; break; }
                lower[c][p] = lo; upper[c][p] = hi;
                uncertainty[p] = Math.max(uncertainty[p], hi/2 - lo/2);
            }
            if (!finite) {
                for (int c = 0; c < 4; c++) { lower[c][p] = 0; upper[c][p] = 0; }
                uncertainty[p] = 0; statuses[p] = "NONFINITE_RESULT"; continue;
            }
            ambient[p] = center[0];
            for (int light = 0; light < 6; light++) {
                double prediction = center[0], predictedLow = lower[0][p], predictedHigh = upper[0][p];
                for (int c = 1; c < 4; c++) {
                    prediction += rows[light][c] * center[c];
                    double a = Math.nextDown(rows[light][c]), b = Math.nextUp(rows[light][c]);
                    double lo = lower[c][p], hi = upper[c][p];
                    double minimum = Math.min(Math.min(a*lo, a*hi), Math.min(b*lo, b*hi));
                    double maximum = Math.max(Math.max(a*lo, a*hi), Math.max(b*lo, b*hi));
                    predictedLow = Math.nextDown(predictedLow + Math.nextDown(minimum));
                    predictedHigh = Math.nextUp(predictedHigh + Math.nextUp(maximum));
                }
                double reading = frames[light][p];
                if (Math.nextDown(reading - options.errorTolerance()) > predictedHigh
                        || Math.nextUp(reading + options.errorTolerance()) < predictedLow) outliers[p] |= 1 << light;
                if (Math.abs(reading - prediction) > options.errorTolerance() + 1e-12) suspects[p] |= 1 << light;
            }
            double magnitude = Math.hypot(Math.hypot(center[1], center[2]), center[3]);
            if (!Double.isFinite(magnitude)) { statuses[p] = "NONFINITE_RESULT"; continue; }
            if (upper[3][p] <= 0 || !(magnitude > 1e-8)) { statuses[p] = "NON_PHYSICAL"; continue; }
            if (lower[3][p] <= 0) { statuses[p] = "AMBIGUOUS"; continue; }
            statuses[p] = "VALID"; valid++;
            albedo[p] = magnitude;
            for (int c = 0; c < 3; c++) normals[3*p+c] = center[c+1]/magnitude;
        }
        if ("COMPLETE".equals(termination) && partial) termination = "PARTIAL";
        return new Result(width, height, lower, upper, normals, albedo, ambient, uncertainty,
                outliers, suspects, statuses, valid, processed, work,
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start), termination);
    }

    private static double[][] rows(List<MeasurementPlanning.Light> lights) {
        double[][] rows = new double[6][4];
        for (int i = 0; i < 6; i++) {
            var light = lights.get(i);
            rows[i] = new double[]{1, value(light.x()), value(light.y()), value(light.z())};
            for (double component : rows[i])
                if (!Double.isFinite(component)) throw new IllegalArgumentException("Light coefficient cannot be represented");
        }
        return rows;
    }

    private static double value(MeasurementPlanning.Ratio ratio) {
        return new BigDecimal(ratio.numerator()).divide(new BigDecimal(ratio.denominator()), MathContext.DECIMAL128).doubleValue();
    }
}
