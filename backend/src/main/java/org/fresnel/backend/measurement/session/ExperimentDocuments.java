package org.fresnel.backend.measurement.session;

import org.fresnel.backend.api.FresnelJobDocument;
import org.fresnel.backend.api.FresnelJobService;
import org.fresnel.measurement.photometry.RegelsucheSdk;
import org.fresnel.optics.PluginRegistry;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.util.*;

@Component
class ExperimentDocuments {
    private final FresnelJobService jobs;
    ExperimentDocuments(FresnelJobService jobs) { this.jobs = jobs; }

    byte[] job(MeasurementSessions.Plan plan) {
        JsonNode parameters = plan.parameters();
        // The current production-job schema describes the legacy ring. Exporting it here would
        // reopen different illumination patterns; the experiment manifest preserves robust mode.
        if ("ROBUST_SIX".equals(parameters.path("method").asString(""))) return null;
        if ("background-oriented-schlieren".equals(plan.pluginId())) parameters = parameters.get("targetParameters");
        else if (parameters.has("geometry")) parameters = parameters.get("geometry");
        // A manually photographed external or historical target can have no Fresnel generator settings.
        if (parameters == null || !parameters.isObject() || parameters.isEmpty()) return null;
        var descriptor = PluginRegistry.findById(plan.pluginId());
        if (descriptor.isEmpty()) return null;
        return jobs.write(new FresnelJobDocument(FresnelJobDocument.SCHEMA_URL, FresnelJobDocument.FORMAT_IDENTIFIER,
                FresnelJobDocument.CURRENT_FORMAT_VERSION, new FresnelJobDocument.PluginRef(plan.pluginId(),
                FresnelJobDocument.CURRENT_PARAMETER_SCHEMA_VERSION, descriptor.get().algorithmVersion()), parameters, null, null));
    }

    void checkJob(byte[] supplied, MeasurementSessions.Plan plan) {
        var parsed = jobs.parseAndNormalize(supplied);
        var expected = job(plan);
        if (expected == null || parsed.production() != null && parsed.production().outputs() != null && !parsed.production().outputs().isEmpty()
                || !parsed.plugin().id().equals(plan.pluginId()) || !parsed.parameters().equals(jobs.parseAndNormalize(expected).parameters()))
            throw MeasurementSessions.bad("Target job and measurement plan differ");
    }

    byte[] report(MeasurementSessions.Plan plan, Map<String,MeasurementSessions.Asset> assets, boolean hasJob,
                  CaptureEvidence capture, String reconstructionSdkVersion) {
        boolean bos = "background-oriented-schlieren".equals(plan.pluginId());
        boolean robust = "ROBUST_SIX".equals(plan.parameters().path("method").asString(""));
        var s = new StringBuilder("# ").append(bos ? "Background-oriented Schlieren" : "Display photometric stereo")
                .append(" experiment\n\n");
        s.append(robust ? "This experiment reconstructs ambient brightness and three diffuse response coefficients from six selected illuminations using the pinned Regelsuche SDK. Coefficient intervals assume the specified input error tolerance and at most one arbitrary bad exposure per pixel; they are not a physical calibration certificate.\n\n"
                : bos ? "This experiment estimates apparent image-plane displacement in pixels. Airflow direction, temperature and velocity require independent calibration.\n\n"
                : "This experiment estimates diffuse surface normals and relative albedo. Relief uses relative units unless an operator assigns a scale.\n\n");
        if (robust) {
            s.append("Evidence kind: **").append(plan.parameters().path("evidenceKind").asString("OPTICAL_UNVALIDATED"))
                .append("**. Physical accuracy has not been validated. Sources must be aligned with unchanged exposure, focus, camera response and geometry.\n\n")
                .append("Illumination algorithm: `").append(org.fresnel.measurement.photometry.RobustLightBundle.VERSION)
                .append("`. Reopen this `.fresnel-exp` archive in the robust scanner to reproduce its selected illumination plan. A legacy `job.fresnel` is intentionally omitted because it would prepare different patterns.\n\n")
                .append("SDK for regenerating this plan: `").append(RegelsucheSdk.coordinates()).append("`.\n\n")
                .append("The exact reconstruction is computed on an explicitly sampled grid. `results/result.json` records original dimensions, sample spacing, processed pixels, invalid regions, error bounds and termination reason. Unsampled source pixels have not been reconstructed.\n\n");
            if (reconstructionSdkVersion == null) s.append("No reconstruction result has been stored.\n\n");
            else s.append("Saved reconstruction SDK: `").append(reconstructionSdkVersion)
                    .append("` (recorded in `results/result.json`). Re-exporting does not recompute or relabel the saved result.\n\n");
        }
        if (capture != null) {
            s.append("Capture provider: ").append(capture.provider()).append(". Sequence: `")
                    .append(capture.sequenceId()).append("`.\n\n");
            s.append("Exposure lock: ").append(capture.exposureLock() ? "camera" : "operator-confirmed")
                    .append(". Focus lock: ").append(capture.focusLock() ? "camera" : "operator-confirmed").append(".\n\n");
        }
        long sources = plan.steps().stream().filter(assets::containsKey).count();
        s.append("Captured steps: ").append(sources).append(" of ").append(plan.steps().size()).append(".\n\n");
        if (hasJob) s.append("Open `job.fresnel` to reproduce the target or illumination geometry.\n\n");
        s.append("| Capture step | Dimensions | Format | Bytes | SHA-256 |\n|---|---|---|---:|---|\n");
        for (String step : plan.steps()) {
            var a = assets.get(step);
            s.append('|').append(step).append('|');
            if (a == null) s.append("Pending||||\n");
            else s.append(a.width()).append(" × ").append(a.height()).append('|').append(a.mediaType()).append('|')
                    .append(a.byteLength()).append('|').append(a.sha256()).append("|\n");
        }
        var result = assets.get("result");
        if (result != null) s.append("\nAnalysis data: `results/result.json` (").append(result.byteLength())
                .append(" bytes, SHA-256 `").append(result.sha256()).append("`).\n");
        return s.toString().getBytes(StandardCharsets.UTF_8);
    }
}
