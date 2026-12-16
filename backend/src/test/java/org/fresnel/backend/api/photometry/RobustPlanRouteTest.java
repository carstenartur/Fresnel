package org.fresnel.backend.api.photometry;

import org.fresnel.measurement.photometry.DisplayGeometry;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class RobustPlanRouteTest {
    @Test void exposesSixSelectedPatternsAndTheirOriginalPixels() throws Exception {
        var json = new ObjectMapper();
        var http = MockMvcBuilders.standaloneSetup(new DisplayPhotometryController(json)).build();
        var settings = json.writeValueAsString(new DisplayGeometry(500,300,360,240,450,0,150,8,12,200,2.2));
        var root = "/api/measurements/display-photometric-stereo";
        var result = http.perform(post(root + "/robust-plan").contentType(MediaType.APPLICATION_JSON).content(settings))
                .andExpect(status().isOk()).andExpect(jsonPath("$.method").value("ROBUST_SIX"))
                .andExpect(jsonPath("$.sdkVersion").value("0.5.5"))
                .andExpect(jsonPath("$.patterns.length()").value(6)).andReturn();
        var plan = json.readTree(result.getResponse().getContentAsByteArray());
        assertEquals("inner-1",plan.path("patterns").get(0).path("id").asString());
        assertFalse(plan.path("worstInverseInfinityNorm").asString().isBlank());
        for (var pattern : plan.path("patterns")) {
            byte[] png = http.perform(post(root + "/robust-patterns/" + pattern.path("id").asString())
                            .contentType(MediaType.APPLICATION_JSON).content(settings))
                    .andExpect(status().isOk()).andExpect(content().contentType(MediaType.IMAGE_PNG)).andReturn()
                    .getResponse().getContentAsByteArray();
            assertNotNull(javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(png)));
        }
        http.perform(post(root + "/robust-patterns/unknown").contentType(MediaType.APPLICATION_JSON).content(settings))
                .andExpect(status().isBadRequest());
        http.perform(post(root + "/robust-plan").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
    }
}
