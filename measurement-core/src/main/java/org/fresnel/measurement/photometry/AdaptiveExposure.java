package org.fresnel.measurement.photometry;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Opt-in sequential design with a constant ambient term and independent linear intensity noise. */
public final class AdaptiveExposure {
    private AdaptiveExposure() {}

    public enum Reason { CAPTURE, TARGET, BUDGET, INSUFFICIENT_EVIDENCE }
    public record Decision(Reason reason, String nextId, double uncertainty, double predicted) {}

    /** Supply usable light IDs and the measured intensity standard deviation for each capture. */
    public static Decision next(DisplayGeometry geometry, Map<String, Double> measured,
                                double expectedNoise, double target, int budget) {
        if (budget < 6 || budget > 8 || measured.size() > budget || !Double.isFinite(target)
                || target < 0 || !valid(expectedNoise)) throw new IllegalArgumentException("Invalid limits");
        var rows = new TreeMap<String, double[]>();
        for (int i = 0; i < 8; i++) {
            var light = RobustLightBundle.light(RobustLightBundle.candidatePattern(geometry, i));
            rows.put(light.id(), new double[]{1, RobustLightBundle.value(light.x()),
                    RobustLightBundle.value(light.y()), RobustLightBundle.value(light.z())});
        }
        var used = new ArrayList<double[]>();
        for (var entry : new TreeMap<>(measured).entrySet()) {
            double[] row = rows.remove(entry.getKey());
            if (row == null || !valid(entry.getValue())) throw new IllegalArgumentException("Invalid observation");
            used.add(weight(row, entry.getValue()));
        }
        var initial = RobustLightBundle.plan(geometry);
        if (initial.lights().stream().anyMatch(light -> !measured.containsKey(light.id()))) {
            return new Decision(Reason.INSUFFICIENT_EVIDENCE, null, Double.NaN, Double.NaN);
        }
        double current = uncertainty(used);
        if (!Double.isFinite(current)) return new Decision(Reason.INSUFFICIENT_EVIDENCE, null, current, current);
        if (current <= target) return new Decision(Reason.TARGET, null, current, current);
        if (used.size() == budget) return new Decision(Reason.BUDGET, null, current, current);
        String id = null;
        double best = current;
        for (var entry : rows.entrySet()) {
            used.add(weight(entry.getValue(), expectedNoise));
            double predicted = uncertainty(used);
            used.removeLast();
            if (predicted < best) {
                best = predicted;
                id = entry.getKey();
            }
        }
        return new Decision(id == null ? Reason.INSUFFICIENT_EVIDENCE : Reason.CAPTURE, id, current, best);
    }

    private static boolean valid(double sigma) {
        return sigma > 0 && Double.isFinite(sigma);
    }

    private static double[] weight(double[] row, double sigma) {
        return java.util.Arrays.stream(row).map(value -> value / sigma).toArray();
    }

    // Root trace of the three directional entries of (A' W A)^-1.
    private static double uncertainty(List<double[]> rows) {
        double[][] a = new double[4][8];
        for (int i = 0; i < 4; i++) {
            a[i][i + 4] = 1;
            for (int j = 0; j < 4; j++) {
                for (double[] row : rows) a[i][j] += row[i] * row[j];
            }
        }
        for (int i = 0; i < 4; i++) {
            double pivot = a[i][i];
            if (!(pivot > 0) || !Double.isFinite(pivot)) return Double.NaN;
            for (int j = 0; j < 8; j++) a[i][j] /= pivot;
            for (int k = 0; k < 4; k++) {
                if (k == i) continue;
                double factor = a[k][i];
                for (int j = 0; j < 8; j++) a[k][j] -= factor * a[i][j];
            }
        }
        return Math.sqrt(a[1][5] + a[2][6] + a[3][7]);
    }
}
