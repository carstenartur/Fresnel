package org.fresnel.backend.measurement.session;

import org.fresnel.measurement.photometry.DisplayGeometry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class RobustMeasurementSessionsTest {
    @TempDir Path data;
    static final DisplayGeometry GEOMETRY = new DisplayGeometry(500,300,360,240,450,0,150,8,12,200,2.2);
    static final List<String> SELECTED = List.of("inner-1","inner-3","inner-4","outer-1","outer-3","outer-4");

    @Test void manualMappingMustMatchTheSelectedSixInTheirPlanOrder() throws Exception {
        var json = JsonMapper.builder().build();
        var sessions = new MeasurementSessions(json,data.toString());
        var parameters = json.valueToTree(Map.of("method","ROBUST_SIX","geometry",GEOMETRY,"evidenceKind","SYNTHETIC"));
        var plan = new MeasurementSessions.Plan("display-photometric-stereo",parameters,SELECTED);
        var id = UUID.randomUUID();
        var view = sessions.create("alice",id,plan);
        assertEquals(SELECTED,view.steps());
        assertEquals(parameters,view.parameters());
        assertEquals(view,sessions.create("alice",id,plan));
        assertThrows(ResponseStatusException.class, () -> sessions.get("bob",id));
        assertThrows(ResponseStatusException.class, () -> sessions.create("alice",UUID.randomUUID(),
                new MeasurementSessions.Plan(plan.pluginId(),parameters,List.of("inner-1","inner-2","inner-3","inner-4","outer-1","outer-2"))));
        assertThrows(ResponseStatusException.class, () -> sessions.create("alice",UUID.randomUUID(),
                new MeasurementSessions.Plan(plan.pluginId(),parameters,SELECTED.reversed())));
        assertThrows(ResponseStatusException.class, () -> sessions.create("alice",UUID.randomUUID(),
                new MeasurementSessions.Plan(plan.pluginId(),json.valueToTree(Map.of("method","ROBUST_SIX")),SELECTED)));
    }
}
