package org.fresnel.measurement.photometry;

import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AdaptiveExposureTest {
    @Test void updateAfterEveryExposure() {
        var g = new DisplayGeometry(500,300,360,240,450,0,0,8,12,200,2.2);
        var readings = new TreeMap<String,Double>();
        assertEquals(AdaptiveExposure.Reason.INSUFFICIENT_EVIDENCE, AdaptiveExposure.next(g, readings, .01, 0, 8).reason());
        RobustLightBundle.plan(g).lights().forEach(light -> readings.put(light.id(), .01));
        var six = AdaptiveExposure.next(g, readings, .01, 0, 6);
        assertEquals(AdaptiveExposure.Reason.BUDGET, six.reason());
        var first = AdaptiveExposure.next(g, readings, .01, 0, 8);
        assertTrue(first.predicted() < six.uncertainty());
        assertNull(readings.put(first.nextId(), .01));
        var seven = AdaptiveExposure.next(g, readings, .01, (first.predicted()+six.uncertainty())/2, 8);
        assertEquals(AdaptiveExposure.Reason.TARGET, seven.reason());
        var second = AdaptiveExposure.next(g, readings, .01, 0, 8);
        assertNull(readings.put(second.nextId(), .01));
        var eight = AdaptiveExposure.next(g, readings, .01, 0, 8);
        assertTrue(eight.uncertainty() < seven.uncertainty());
        assertEquals(AdaptiveExposure.Reason.BUDGET, eight.reason());
        readings.put(first.nextId(), Double.NaN);
        assertThrows(IllegalArgumentException.class, () -> AdaptiveExposure.next(g, readings, .01, 0, 8));
    }
}
