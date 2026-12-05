package org.fresnel.backend.api.photometry;

import org.fresnel.measurement.photometry.DisplayGeometry;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipInputStream;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class RobustLightDownloadTest {
    @Test void downloadsZipUsingTheValidatedGeometryRoute() throws Exception {
        var mapper = new ObjectMapper();
        var http = MockMvcBuilders.standaloneSetup(new DisplayPhotometryController(mapper)).build();
        String url = "/api/measurements/display-photometric-stereo/robust-candidates";
        var geometry = new DisplayGeometry(500,300,360,240,450,0,150,8,12,200,2.2);
        byte[] archive = http.perform(post(url).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(geometry)))
                .andExpect(status().isOk()).andExpect(content().contentType("application/zip"))
                .andExpect(header().string("Content-Disposition","attachment; filename=robust-light-candidates.zip"))
                .andReturn().getResponse().getContentAsByteArray();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(archive))) {
            String selected = null;
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry())
                if (entry.getName().equals("plan.tsv")) selected = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
            assertNotNull(selected);
            assertEquals("""
                    status\tOPTIMUM
                    subsets\t28
                    robust\t28
                    worstInverseInfinityNorm\t93656257532698340000000000/1132095718748876698507861
                    light\tinner-1
                    light\tinner-3
                    light\tinner-4
                    light\touter-1
                    light\touter-3
                    light\touter-4
                    """, selected);
        }
        http.perform(post(url).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
    }
}
