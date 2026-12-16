package org.fresnel.backend.measurement.session;

import org.fresnel.backend.security.MockMvcSecurityConfig;
import org.fresnel.backend.security.SecurityConfig;
import org.fresnel.backend.security.SecurityCredentials;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest({MeasurementSessionController.class, RobustPhotometryAnalysisController.class})
@Import({MeasurementSessions.class, MeasurementBundles.class, ExperimentDocuments.class, RobustPhotometryAnalysis.class, org.fresnel.backend.api.FresnelJobService.class, SecurityConfig.class, SecurityCredentials.class,
        MockMvcSecurityConfig.class, MeasurementSessionControllerTest.TestSecurity.class})
class MeasurementSessionControllerTest {
    @TestConfiguration(proxyBeanMethods = false) @EnableWebSecurity static class TestSecurity {}
    @TempDir static Path directory;
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("fresnel.measurements.directory", () -> directory.toString());
    }
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    static final String ROOT = "/api/measurement-sessions";
    static final String PLAN = """
            {"pluginId":"background-oriented-schlieren","parameters":{"seed":2},"steps":["reference","disturbed"]}
            """;

    @Test void anonymousCannotReadWriteOrImport() throws Exception {
        for (var req : List.of(get(ROOT), post(ROOT), post(ROOT + "/import"), put(ROOT + "/x/assets/reference"),
                delete(ROOT + "/x"), get(ROOT + "/x/bundle"), post(ROOT + "/x/robust-reconstruction"))) mvc.perform(req).andExpect(status().isUnauthorized());
    }

    @Test void privateReadSupportsRangeAndConditionalRequests() throws Exception {
        var alice = user("alice");
        var result = mvc.perform(post(ROOT).with(alice).contentType("application/json").content(PLAN))
                .andExpect(status().isOk()).andReturn();
        var id = json.readTree(result.getResponse().getContentAsByteArray()).get("id").asString();
        var path = ROOT + "/" + id + "/assets/reference";
        var out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(5, 5, BufferedImage.TYPE_INT_RGB), "png", out);
        byte[] bytes = out.toByteArray();
        String hash = MeasurementSessions.hash(bytes);
        mvc.perform(put(path).with(alice).contentType("image/png").header("X-Content-SHA256", hash).content(bytes))
                .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("CAPTURING"));
        mvc.perform(get(path).with(user("bob"))).andExpect(status().isNotFound());
        mvc.perform(get(path).with(alice).header("Range", "bytes=0-3")).andExpect(status().isPartialContent())
                .andExpect(content().bytes(java.util.Arrays.copyOf(bytes, 4)));
        mvc.perform(get(path).with(alice).header("If-None-Match", "\"" + hash + "\"")).andExpect(status().isNotModified());
        mvc.perform(get(ROOT + "/" + id + "/bundle").with(alice)).andExpect(status().isOk())
                .andExpect(content().contentType(MeasurementBundles.TYPE));
        mvc.perform(delete(ROOT + "/" + id).with(alice)).andExpect(status().isNoContent());
        mvc.perform(get(ROOT + "/" + id).with(alice)).andExpect(status().isNotFound());
    }

    @Test void robustHttpFlowPersistsInvalidPixelsInsteadOfInventingASurface() throws Exception {
        var geometry = RobustMeasurementSessionsTest.GEOMETRY;
        var plan = new MeasurementSessions.Plan("display-photometric-stereo",json.valueToTree(
                Map.of("method","ROBUST_SIX","geometry",geometry,"evidenceKind","SYNTHETIC")),
                RobustMeasurementSessionsTest.SELECTED);
        var alice = user("alice");
        var created = mvc.perform(post(ROOT).with(alice).contentType("application/json").content(json.writeValueAsBytes(plan)))
                .andExpect(status().isOk()).andReturn();
        String id = json.readTree(created.getResponse().getContentAsByteArray()).path("id").asString();
        var image = new BufferedImage(1,1,BufferedImage.TYPE_INT_RGB);
        image.setRGB(0,0,0xffffff);
        var out = new ByteArrayOutputStream();
        ImageIO.write(image,"png",out);
        byte[] bytes = out.toByteArray();
        for (String step : plan.steps()) mvc.perform(put(ROOT + "/" + id + "/assets/" + step).with(alice)
                        .contentType("image/png").header("X-Content-SHA256",MeasurementSessions.hash(bytes)).content(bytes))
                .andExpect(status().isOk());
        byte[] request = json.writeValueAsBytes(new RobustPhotometryAnalysis.Request(UUID.randomUUID(),null,.005,1,5));
        mvc.perform(post(ROOT + "/" + id + "/robust-reconstruction").with(user("bob"))
                .contentType("application/json").content(request)).andExpect(status().isNotFound());
        mvc.perform(post(ROOT + "/" + id + "/robust-reconstruction").with(alice)
                        .contentType("application/json").content(request))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status[0]").value("SATURATED"))
                .andExpect(jsonPath("$.validPixels").value(0)).andExpect(jsonPath("$.physicalAccuracyValidated").value(false))
                .andExpect(jsonPath("$.evidenceKind").value("SYNTHETIC"));
        mvc.perform(get(ROOT + "/" + id + "/assets/result").with(alice)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status[0]").value("SATURATED"));
    }
}
