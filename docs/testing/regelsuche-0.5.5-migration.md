# Regelsuche SDK 0.5.5 migration

Initially prepared and verified on 15 December 2026 using Java 25.0.5 and Maven
3.9.15. The current-branch integration and its fresh verification are recorded
separately below; historical numerical results retain their original attribution.

## Scope and existing six-exposure work

`measurement-core/pom.xml` now selects
`io.github.carstenartur:regelsuche-optimization-sdk:0.5.5`. The GitHub Raw
repository and its URL property have been removed. The remaining explicit
repository is Maven Central, with release checksum failures treated as errors
and snapshots disabled. Fresnel's own version remains `0.1.10-SNAPSHOT`.

This migration reuses the previously prepared robust six-exposure integration.
Its unchanged prerequisite patch has SHA-256
`8ac71a786d617be3a2e338e91b060da8053dbd4bd0a14db4dd109571c2ffc6e6`
and is based on Fresnel commit
`cba61d759e2d3217faeac0c7ab0fe18b3ea94dbe`. No second planner or inverse solver
has been added. The existing budget, cancellation, image-ingestion and capture
tests remain in place.

The delivered migration-only patch applies after that prerequisite. The
alternative complete patch applies directly to the stated clean Fresnel base.
They produce the same final files; choose one application path when reproducing
the original preparation. That preparation stage did not create a release,
remote branch, pull request or tag.

## Published artifact and source identity

The official [0.5.5 release](https://github.com/carstenartur/Regelsuche/releases/tag/v0.5.5)
was published on 13 December 2026 at 03:13:03 UTC and is not a prerelease.
Its annotated tag resolves to release commit
`817dbfd6dac52b7efb2db48ab205a69b4472de54`.

| Artifact | Maven Central JAR SHA-256 |
|---|---|
| `regelsuche-optimization-sdk:0.5.5` | `5055f8b42a6e413babae1ab0f53b1ebab4d14470eba700321a2e9ee0f000df66` |
| `regelsuche-measurement-core:0.5.5` | `ddeacafb19bca3dee083bdedabba1ee12ed3d6dc79a574a36e1b4c1eec18e39e` |

[Machine-readable provenance](../dependencies/regelsuche-sdk-0.5.5.json)
records exact URLs, byte lengths and SHA-256 values for the seven runtime
Regelsuche JARs, their seven POMs and the parent POM. The independently downloaded
JARs matched separately downloaded Central SHA-1 checksums. The parent POM also
matches the root-POM hash in the official release manifest.

Maven resolved these artifacts itself using Central as the only Maven
repository. No Regelsuche 0.5.5 artifact was present in the Maven cache before
that resolution; unrelated cached Maven artifacts were reused. The subsequently
loaded POMs and JARs matched all fifteen independently recorded SHA-256 values
and had Central repository tracking entries. The effective POM contains no
GitHub Raw repository.

## Transitive dependencies

All seven Regelsuche runtime modules resolve to **0.5.5**: optimization-sdk,
search, math-algorithms, measurement-core, core, egraph and validation. Their
direct dependency declarations are unchanged from Preview.2. No mixed preview
or snapshot Regelsuche dependency remains in either Fresnel module's resolved
dependency tree.

Fresnel's existing Spring Boot 4.2.0 BOM still controls shared libraries:

| Dependency | Upstream request | Resolved in Fresnel |
|---|---|---|
| Jackson 2 core, databind and YAML | 2.23.0 | 2.21.8 |
| Jackson annotations | 2.23 | 2.21 |
| SnakeYAML via Jackson YAML | 2.5 | 2.7 |
| Backend's separate `tools.jackson` core/databind | Existing backend dependency | 3.1.8 |

The migration adds no version override or exclusion. Jackson 2 and the backend's
Jackson 3 use their existing separate coordinates/packages. The regression and
packaged application checks exercise Fresnel's photometry use of this resolved
classpath; they do not qualify every unrelated SDK API against the BOM override.
Database and Graal entries in the Regelsuche parent dependency-management section
do not become dependencies of this SDK path. Fresnel's own existing persistence
dependencies remain part of the backend.

The seven Regelsuche JARs contain no duplicate class names. Their combined size
changes from 6,941,859 bytes in Preview.2 to 9,012,717 bytes in 0.5.5. This is an
artifact-size measurement, not a memory or speed benchmark.

## Planning and reconstruction compatibility

The actual Preview.2 and Central release JARs have byte-identical class files
for `MeasurementPlanning`, its nested types, `OptimizationBudget` and
`CancellationToken` (15 classes), and every class in `regelsuche-measurement-core`
(21 classes). The published source JARs for `MeasurementPlanning.java` and
`CalibratedLightPlans.java` also match the release-tag source blobs. Class-file
major version 69 requires Java 25.

Both `selectLights` overloads and `reconstructPhotometry` retain their signatures.
The whole optimization SDK is not byte-identical: its other APIs include
additions, changes and removals. The compatibility statement is specific to
Fresnel's used photometry path.

`RegelsucheSdkCompatibilityTest` promotes five compact checks from the historical
synthetic qualification into the ordinary Maven regression suite:

- The ordered six lights, rational matrix, exact condition bound and sequence ID
  match the original preview plan for a 500 by 300 mm display at 450 mm distance.
- Clean readings recover the known ambient and diffuse response coefficients.
- One arbitrary corrupted reading retains the same result and outlier mask.
- Nonzero input tolerance retains the historical coefficient bounds.
- The deliberately incompatible two-outlier fixture remains `MODEL_MISMATCH`.

These same five tests were also compiled and run separately against the real
Preview.2 and 0.5.5 JARs: five passed under each, without skips. Existing tests
continue to cover every outlier position, work/time limits, cancellation,
ambiguous or nonphysical results, image geometry and archive source identity.

## Truthful provenance for current and saved results

`RegelsucheSdk.version()` reads the loaded SDK's Maven `pom.properties`, rather
than duplicating the POM version in Java strings. Current plan responses and
new reconstructions report that version. Future benchmark outputs record
`RegelsucheSdk.coordinates()`.

An exported archive distinguishes the current SDK for plan regeneration from
the version recorded in its stored reconstruction. Preview results remain
Preview results after reopening, import and re-export; missing historical
version information is reported as `not recorded`. An experiment without a
saved result does not claim that reconstruction has already occurred. The
stored result's length and hash are checked before its provenance is exported.

The old qualification document and synthetic comparison fixture retain their
Preview.2 attribution. No historical timing or accuracy value is relabelled
as a new release measurement.

## Reproduce the Maven checks

Use a Java 25 JDK and Maven 3.9.9 or newer in the Maven 3 series. The ordinary
project command runs Java regressions, existing coverage gates, frontend
dependency contracts and the production frontend build:

```bash
java -version
mvn -version
mvn -B -ntp verify
```

For focused Java verification and the transitive graph:

```bash
mvn -B -ntp -Pno-frontend verify
mvn -B -ntp -Pno-frontend \
  org.apache.maven.plugins:maven-dependency-plugin:3.8.1:tree \
  -Dverbose -DoutputFile=target/dependency-tree.txt
```

To restrict Maven to Central while checking this module, use the supplied
verification settings. A fresh temporary local repository can additionally be
selected with `-Dmaven.repo.local=/path/to/new/fresnel-central-proof`.

```bash
mvn -B -ntp -s docs/testing/maven-central-only-settings.xml \
  -pl measurement-core -am verify
```

The recorded executor runs were `mvn -Pno-frontend verify`, followed by
`mvn -DskipTests package` with the production frontend and complete dependency
tree. The latter avoids repeating the already successful Java suite; its four
Node dependency-contract tests and TypeScript/Vite build still run. The executor
also required its existing HTTPS proxy and system trust store for Maven and
Mockito 5.24.0 as a JVM startup agent. JaCoCo remained enabled. These executor
settings are not added to the application or its normal Maven configuration.

| Java module | Discovered | Passed | Skipped | Instruction coverage |
|---|---:|---:|---:|---:|
| optics-core | 161 | 161 | 0 | 91.24% |
| measurement-core | 59 | 57 | 2 | 94.66% |
| backend | 318 | 317 | 1 | 82.99% |
| Total | 538 | 535 | 3 | All unchanged 75% gates passed |

There were no Java failures or errors. The three skips are two opt-in numerical
benchmarks and the unconfigured external Photographer interoperability test.

A separate check started the repackaged production JAR, including the built
frontend, on loopback with isolated data. Fourteen real HTTP requests passed:
plan retrieval reported SDK 0.5.5 through the nested-JAR classloader, six
synthetic 2-by-2 RGB8 PNG uploads included one corrupted exposure, and all four
reconstructed pixels were valid with all known coefficients enclosed. Archive
export, import and repeated export preserved the stored result and provenance.
The server was stopped afterwards. The delivered evidence bundle includes the
reusable Python standard-library probe, inputs, HTTP results and archive.

The full browser/container suites and a physical-camera qualification were not
part of the 15 December rerun. No photometric speedup or new optical accuracy
claim follows from the migration.

## Integration on the current branch, 16 December 2026

The existing complete patch (SHA-256
`bb7665be291be55d0c34478456f9474a3299849026056209c630a88539be51a1`)
was applied without changes to its implementation on Fresnel commit
`e9266227539117367e5ca6dfd5e4c95ec93fce9f`. This reuses the six-exposure
workflow and migration prepared earlier. It adds no second implementation of
the Regelsuche planner or exact reconstruction.

The citation checks added since the patch was prepared now require the current
SDK version **0.5.5** and its release DOI
[10.5281/zenodo.25141550](https://doi.org/10.5281/zenodo.25141550).
The current dependency and all metadata were updated together. The references
for Fresnel **0.1.9** and its **0.5.5-preview.2** experiment remain intact.
The four existing citation tests now live in the normal backend test sources,
so the canonical `mvn verify` command checks them without adding another CI
gate. The standalone release verifier compiles the same source file; the test
implementation is not duplicated.

Fresh verification used Java **25.0.5** and Maven **3.10.2**:

- The citation contract first failed on the old preview-only expectation and
  then passed all **4 tests** with the updated dependency and metadata.
- After the citation tests were integrated, `mvn -Pno-frontend verify`
  discovered **542 tests**: **539 passed**, with the same three documented
  opt-in/external tests skipped. All unchanged
  coverage thresholds passed (91.24% optics, 94.66% measurement, 82.99% backend).
- All **15 resolved Regelsuche POMs and JARs** were checked again against the
  byte counts and SHA-256 values in the provenance manifest; every value matched.
- The pinned Node build passed its **4 dependency-contract tests**, TypeScript
  compilation and Vite production bundling.
- The complete ordinary Playwright suite ran against the built production JAR:
  **88 tests passed**, with **3 opt-in network/timing tests skipped** and no
  retries. It includes the real HTTP/storage/SDK six-exposure reconstruction,
  mapped uploads, saved-result reopening, validity masks and cancellation.

The first local full-gate attempt found an installed Chromium launcher without
its browser binary. The browser suite was then rerun successfully using an
already available Chrome Headless Shell **159.0.8154.6**, matching the version
requested by Playwright, against the same production frontend. No browser
assertion was disabled. The two Docker-backed Photographer integration tests
cannot run in this executor because it has no Docker environment; the unchanged
CI command includes those tests on its Docker-capable runner.

The executor uses its current HTTPS proxy and system trust store. Mockito is
loaded as a JVM startup agent because dynamic self-attachment is unavailable;
JaCoCo remains enabled. These local runtime settings are outside the repository.
No software release or tag is part of this integration, and the historical
qualification is not relabelled as a new optical or performance result.
