package org.fresnel.backend.api.photometry;

import org.fresnel.measurement.photometry.AdaptiveExposure;
import org.fresnel.measurement.photometry.DisplayGeometry;
import org.fresnel.measurement.photometry.DisplayIlluminationSequenceGenerator;
import org.fresnel.measurement.photometry.RegelsucheSdk;
import org.fresnel.measurement.photometry.RobustLightBundle;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** Stateless illumination planning; capture and reconstruction live in measurement sessions. */
@RestController
@RequestMapping("/api/measurements/display-photometric-stereo")
public class DisplayPhotometryController {
    public static final Set<String> FIELDS = Arrays.stream(DisplayGeometry.class.getRecordComponents())
            .map(java.lang.reflect.RecordComponent::getName).collect(Collectors.toUnmodifiableSet());
    private final ObjectMapper mapper;
    private final Semaphore permits = new Semaphore(2);
    public DisplayPhotometryController(ObjectMapper mapper) { this.mapper = mapper; }

    @PostMapping("/sequence")
    public DisplayIlluminationSequenceGenerator.Manifest sequence(@RequestBody JsonNode supplied) {
        var settings = geometry(supplied);
        return bounded(() -> DisplayIlluminationSequenceGenerator.generate(settings));
    }

    @PostMapping(value = "/patterns/{id}", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> pattern(@PathVariable("id") String id, @RequestBody JsonNode supplied) {
        var settings = geometry(supplied);
        return bounded(() -> ResponseEntity.ok().contentType(MediaType.IMAGE_PNG)
                .body(DisplayIlluminationSequenceGenerator.png(settings, id)));
    }

    @PostMapping(value = "/robust-candidates", produces = "application/zip")
    public ResponseEntity<byte[]> robustCandidates(@RequestBody JsonNode supplied) {
        var settings = geometry(supplied);
        return bounded(() -> ResponseEntity.ok().contentType(MediaType.parseMediaType("application/zip"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=robust-light-candidates.zip")
                .body(RobustLightBundle.generate(settings)));
    }

    public record NoiseEvidence(JsonNode geometry, Map<String,Double> measured,
                                double expectedNoise, double target, int budget) {}

    @PostMapping("/adaptive-exposure")
    public AdaptiveExposure.Decision next(@RequestBody NoiseEvidence evidence) {
        if (evidence.geometry() == null || evidence.measured() == null || evidence.measured().size() > 8
                || evidence.measured().containsValue(null)) throw new IllegalArgumentException("Invalid noise evidence");
        var settings = geometry(evidence.geometry());
        return bounded(() -> AdaptiveExposure.next(settings, evidence.measured(),
                evidence.expectedNoise(), evidence.target(), evidence.budget()));
    }

    @PostMapping("/robust-plan")
    public Map<String,Object> robustPlan(@RequestBody JsonNode supplied) {
        var settings = geometry(supplied);
        return bounded(() -> {
            var plan = RobustLightBundle.plan(settings);
            var manifest = plan.manifest();
            var result = new LinkedHashMap<String,Object>();
            result.put("algorithmVersion",manifest.algorithmVersion());
            result.put("sequenceId",manifest.sequenceId());
            result.put("coordinateSystem",manifest.coordinateSystem());
            result.put("geometry",manifest.geometry());
            result.put("conditionNumber",manifest.conditionNumber());
            result.put("patterns",manifest.patterns());
            result.put("method","ROBUST_SIX");
            result.put("sdkVersion",RegelsucheSdk.version());
            result.put("worstInverseInfinityNorm",plan.worstInverseInfinityNorm());
            result.put("subsets",plan.subsets());
            result.put("robust",plan.robust());
            result.put("calibratedLights",plan.lights().stream().map(l -> Map.of(
                    "id",l.id(),"x",l.x().toString(),"y",l.y().toString(),"z",l.z().toString())).toList());
            return result;
        });
    }

    @PostMapping(value = "/robust-patterns/{id}", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> robustPattern(@PathVariable("id") String id, @RequestBody JsonNode supplied) {
        var settings = geometry(supplied);
        return bounded(() -> ResponseEntity.ok().contentType(MediaType.IMAGE_PNG)
                .body(RobustLightBundle.png(settings,id)));
    }

    private DisplayGeometry geometry(JsonNode input) {
        if (!input.isObject() || input.size() != FIELDS.size())
            throw new IllegalArgumentException("Supply exactly the display geometry fields from the plugin schema");
        for (var key : FIELDS) if (!input.path(key).isNumber())
            throw new IllegalArgumentException("Geometry fields must be numbers");
        for (var key : Set.of("widthPx", "heightPx", "lightCount", "settleDelayMs"))
            if (!input.get(key).isIntegralNumber()) throw new IllegalArgumentException(key + " must be an integer");
        return mapper.convertValue(input, DisplayGeometry.class);
    }
    private <T> T bounded(Supplier<T> action) {
        if (!permits.tryAcquire()) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Display generator busy");
        try { return action.get(); }
        finally { permits.release(); }
    }
    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<String> invalid(IllegalArgumentException error) {
        return ResponseEntity.badRequest().contentType(MediaType.TEXT_PLAIN).body(error.getMessage());
    }
}
