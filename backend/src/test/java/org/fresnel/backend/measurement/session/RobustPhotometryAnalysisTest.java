package org.fresnel.backend.measurement.session;

import org.fresnel.measurement.photometry.DisplayGeometry;
import org.fresnel.measurement.photometry.RobustLightBundle;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipInputStream;
import static org.junit.jupiter.api.Assertions.*;

class RobustPhotometryAnalysisTest {
    @TempDir Path data;
    final DisplayGeometry geometry = new DisplayGeometry(500,300,360,240,450,0,150,8,12,200,1);
    final UUID id = UUID.randomUUID();
    final JsonMapper json = JsonMapper.builder().build();
    MeasurementSessions sessions;
    RobustPhotometryAnalysis analysis;

    @BeforeEach void setup() throws Exception {
        sessions = new MeasurementSessions(json,data.toString());
        analysis = new RobustPhotometryAnalysis(sessions);
        var plan = RobustLightBundle.plan(geometry);
        sessions.create("alice",id,new MeasurementSessions.Plan("display-photometric-stereo",
                json.valueToTree(Map.of("method","ROBUST_SIX","geometry",geometry,"evidenceKind","SYNTHETIC")),
                plan.lights().stream().map(l -> l.id()).toList()));
        for (int i = 0; i < plan.lights().size(); i++) {
            var light = plan.lights().get(i);
            double value = .04 + .1*ratio(light.x()) + .05*ratio(light.y()) + .5*ratio(light.z()) + (i == 0 ? .27 : 0);
            int channel = (int) Math.round(value*255);
            var image = new BufferedImage(64,32,BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++)
                image.setRGB(x,y,channel*0x010101);
            var out = new ByteArrayOutputStream();
            ImageIO.write(image,"png",out);
            var bytes = out.toByteArray();
            sessions.put("alice",id,light.id(),"image/png",MeasurementSessions.hash(bytes),new ByteArrayInputStream(bytes));
        }
    }

    private static double ratio(de.regelsuche.sdk.optimization.MeasurementPlanning.Ratio value) {
        return value.numerator().doubleValue()/value.denominator().doubleValue();
    }

    @Test void reconstructsAndPersistsTheBoundedGridWithImmutableSourceEvidence() throws Exception {
        var request = new RobustPhotometryAnalysis.Request(UUID.randomUUID(),null,.002,1,30);
        var result = analysis.reconstruct("alice",id,request);
        assertEquals("0.5.5",result.path("sdkVersion").asString());
        assertEquals("COMPLETE",result.path("termination").asString());
        assertEquals(64,result.path("sourceWidth").asInt());
        assertEquals(32,result.path("sourceHeight").asInt());
        assertEquals(64,result.path("sampleStep").asInt());
        assertEquals(1,result.path("width").asInt());
        assertEquals(1,result.path("height").asInt());
        assertEquals(1,result.path("processedPixels").asInt());
        assertEquals("VALID",result.path("status").get(0).asString());
        assertEquals("SYNTHETIC",result.path("evidenceKind").asString());
        assertFalse(result.path("physicalAccuracyValidated").asBoolean());
        assertEquals(6,result.path("sourceHashes").size());
        double[] truth = {.04,.1,.05,.5};
        for (int c = 0; c < 4; c++) {
            assertTrue(result.path("lower").get(c).get(0).asDouble() <= truth[c]);
            assertTrue(result.path("upper").get(c).get(0).asDouble() >= truth[c]);
        }
        assertEquals("COMPLETED",sessions.get("alice",id).state());
        assertArrayEquals(json.writeValueAsBytes(result),Files.readAllBytes(sessions.source("alice",id,"result").path()));
        assertArrayEquals(json.writeValueAsBytes(result),json.writeValueAsBytes(analysis.reconstruct("alice",id,request)));
        assertThrows(ResponseStatusException.class, () -> analysis.reconstruct("bob",id,request));
        assertThrows(ResponseStatusException.class, () -> analysis.reconstruct("alice",id,
                new RobustPhotometryAnalysis.Request(UUID.randomUUID(),null,.002,1,30)));
    }

    @Test void rejectsUnboundedRequestsAndNeverReusesACancelledAttempt() throws Exception {
        var attempt = UUID.randomUUID();
        assertThrows(ResponseStatusException.class, () -> analysis.reconstruct("alice",id,
                new RobustPhotometryAnalysis.Request(attempt,null,.002,4097,30)));
        assertThrows(ResponseStatusException.class, () -> analysis.reconstruct("alice",id,
                new RobustPhotometryAnalysis.Request(attempt,null,Double.NaN,1,30)));
        sessions.startAnalysis("alice",id,attempt,null);
        sessions.stopAnalysis("alice",id,attempt,false);
        assertThrows(ResponseStatusException.class, () -> analysis.reconstruct("alice",id,
                new RobustPhotometryAnalysis.Request(attempt,null,.002,1,30)));
        assertEquals("CANCELLED",sessions.get("alice",id).state());
        assertFalse(sessions.get("alice",id).assets().containsKey("result"));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"0.5.5-preview.2", "0.5.5"})
    void archiveRoundTripPreservesRecordedSdkAndResultBytes(String savedSdkVersion) throws Exception {
        var result = analysis.reconstruct("alice",id,
                new RobustPhotometryAnalysis.Request(UUID.randomUUID(),null,.002,1,30));
        var source = sessions.get("alice",id);
        var hashes = new java.util.LinkedHashMap<String,String>();
        source.steps().forEach(step -> hashes.put(step,source.assets().get(step).sha256()));
        UUID archived = UUID.randomUUID();
        sessions.derive("alice",archived,id,new MeasurementSessions.Derivation(source.plan(),hashes));
        // Synthetic compatibility fixture: simulate the metadata of an earlier saved
        // result without claiming that today's execution used the preview SDK.
        var saved = (tools.jackson.databind.node.ObjectNode) result.deepCopy();
        if (savedSdkVersion == null) saved.remove("sdkVersion");
        else saved.put("sdkVersion",savedSdkVersion);
        byte[] savedBytes = json.writeValueAsBytes(saved);
        sessions.put("alice",archived,"result","application/json",MeasurementSessions.hash(savedBytes),
                new ByteArrayInputStream(savedBytes));
        String versionInReport = savedSdkVersion == null ? "not recorded" : savedSdkVersion;
        try (var validation = jakarta.validation.Validation.buildDefaultValidatorFactory()) {
            var documents = new ExperimentDocuments(new org.fresnel.backend.api.FresnelJobService(json,validation.getValidator()));
            var archive = new ByteArrayOutputStream();
            new MeasurementBundles(sessions,documents).export("alice",archived,archive);
            assertSdkReport(archive.toByteArray(),versionInReport,savedBytes);

            var restarted = new MeasurementSessions(json,data.toString());
            var bundles = new MeasurementBundles(restarted,documents);
            var restored = bundles.read("bob",new ByteArrayInputStream(archive.toByteArray()));
            assertEquals("COMPLETED",restored.state());
            assertEquals(source.steps(),restored.steps());
            assertEquals(MeasurementSessions.hash(savedBytes),restored.assets().get("result").sha256());
            assertArrayEquals(savedBytes,Files.readAllBytes(restarted.source("bob",restored.id(),"result").path()));
            var exportedAgain = new ByteArrayOutputStream();
            bundles.export("bob",restored.id(),exportedAgain);
            assertSdkReport(exportedAgain.toByteArray(),versionInReport,savedBytes);
        }
    }

    @Test void exportDoesNotAttributeAChangedStoredResultToAnSdk() throws Exception {
        analysis.reconstruct("alice",id,new RobustPhotometryAnalysis.Request(UUID.randomUUID(),null,.002,1,30));
        Files.writeString(sessions.source("alice",id,"result").path(),"{}",StandardCharsets.UTF_8);
        try (var validation = jakarta.validation.Validation.buildDefaultValidatorFactory()) {
            var bundles = new MeasurementBundles(sessions,new ExperimentDocuments(
                    new org.fresnel.backend.api.FresnelJobService(json,validation.getValidator())));
            var error = assertThrows(ResponseStatusException.class,
                    () -> bundles.export("alice",id,new ByteArrayOutputStream()));
            assertTrue(error.getReason().contains("Stored result checksum"));
        }
    }

    private static void assertSdkReport(byte[] archive, String savedVersion, byte[] result) throws IOException {
        String report = new String(archiveEntry(archive,"reports/summary.md"),StandardCharsets.UTF_8);
        assertTrue(report.contains("SDK for regenerating this plan: `io.github.carstenartur:regelsuche-optimization-sdk:0.5.5`."));
        assertTrue(report.contains("Saved reconstruction SDK: `" + savedVersion + "`"));
        assertFalse(report.contains("No reconstruction result has been stored."));
        assertArrayEquals(result,archiveEntry(archive,"results/result.json"));
    }

    private static byte[] archiveEntry(byte[] archive, String path) throws IOException {
        try (var zip = new ZipInputStream(new ByteArrayInputStream(archive))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry())
                if (path.equals(entry.getName())) return zip.readAllBytes();
        }
        throw new AssertionError("Missing archive entry: " + path);
    }

    @Test void changedStoredImageCannotBecomeTrustedMeasurementEvidence() throws Exception {
        String step = sessions.get("alice",id).steps().getFirst();
        Files.write(sessions.source("alice",id,step).path(),new byte[]{1,2,3});
        assertThrows(ResponseStatusException.class, () -> analysis.reconstruct("alice",id,
                new RobustPhotometryAnalysis.Request(UUID.randomUUID(),null,.002,1,30)));
        assertEquals("FAILED",sessions.get("alice",id).state());
        assertFalse(sessions.get("alice",id).assets().containsKey("result"));
    }

    @Test void samplesTheRequestedRegionBeforeApplyingTheExactPixelLimit() throws Exception {
        var source = sessions.get("alice",id);
        var parameters = source.parameters().deepCopy();
        ((tools.jackson.databind.node.ObjectNode) parameters).set("roi",json.valueToTree(
                Map.of("left",.25,"top",.25,"right",.75,"bottom",.75)));
        var hashes = new java.util.LinkedHashMap<String,String>();
        source.assets().forEach((step,asset) -> hashes.put(step,asset.sha256()));
        UUID derived = UUID.randomUUID();
        sessions.derive("alice",derived,id,new MeasurementSessions.Derivation(
                new MeasurementSessions.Plan(source.pluginId(),parameters,source.steps()),hashes));
        var result = analysis.reconstruct("alice",derived,
                new RobustPhotometryAnalysis.Request(UUID.randomUUID(),null,.002,1,30));
        assertEquals(16,result.path("sampleOriginX").asInt());
        assertEquals(8,result.path("sampleOriginY").asInt());
        assertEquals(32,result.path("roiWidth").asInt());
        assertEquals(16,result.path("roiHeight").asInt());
        assertEquals(32,result.path("sampleStep").asInt());
        assertEquals(1,result.path("processedPixels").asInt());
        assertEquals("VALID",result.path("status").get(0).asString());
        assertEquals(.25,result.path("roi").path("left").asDouble());
    }

    @Test void resultFromAnotherSourceSetIsRejectedBeforeSaveOrImport() throws Exception {
        var result = analysis.reconstruct("alice",id,new RobustPhotometryAnalysis.Request(UUID.randomUUID(),null,.002,1,30));
        var source = sessions.get("alice",id);
        var hashes = new java.util.LinkedHashMap<String,String>();
        source.steps().forEach(step -> hashes.put(step,source.assets().get(step).sha256()));
        UUID derived = UUID.randomUUID();
        sessions.derive("alice",derived,id,new MeasurementSessions.Derivation(source.plan(),hashes));
        var changed = result.deepCopy();
        ((tools.jackson.databind.node.ObjectNode) changed.path("sourceHashes")).put(source.steps().getFirst(),"0".repeat(64));
        byte[] bytes = json.writeValueAsBytes(changed);
        assertThrows(ResponseStatusException.class, () -> sessions.put("alice",derived,"result","application/json",
                MeasurementSessions.hash(bytes),new ByteArrayInputStream(bytes)));
        assertFalse(sessions.get("alice",derived).assets().containsKey("result"));
    }

    @Test void grayscaleCannotSilentlyUseADifferentTransferFunctionThanRgb() throws Exception {
        var image = new BufferedImage(1,1,BufferedImage.TYPE_BYTE_GRAY);
        image.getRaster().setSample(0,0,0,128);
        UUID gray = uniformImageSession(image);
        var error = assertThrows(ResponseStatusException.class, () -> analysis.reconstruct("alice",gray,
                new RobustPhotometryAnalysis.Request(UUID.randomUUID(),null,.002,1,5)));
        assertTrue(error.getReason().contains("RGB8"));
        var rgb = new BufferedImage(1,1,BufferedImage.TYPE_INT_RGB);
        rgb.setRGB(0,0,0x808080);
        var result = analysis.reconstruct("alice",uniformImageSession(rgb),
                new RobustPhotometryAnalysis.Request(UUID.randomUUID(),null,.002,1,5));
        assertEquals("RGB8_SRGB_GAMMA_LUMINANCE",result.path("radiometry").asString());
        assertEquals(1,result.path("processedPixels").asInt());
    }

    @Test void cancellingAnActiveAttemptCannotPublishACompletedResult() throws Exception {
        UUID attempt = UUID.randomUUID();
        try (var executor = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var task = executor.submit(() -> analysis.reconstruct("alice",id,
                    new RobustPhotometryAnalysis.Request(attempt,null,.002,1024,30)));
            long deadline = System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
            while (!"ANALYZING".equals(sessions.get("alice",id).state()) && System.nanoTime() < deadline) Thread.sleep(5);
            assertEquals("ANALYZING",sessions.get("alice",id).state());
            sessions.stopAnalysis("alice",id,attempt,false);
            var stopped = assertThrows(java.util.concurrent.ExecutionException.class,
                    () -> task.get(5,java.util.concurrent.TimeUnit.SECONDS));
            assertInstanceOf(ResponseStatusException.class,stopped.getCause());
            assertEquals("CANCELLED",sessions.get("alice",id).state());
            assertFalse(sessions.get("alice",id).assets().containsKey("result"));
        }
    }

    @Test void canonSizedSourcesAreDecodedToABoundedGridBeforeTheSolver() throws Exception {
        long start = System.nanoTime();
        var image = new BufferedImage(5472,3648,BufferedImage.TYPE_INT_RGB);
        java.util.Arrays.fill(((java.awt.image.DataBufferInt)image.getRaster().getDataBuffer()).getData(),0xffffff);
        UUID large = uniformImageSession(image);
        var result = analysis.reconstruct("alice",large,
                new RobustPhotometryAnalysis.Request(UUID.randomUUID(),null,.005,16,5));
        assertEquals(5472,result.path("sourceWidth").asInt());
        assertEquals(3648,result.path("sourceHeight").asInt());
        int samples = result.path("width").asInt()*result.path("height").asInt();
        assertTrue(samples > 0 && samples <= 16);
        assertEquals(samples,result.path("processedPixels").asInt());
        assertEquals(0,result.path("validPixels").asInt());
        assertEquals(0,result.path("work").asLong());
        for (var status : result.path("status")) assertEquals("SATURATED",status.asString());
        assertEquals(6,result.path("sourceHashes").size());
        assertEquals("SYNTHETIC",result.path("evidenceKind").asString());
        System.out.printf(java.util.Locale.ROOT,"Synthetic Canon-sized ingestion: 5472x3648, six mapped sources, %d sampled pixels, decode=%d ms, total fixture/upload/reconstruct=%d ms; no optical measurements%n",
                samples,result.path("decodingMillis").asLong(),(System.nanoTime()-start)/1_000_000L);
    }

    private UUID uniformImageSession(BufferedImage image) throws Exception {
        UUID target = UUID.randomUUID();
        var source = sessions.get("alice",id);
        sessions.create("alice",target,source.plan());
        var out = new ByteArrayOutputStream(); ImageIO.write(image,"png",out);
        byte[] bytes = out.toByteArray();
        for (String step : source.steps()) sessions.put("alice",target,step,"image/png",MeasurementSessions.hash(bytes),
                new ByteArrayInputStream(bytes));
        return target;
    }
}
