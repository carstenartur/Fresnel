package org.fresnel.backend.measurement.session;

import org.fresnel.measurement.photometry.DisplayGeometry;
import org.fresnel.measurement.photometry.RobustLightBundle;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Set;
import static org.fresnel.backend.measurement.session.MeasurementSessions.bad;

/** Structural and source-identity validation, not a second mathematical reconstruction. */
final class RobustResultEvidence {
    private static final Set<String> STATUSES = Set.of("VALID","NONFINITE","SATURATED","MODEL_MISMATCH",
            "NON_PHYSICAL","AMBIGUOUS","NONFINITE_RESULT","NOT_PROCESSED","CANCELLED","TIME_LIMIT",
            "WORK_LIMIT","TERM_LIMIT","CANDIDATE_LIMIT","LIGHT_CATALOGUE_LIMIT","RUNTIME_BIT_LIMIT");
    private RobustResultEvidence() {}

    static void verify(JsonNode result, MeasurementSessions.View view, ObjectMapper json) {
        require("fresnel-robust-photometry/1".equals(result.path("format").asString(""))
                && "ROBUST_SIX".equals(result.path("method").asString("")),"format does not identify a robust reconstruction");
        var geometry = json.treeToValue(view.parameters().get("geometry"),DisplayGeometry.class);
        var plan = RobustLightBundle.plan(geometry);
        require(plan.manifest().sequenceId().equals(result.path("sequenceId").asString("")),"illumination sequence differs");
        require(view.steps().equals(plan.lights().stream().map(l -> l.id()).toList()),"selected lights differ");
        require(result.path("patternIds").isArray() && result.path("patternIds").size() == 6
                && result.path("sourceHashes").isObject() && result.path("sourceHashes").size() == 6
                && result.path("calibratedLights").isArray() && result.path("calibratedLights").size() == 6,"source mapping is incomplete");
        for (int i = 0; i < 6; i++) {
            String id = view.steps().get(i);
            var source = view.assets().get(id);
            var light = plan.lights().get(i);
            var savedLight = result.path("calibratedLights").get(i);
            require(source != null && id.equals(result.path("patternIds").get(i).asString(""))
                    && source.sha256().equals(result.path("sourceHashes").path(id).asString("")),"source hashes or order differ");
            require(id.equals(savedLight.path("id").asString("")) && light.x().toString().equals(savedLight.path("x").asString(""))
                    && light.y().toString().equals(savedLight.path("y").asString(""))
                    && light.z().toString().equals(savedLight.path("z").asString("")),"calibrated light coefficients differ");
        }
        require(view.parameters().path("evidenceKind").asString("OPTICAL_UNVALIDATED")
                .equals(result.path("evidenceKind").asString("")),"evidence kind differs");
        require(result.path("physicalAccuracyValidated").isBoolean() && !result.path("physicalAccuracyValidated").asBoolean(),
                "must not claim physical validation");
        require("RGB8_SRGB_GAMMA_LUMINANCE".equals(result.path("radiometry").asString("")),"radiometry is unspecified");
        int width = integer(result,"width",1,4096), height = integer(result,"height",1,4096);
        require((long) width*height <= 4096,"sample grid exceeds its limit");
        int n = width*height, step = integer(result,"sampleStep",1,16384);
        int x = integer(result,"sampleOriginX",0,16383), y = integer(result,"sampleOriginY",0,16383);
        var source = view.assets().get(view.steps().getFirst());
        require(integer(result,"sourceWidth",1,16384) == source.width()
                && integer(result,"sourceHeight",1,16384) == source.height()
                && x+(long)(width-1)*step < source.width() && y+(long)(height-1)*step < source.height(),"sampling coordinates differ from the sources");
        require(result.path("lower").isArray() && result.path("lower").size() == 4
                && result.path("upper").isArray() && result.path("upper").size() == 4,"coefficient bounds have the wrong shape");
        for (int c = 0; c < 4; c++) {
            finiteArray(result.path("lower").get(c),n);
            finiteArray(result.path("upper").get(c),n);
            for (int p = 0; p < n; p++) require(result.path("lower").get(c).get(p).asDouble()
                    <= result.path("upper").get(c).get(p).asDouble(),"coefficient bounds are inverted");
        }
        finiteArray(result.path("normals"),3*n);
        for (String field : List.of("albedo","ambient","uncertainty")) finiteArray(result.path(field),n);
        for (String field : List.of("outlierMask","suspectMask")) {
            var values = result.path(field); require(values.isArray() && values.size() == n,"outlier mask has the wrong shape");
            for (var value : values) require(value.isIntegralNumber() && value.asLong() >= 0 && value.asLong() < 64,"invalid outlier mask");
        }
        var statuses = result.path("status"); require(statuses.isArray() && statuses.size() == n,"status mask has the wrong shape");
        int valid = 0;
        for (var status : statuses) { require(STATUSES.contains(status.asString("")),"unknown pixel status"); if ("VALID".equals(status.asString())) valid++; }
        require(integer(result,"validPixels",0,n) == valid && integer(result,"processedPixels",0,n) >= valid,"pixel totals differ from the masks");
        require(Set.of("COMPLETE","PARTIAL","TIME_LIMIT").contains(result.path("termination").asString("")),"invalid completion state");
    }

    private static int integer(JsonNode result, String field, int minimum, int maximum) {
        var value = result.path(field);
        require(value.isIntegralNumber() && value.asLong() >= minimum && value.asLong() <= maximum,"invalid " + field);
        return value.asInt();
    }
    private static void finiteArray(JsonNode values, int length) {
        require(values.isArray() && values.size() == length,"numeric array has the wrong shape");
        for (var value : values) require(value.isNumber() && Double.isFinite(value.asDouble()),"nonfinite numeric result");
    }
    private static void require(boolean valid, String reason) { if (!valid) throw bad("Robust result " + reason); }
}
