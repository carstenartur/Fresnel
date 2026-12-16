package org.fresnel.measurement.photometry;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class RegelsucheSdkTest {
    @Test void identifiesTheReleasedArtifactActuallyLoadedByMaven() {
        assertEquals("0.5.5", RegelsucheSdk.version());
        assertEquals("io.github.carstenartur:regelsuche-optimization-sdk:0.5.5", RegelsucheSdk.coordinates());
    }
}
