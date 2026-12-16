package org.fresnel.backend.measurement.session;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import java.io.IOException;
import java.security.Principal;
import java.util.UUID;

/** Reconstruct the verified images already assigned to a private measurement experiment. */
@RestController
class RobustPhotometryAnalysisController {
    private final RobustPhotometryAnalysis analysis;
    RobustPhotometryAnalysisController(RobustPhotometryAnalysis analysis) { this.analysis = analysis; }

    @PostMapping("/api/measurement-sessions/{id}/robust-reconstruction")
    JsonNode reconstruct(Principal user, @PathVariable("id") UUID id,
                         @RequestBody RobustPhotometryAnalysis.Request request) throws IOException {
        return analysis.reconstruct(user.getName(),id,request);
    }
}
