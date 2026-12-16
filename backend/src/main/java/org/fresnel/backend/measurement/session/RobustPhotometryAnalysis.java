package org.fresnel.backend.measurement.session;

import org.fresnel.measurement.photometry.DisplayGeometry;
import org.fresnel.measurement.photometry.RegelsucheSdk;
import org.fresnel.measurement.photometry.RobustLightBundle;
import org.fresnel.measurement.photometry.RobustPhotometry;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import javax.imageio.ImageIO;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.function.BooleanSupplier;

import static org.fresnel.backend.measurement.session.MeasurementSessions.*;

/** Image IO and experiment orchestration only. The exact mathematics remains in Regelsuche. */
@Service
class RobustPhotometryAnalysis {
    static final String METHOD = "ROBUST_SIX";
    private static final long WORK_PER_PIXEL = 2_000_000;
    private final MeasurementSessions sessions;
    private final Semaphore permits = new Semaphore(1);
    private final Set<Key> running = ConcurrentHashMap.newKeySet();
    record Key(String owner, UUID id) {}
    record Request(UUID attemptId, UUID previousAttemptId, Double epsilon, Integer maxPixels, Integer maxDurationSeconds) {}
    record Settings(double epsilon, int maxPixels, int maxDurationSeconds) {}
    record Region(double left, double top, double right, double bottom) {}
    record Decoded(int width, int height, int sourceWidth, int sourceHeight, int sampleStep,
                   int originX, int originY, int regionWidth, int regionHeight, Region region,
                   double[][] frames, Map<String,String> hashes) {}

    RobustPhotometryAnalysis(MeasurementSessions sessions) { this.sessions = sessions; }

    JsonNode reconstruct(String owner, UUID id, Request request) throws IOException {
        long start = System.nanoTime();
        if (request == null || request.attemptId() == null) throw bad("An analysis attempt ID is required");
        var settings = settings(request);
        var view = sessions.get(owner,id);
        if (!PhotometryCapture.PLUGIN.equals(view.pluginId()) || !METHOD.equals(view.parameters().path("method").asString("")))
            throw bad("Choose a saved robust six-exposure experiment");
        if (view.assets().containsKey("result")) {
            var result = sessions.json.readTree(Files.readAllBytes(sessions.source(owner,id,"result").path()));
            RobustResultEvidence.verify(result,view,sessions.json);
            if (request.attemptId().equals(view.analysisAttempt()) && settingsEqual(result,settings)) return result;
            throw conflict("This experiment already has a result; derive a new analysis to change its settings");
        }
        var key = new Key(owner,id);
        if (!running.add(key)) throw conflict("This experiment is already being reconstructed");
        boolean acquired = false, started = false;
        try {
            if (!permits.tryAcquire()) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"Exact reconstruction is busy");
            acquired = true;
            view = sessions.startAnalysis(owner,id,request.attemptId(),request.previousAttemptId());
            if (!"ANALYZING".equals(view.state())) throw conflict("This attempt was already stopped; start a new attempt");
            started = true;
            var geometry = sessions.json.treeToValue(view.parameters().get("geometry"),DisplayGeometry.class);
            var plan = RobustLightBundle.plan(geometry);
            long planned = System.nanoTime();
            if (!plan.manifest().patterns().stream().map(p -> p.id()).toList().equals(view.steps()))
                throw conflict("The saved exposure mapping differs from the selected plan");
            var evidence = CaptureEvidence.read(sessions.dir(owner,id),sessions.json);
            if (evidence != null) {
                evidence.verify(view.plan(),view.assets());
                evidence.verifyIllumination(view.plan(),sessions.json);
            }
            var cancelled = cancellation(owner,id,request.attemptId());
            var decoded = decode(owner,id,view,geometry.cameraGamma(),settings.maxPixels(),cancelled);
            long decodedAt = System.nanoTime();
            var options = new RobustPhotometry.Options(settings.epsilon(),settings.maxPixels(),
                    settings.maxDurationSeconds()*1000L,WORK_PER_PIXEL);
            var reconstruction = RobustPhotometry.reconstruct(plan.lights(),decoded.width(),decoded.height(),
                    decoded.frames(),options,cancelled);
            if (cancelled.getAsBoolean() || "CANCELLED".equals(reconstruction.termination()))
                throw conflict("Reconstruction was cancelled; no completed result was saved");
            ObjectNode result = (ObjectNode) sessions.json.valueToTree(reconstruction);
            result.put("format","fresnel-robust-photometry/1");
            result.put("method",METHOD);
            result.put("sequenceId",plan.manifest().sequenceId());
            result.put("sdkVersion",RegelsucheSdk.version());
            result.put("sourceWidth",decoded.sourceWidth());
            result.put("sourceHeight",decoded.sourceHeight());
            result.put("sampleStep",decoded.sampleStep());
            result.put("evidenceKind",view.parameters().path("evidenceKind").asString("OPTICAL_UNVALIDATED"));
            result.put("physicalAccuracyValidated",false);
            result.put("captureProvider",view.captureProvider());
            result.put("epsilon",settings.epsilon());
            result.put("maxPixels",settings.maxPixels());
            result.put("maxDurationSeconds",settings.maxDurationSeconds());
            result.put("worstInverseInfinityNorm",plan.worstInverseInfinityNorm());
            result.put("cameraGamma",geometry.cameraGamma());
            result.put("radiometry","RGB8_SRGB_GAMMA_LUMINANCE");
            result.put("sampleOriginX",decoded.originX());
            result.put("sampleOriginY",decoded.originY());
            result.put("roiWidth",decoded.regionWidth());
            result.put("roiHeight",decoded.regionHeight());
            result.set("roi",sessions.json.valueToTree(decoded.region()));
            result.put("analysisAttemptId",request.attemptId().toString());
            result.put("planningMillis",(planned-start)/1_000_000L);
            result.put("decodingMillis",(decodedAt-planned)/1_000_000L);
            result.put("wallTimeMillis",(System.nanoTime()-start)/1_000_000L);
            result.set("sourceHashes",sessions.json.valueToTree(decoded.hashes()));
            result.set("patternIds",sessions.json.valueToTree(view.steps()));
            result.set("calibratedLights",sessions.json.valueToTree(plan.lights().stream().map(l -> Map.of(
                    "id",l.id(),"x",l.x().toString(),"y",l.y().toString(),"z",l.z().toString())).toList()));
            result.set("warnings",sessions.json.valueToTree(List.of(
                    "Exact bounds assume at most one arbitrary bad exposure per pixel and the chosen linear-intensity tolerance.",
                    "Coordinate interval midpoints are illustrative and need not form a jointly feasible coefficient vector.",
                    "Input frames must already be aligned and retain identical exposure, focus, response and scene geometry.",
                    "Sampling uses upright encoded pixel coordinates inside the selected region. Nonidentity EXIF orientations are rejected. Unsampled pixels have not been reconstructed.",
                    "These computations do not establish optical accuracy or metric surface height.")));
            byte[] bytes = sessions.json.writeValueAsBytes(result);
            sessions.analysisResult(owner,id,request.attemptId(),"application/json",hash(bytes),new ByteArrayInputStream(bytes));
            return result;
        } catch (IOException | RuntimeException error) {
            if (started) {
                try { sessions.stopAnalysis(owner,id,request.attemptId(),true); }
                catch (IOException | ResponseStatusException ignored) { /* Cancellation/deletion supersedes this attempt. */ }
            }
            throw error;
        } finally {
            if (acquired) permits.release();
            running.remove(key);
        }
    }

    private static Settings settings(Request request) {
        double epsilon = request.epsilon() == null ? .005 : request.epsilon();
        int maxPixels = request.maxPixels() == null ? 1024 : request.maxPixels();
        int duration = request.maxDurationSeconds() == null ? 60 : request.maxDurationSeconds();
        if (!Double.isFinite(epsilon) || epsilon < 0 || epsilon > .1 || maxPixels < 1 || maxPixels > 4096
                || duration < 1 || duration > 120) throw bad("Use tolerance 0–0.1, 1–4096 sampled pixels and a 1–120 second budget");
        return new Settings(epsilon,maxPixels,duration);
    }

    private static boolean settingsEqual(JsonNode result, Settings settings) {
        return result.path("epsilon").asDouble() == settings.epsilon()
                && result.path("maxPixels").asInt() == settings.maxPixels()
                && result.path("maxDurationSeconds").asInt() == settings.maxDurationSeconds();
    }

    private BooleanSupplier cancellation(String owner, UUID id, UUID attempt) {
        return new BooleanSupplier() {
            long nextCheck;
            boolean stopped;
            @Override public boolean getAsBoolean() {
                if (Thread.currentThread().isInterrupted() || stopped) return true;
                long now = System.nanoTime();
                if (now < nextCheck) return false;
                nextCheck = now + 100_000_000L;
                try {
                    var latest = sessions.get(owner,id);
                    stopped = !attempt.equals(latest.analysisAttempt()) || !"ANALYZING".equals(latest.state());
                } catch (IOException | ResponseStatusException error) { stopped = true; }
                return stopped;
            }
        };
    }

    private Decoded decode(String owner, UUID id, View view, double gamma, int maximumPixels,
                           BooleanSupplier cancelled) throws IOException {
        var first = view.assets().get(view.steps().getFirst());
        int sourceWidth = first.width(), sourceHeight = first.height();
        var region = region(view.parameters());
        int originX = Math.max(0,(int) Math.ceil(region.left()*sourceWidth-.5));
        int originY = Math.max(0,(int) Math.ceil(region.top()*sourceHeight-.5));
        int regionWidth = Math.min(sourceWidth,(int) Math.ceil(region.right()*sourceWidth-.5))-originX;
        int regionHeight = Math.min(sourceHeight,(int) Math.ceil(region.bottom()*sourceHeight-.5))-originY;
        if (regionWidth < 1 || regionHeight < 1) throw bad("The selected region contains no image pixel centers");
        int stride = Math.max(1,(int) Math.ceil(Math.sqrt((double) regionWidth*regionHeight/maximumPixels)));
        while ((long) ((regionWidth+stride-1)/stride)*((regionHeight+stride-1)/stride) > maximumPixels) stride++;
        int width = (regionWidth+stride-1)/stride, height = (regionHeight+stride-1)/stride;
        var frames = new double[6][width*height];
        var hashes = new LinkedHashMap<String,String>();
        for (int index = 0; index < view.steps().size(); index++) {
            if (cancelled.getAsBoolean()) throw conflict("Reconstruction was cancelled before decoding finished");
            String step = view.steps().get(index);
            var source = sessions.source(owner,id,step);
            if (source.asset().width() != sourceWidth || source.asset().height() != sourceHeight)
                throw conflict("Capture dimensions differ");
            // Revalidate the immutable source before using it as measurement evidence.
            if (Files.size(source.path()) != source.asset().byteLength() || source.asset().byteLength() > IMAGE_BYTES)
                throw conflict("Stored source byte length no longer agrees with the experiment");
            byte[] bytes = Files.readAllBytes(source.path());
            if (bytes.length != source.asset().byteLength() || !hash(bytes).equals(source.asset().sha256()))
                throw conflict("Stored source checksum no longer agrees with the experiment");
            UprightImage.requireUpright(bytes);
            try (var input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
                var readers = ImageIO.getImageReaders(input);
                if (!readers.hasNext()) throw bad("Unsupported capture image");
                var reader = readers.next();
                try {
                    reader.setInput(input,true,true);
                    if (reader.getWidth(0) != sourceWidth || reader.getHeight(0) != sourceHeight)
                        throw conflict("Stored source dimensions no longer agree with the experiment");
                    var parameters = reader.getDefaultReadParam();
                    parameters.setSourceRegion(new Rectangle(originX,originY,regionWidth,regionHeight));
                    parameters.setSourceSubsampling(stride,stride,0,0);
                    BufferedImage image = reader.read(0,parameters);
                    if (image.getWidth() != width || image.getHeight() != height) throw bad("Image decoder changed the sampling grid");
                    var color = image.getColorModel();
                    if (!color.getColorSpace().isCS_sRGB() || color.getNumColorComponents() != 3
                            || java.util.Arrays.stream(color.getComponentSize()).anyMatch(bits -> bits != 8))
                        throw bad("Export all six images as opaque upright sRGB RGB8 PNG or JPEG with identical conversion settings; grayscale, 16-bit and other color profiles are not accepted for this reconstruction");
                    for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
                        int rgb = image.getRGB(x,y), red = (rgb >>> 16)&255, green = (rgb >>> 8)&255, blue = rgb&255;
                        if ((rgb >>> 24) != 255) throw bad("Camera frames must be opaque");
                        frames[index][y*width+x] = Math.max(red,Math.max(green,blue)) >= 254 ? 1
                                : .2126*Math.pow(red/255.0,gamma) + .7152*Math.pow(green/255.0,gamma)
                                + .0722*Math.pow(blue/255.0,gamma);
                    }
                } finally { reader.dispose(); }
            }
            hashes.put(step,source.asset().sha256());
        }
        return new Decoded(width,height,sourceWidth,sourceHeight,stride,originX,originY,regionWidth,regionHeight,region,
                frames,Map.copyOf(hashes));
    }

    private static Region region(JsonNode parameters) {
        var value = parameters.has("roi") ? parameters.get("roi") : parameters.get("region");
        if (value == null || value.isNull()) return new Region(0,0,1,1);
        for (String coordinate : List.of("left","top","right","bottom"))
            if (!value.path(coordinate).isNumber()) throw bad("Select a nonempty normalized image region");
        var r = new Region(value.path("left").asDouble(),value.path("top").asDouble(),
                value.path("right").asDouble(),value.path("bottom").asDouble());
        if (!Double.isFinite(r.left()) || !Double.isFinite(r.top()) || !Double.isFinite(r.right()) || !Double.isFinite(r.bottom())
                || r.left() < 0 || r.top() < 0 || r.right() > 1 || r.bottom() > 1 || r.left() >= r.right() || r.top() >= r.bottom())
            throw bad("Select a nonempty normalized region inside the camera image");
        return r;
    }
}
