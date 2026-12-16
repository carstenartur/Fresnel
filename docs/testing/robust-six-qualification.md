# Robust six-exposure workflow: qualification and comparison

## Scope and evidence

This change connects the selected six illuminations to the existing scanner,
Photographer capture protocol, manual source mapping and experiment archive.
It uses the existing Regelsuche SDK for both planning and exact reconstruction;
Fresnel does not implement a second inverse solver. The ordinary browser
photometry solver remains available and is used unchanged as the numerical
comparison baseline.

The implementation was prepared against Fresnel commit
`cba61d759e2d3217faeac0c7ab0fe18b3ea94dbe`, after the integration of PR #229.
The original qualification used
`io.github.carstenartur:regelsuche-optimization-sdk:0.5.5-preview.2`, from immutable
Regelsuche commit `f43e25ddb7141f2b0fd257b02e343622c894ad0c`.
The SDK JAR SHA-256 is
`fc158dbc24dfbc4cc6cda9fdeef1413d21bb71362237b331f1255460c64cda43`.

The current dependency is the released SDK **0.5.5** from Maven Central.
Its separate [migration verification](regelsuche-0.5.5-migration.md) records
the release provenance and the compatibility regressions. All recorded results
and timings below still describe the original **0.5.5-preview.2** qualification;
they have not been rerun or relabelled as release benchmarks. The commands below
use the dependency currently selected by `measurement-core/pom.xml`, and new
benchmark output records its actual Maven coordinates.

**All numerical accuracy and performance results below are synthetic.** No real
G5 X Mark II, display radiometry or optical reference surface was measured.
The [Canon practice procedure](robust-six-canon-g5x-ii.md) is supplied for that
separate qualification.

## Reproduce the checks locally

Use Java 25 and Maven. The normal frontend profile installs the repository's
pinned Node toolchain, checks the lockfile/dependency contracts and builds the
packaged frontend.

```bash
# Java regression suite, frontend contract tests and production package;
# retains the existing JaCoCo instruction-coverage gates.
mvn -B -ntp verify

# Complete existing browser and Photographer container integration suites.
# Requires Docker for PhotographerContainerIT and a usable Chromium installation.
mvn -B -ntp -Dfresnel.e2e.skip=false verify

# Reproduce the exact SDK accuracy/scaling experiment (several minutes).
mvn -B -ntp -pl measurement-core -am \
  -Dfresnel.photometry.benchmark=true test

# Measure the actual production TypeScript solver in Chromium on those datasets.
# This particular benchmark uses an empty browser page, so it needs no web server.
(
  cd frontend
  PATH="$PWD/../backend/target/node:$PATH" \
    E2E_NO_WEBSERVER=1 FRESNEL_PHOTOMETRY_BENCHMARK=1 \
    ../backend/target/node/npm run e2e -- photometry-comparison.spec.ts
)
```

The exact benchmark writes
`measurement-core/target/robust-photometry-benchmark.json` and
`measurement-core/target/robust-photometry-camera-benchmark.json`. The browser
comparison writes `frontend/test-results/photometry-comparison.json`. The files
include source data, ground truth, calibration coefficients, termination states
and timing definitions. Normal regression runs do not repeat the expensive
scaling experiment.

For a machine with an existing Chromium executable, set
`PLAYWRIGHT_CHROMIUM_EXECUTABLE_PATH` to its absolute path and add
`-Dfresnel.e2e.install.skip=true`. This skips only browser installation, not
browser tests. Without Docker, the packaged-browser part can be run explicitly:

```bash
mvn -B -ntp -Dfresnel.e2e.skip=false \
  -Dfresnel.e2e.install.skip=true -Dit.test=PlaywrightE2EIT verify
```

This is a narrower run than the complete container integration command. It must
not be reported as a successful Docker or physical-camera test. On executors
where Mockito cannot attach to the JVM, load the resolved `mockito-core` JAR as
a JVM startup `-javaagent`; preserve the JaCoCo agent and coverage gates. The
delivered qualification report records the exact runtime differences used in
this session.

### Regression coverage

| Area | Behaviour checked |
|---|---|
| Plan and raster | Executable selected IDs agree with ZIP plan; pattern pixel digests agree; geometry changes sequence identity. |
| Exact SDK adapter | Known model with outlier in each of six positions; bounded-noise enclosure; incompatible readings; ambiguity; overflow; work/time limits; cancellation before and inside the SDK. |
| Capture service | Six selected patterns only; existing display hash and presentation acknowledgement; idempotent retry; no fabricated dark/flat capture. |
| Source ingestion | Explicit ID mapping, image dimensions, immutable SHA-256, upright orientation, compatible RGB8/sRGB samples, ROI crop and bounded subsampling. |
| Large inputs | Six mapped Canon-sized 5472×3648 synthetic rasters reduce to at most the requested sample budget; no full-image exact solve. |
| Experiment evidence | Bounds and status arrays bind to the exact source hashes, ordered plan/matrix and declared provenance; incompatible imported results are rejected. |
| Browser workflow | Mode selection, six manual mappings, thumbnails, save/reconstruct, bounds and invalid maps, restore, wrong-source rejection, cancellation and upload-time geometry lock. |
| Browser camera workflow | Full-screen six-step trigger/accept continuity and interruption handling. |
| Real HTTP integration | Actual backend plan, source upload/storage, SDK reconstruction and reopening through the browser, using generated PNG files. |
| Existing functionality | Existing Java modules, browser suite, dependency contracts and frontend production build. |

The baseline missing integrated-plan route was demonstrated with a failing
regression (`expected HTTP 200, received HTTP 404`) before the new route was
implemented. Separate regression checks exposed and fixed mismatched-result
provenance, grayscale radiometry and an ordinary `job.fresnel` mistakenly exported
for a robust illumination plan.

## Recorded verification on 13 December 2026

The final root Maven `verify` run passed in 2 minutes 44 seconds, including the
production frontend and the packaged application browser tests. Java 25.0.5.1,
Maven 3.10.2 and the Maven-installed Node 20.19.2 were used. The existing JaCoCo
instruction-coverage gates remained enabled and unchanged.

| Check | Result |
|---|---|
| `optics-core` Surefire | 161 passed; no skips, failures or errors |
| `measurement-core` Surefire | 51 passed; 2 opt-in benchmark cases skipped in the normal run |
| `backend` Surefire | 313 passed; 1 external Photographer interop case skipped without its pairing configuration |
| Java total | 528 discovered; 525 passed; 3 skipped; zero failures/errors |
| Packaged application Failsafe | 2 passed: packaged HTML validation and the Playwright runner |
| Full Playwright run | 88 passed; 3 expected skips; zero failures; retries remained zero |
| JaCoCo instructions | Optics 91.24%; measurement 94.87%; backend 82.95%; all existing 75% gates met |
| Opt-in numerical/scaling experiments | Executed separately; JSON evidence includes termination states and known truth |

The three Playwright skips are the opt-in timing experiment and two existing
Photographer network scenarios requiring configured container fixtures. The
separate timing experiment passed when explicitly enabled. Docker was not
available, so `PhotographerContainerIT` was not selected; this is not a successful
container interoperability qualification. No physical camera test was possible.

Playwright 1.65.2's bundled browser could not be downloaded in this executor
(HTTP 403). The recorded browser runs used the explicitly configured existing
Chromium 158.0.8127.0 and FFmpeg 7.1.6, with the browser-installer-only skip.
The executor also required Mockito's resolved 5.24.0 JAR as a JVM startup agent;
JaCoCo remained active. These are execution-environment differences, not disabled
assertions or lowered coverage thresholds.

The first full browser run had 86 passes, 3 skips and two renderer `Target
crashed` errors: one unchanged BOS capture test and the new robust HTTP workflow.
Both tests then passed individually with diagnostic browser logging; the second
complete run passed all 88 enabled tests. The cause of the original crashes
remains undetermined. Initial and final logs are retained in the delivered
qualification bundle; no successful rerun erases the failed observations.

## Accuracy against known synthetic truth

The comparison uses a 500×300 mm geometric screen model, distance 450 mm,
camera offset (0,0), and six selected two-ring lights. Every sample has known
ambient and diffuse coefficients. The same-light control calls the actual
`frontend/src/photometry/solve.ts` with the same six directional readings plus
an ideal dark and flat reference. It therefore consumes **eight** input images
and tests solver behaviour, not the default conventional capture's different
eight-direction layout.

| Synthetic case, 16 samples each | Exact SDK result | Existing same-light control |
|---|---|---|
| Exact model, no outlier | 16 valid; coefficient midpoint error 0 at exported double precision; max angular error about 0.0000012° | 16 valid; max angular error about 0.0000194° |
| One +0.27 outlier per sample | Same exact recovery; true vector inside all 16 enclosures | 16 valid; max angular error about 0.0000194° |
| One outlier plus bounded noise; ε = 0.0005 | 16 valid; truth inside all 16 enclosures; max angular error 0.08121°; max coordinate midpoint error 0.0006832 | 16 valid; max angular error 0.09759° |
| Two incompatible outliers | All 16 rejected as `MODEL_MISMATCH` | 9 accepted; max angular error among accepted samples 44.53° |

Tiny angular errors in the exact cases are floating-point display/metric effects.
These tests establish neither a general accuracy advantage nor statistical
coverage. The two-outlier case is a stress fixture: other two-outlier datasets
can imitate a different valid surface, so universal rejection is not promised.

A separate synthetic camera-response probe applies gamma 2.2 and eight-bit
quantization before decoding. With ε = 0.005, all 64 known coefficient vectors
were enclosed; elapsed exact-adapter time was 3.101 seconds. Input decimals
reached seventeen significant digits. This tests realistic numerical input
complexity, but does not measure sensor noise, display response or optical error.

The benefit demonstrated here is reconstruction of ambient and diffuse response
from six readings together with explicit model-dependent enclosures. The
ordinary method already handles the isolated outlier well in these controlled
examples. The benchmark does not justify advertising a large general gain in
physical accuracy.

## Acquisition count

| Configuration | Directional exposures | Reference exposures | Total |
|---|---:|---:|---:|
| Robust SDK plan | 6 | 0 required by reconstruction | 6 |
| Same-light benchmark control | 6 | dark + flat | 8 |
| Ordinary default scanner | 8 | dark + flat | 10 |
| Ordinary four-light scanner | 4 | dark + flat | 6 |

The six-versus-ten default comparison removes four exposures, or 40%. This is an
image-count comparison, not a measured reduction in acquisition time. Count
setup images, calibration and repetitions separately when assessing total effort.

## Exact reconstruction scaling

Measured on Java 25.0.5.1, with nine processors visible to the JVM, **one solver
thread** and JaCoCo enabled. Pixels have distinct synthetic surface parameters;
there is no repeated-pixel cache. Timings include the exact SDK and adapter but
exclude image decoding, network transfer and plan generation. The execution
host is shared, so the numbers are observations rather than latency guarantees.

| Requested grid | Samples | SDK ε = 0 | SDK ε = 0.001 | Existing solver in Chromium, median |
|---|---:|---:|---:|---:|
| 16×16 | 256 | 1.591 s | 9.065 s | 0.305 ms |
| 32×32 | 1,024 | 5.765 s | 37.355 s | 1.285 ms |
| 64×64 | 4,096 | 22.655 s | Time limit at 120 s; 2,583 valid | 4.242 ms |
| 512×512 | 262,144 | Not executed; exceeds supported exact grid | Not executed | 281.6 ms |

The interrupted SDK run attempted 2,585 pixels and left explicit time-limit
statuses; attempted and successfully solved counts must not be conflated. The
browser baseline was compiled from the unmodified production source and
executed in Chromium 158.0.8127.0. It uses floating-point least squares and a
heuristic outlier test, not exact adversarial-error bounds. Runtime ratios
therefore compare different work as well as different runtimes.

A linear projection from the measured serial rates is approximately 30.7 hours
for 20 million zero-tolerance samples, or about 8.4 days using the completed
1,024-sample nonzero-tolerance rate. **These are extrapolations, not measured
20-megapixel reconstructions.** Larger rational numbers, resource contention and
different data may change the rate. Naive full-frame exact decoding is not a
practical production path with the pinned SDK.

The application consequently enforces a sampled preview: default 1,024 samples,
maximum 4,096, default 60 seconds and maximum 120 seconds. It retains full-size
sources and records the crop origin, sampling stride and incomplete masks. The
Canon-sized synthetic input regression demonstrates image ingestion at
5472×3648: six mapped source files, 15 samples under a budget of 16, roughly
792 ms decoder time and 2.443 s for fixture/upload/reconstruction in its measured
run. The source was deliberately saturated so no SDK inversion was needed;
this isolates large-image ingestion from exact solver cost.

### Further scaling belongs in Regelsuche

The pinned `reconstructPhotometry()` rebuilds fifteen four-row matrix inverses
for each pixel and, with nonzero tolerance, examines up to 240 boundary vertices.
A useful next SDK change is a prepared decoder that validates/calculates the
fixed light matrix once and reuses it across a bounded batch. Tiled processing
and bounded parallelism can then be added around that API. Any floating-point
acceleration would need its own certification or exact fallback before retaining
the same bounds claim. No speedup for those future changes is claimed here.

Adding a second approximate or exact solver in Fresnel would split correctness
and maintenance responsibility. This patch instead makes the current exact
capability usable and its measured limits visible, while retaining the existing
fast reconstruction for denser images.

## Interpretation and practical limits

- Light coefficients are geometry-derived ideal estimates rounded to nine
  decimal places. They are not measurements of actual screen radiance or camera
  sensitivity.
- Intervals are coordinate enclosures conditional on calibrated coefficients,
  bounded inlier error and at most one arbitrary bad reading per sampled pixel.
  Their midpoints need not form a feasible joint solution.
- Results distinguish a mathematical mismatch from timeout, cancellation,
  clipping, numerical failure and front-facing ambiguity. Invalid array entries
  are not usable measurements even if their storage value is zero.
- The exact path accepts upright, opaque sRGB RGB8 JPEG/PNG. Unsupported EXIF
  orientation, grayscale/16-bit conversion and other colour spaces are rejected
  explicitly. A calibrated raw-sensor pipeline is outside this input contract.
- Frames must already correspond spatially. Resampling and a successful solver
  do not prove that the camera or object stayed still. The practice procedure
  checks this separately.
- Robust experiments export their `.fresnel-exp` plan, sources and result. They
  do not export an ordinary `job.fresnel` that would regenerate a different
  illumination sequence.
- Physical accuracy, actual G5 X Mark II remote-capture compatibility and metric
  surface height remain unvalidated until a real optical test supplies the
  necessary independent evidence.
