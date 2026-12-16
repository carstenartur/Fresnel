package org.fresnel.measurement.photometry;

import de.regelsuche.sdk.optimization.MeasurementPlanning;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

/** Identifies the SDK on the running classpath, including a packaged Spring Boot application. */
public final class RegelsucheSdk {
    private static final String GROUP = "io.github.carstenartur";
    private static final String ARTIFACT = "regelsuche-optimization-sdk";
    private static final String VERSION = readVersion();

    private RegelsucheSdk() {}

    public static String version() { return VERSION; }

    public static String coordinates() { return GROUP + ":" + ARTIFACT + ":" + VERSION; }

    private static String readVersion() {
        String path = "/META-INF/maven/" + GROUP + "/" + ARTIFACT + "/pom.properties";
        try (var stream = MeasurementPlanning.class.getResourceAsStream(path)) {
            if (stream == null) throw new IllegalStateException("Regelsuche SDK Maven metadata is missing");
            var properties = new Properties();
            properties.load(new InputStreamReader(stream, StandardCharsets.UTF_8));
            String version = properties.getProperty("version");
            if (!GROUP.equals(properties.getProperty("groupId"))
                    || !ARTIFACT.equals(properties.getProperty("artifactId"))
                    || version == null || version.isBlank()) {
                throw new IllegalStateException("Regelsuche SDK Maven metadata is incomplete");
            }
            return version;
        } catch (IOException error) {
            throw new IllegalStateException("Cannot read Regelsuche SDK Maven metadata", error);
        }
    }
}
