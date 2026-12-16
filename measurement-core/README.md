# Fresnel Measurement Core

`measurement-core` is the framework-free boundary for camera-assisted optical
measurement workflows. It deliberately has no Spring, persistence, HTTP client,
frontend or camera-vendor dependency.

## Contracts

- `MeasurementSessionState` defines the durable Fresnel experiment lifecycle.
- `CapturePlan` is a bounded, declarative and immutable sequence of captures.
- `CaptureProvider` abstracts manual/mock capture and the future Photographer REST
  bridge.
- `CaptureProviderException` carries stable failure classifications and sanitized
  message codes rather than provider exception text.

The first supported workflow contracts are:

- `BACKGROUND_ORIENTED_SCHLIEREN` — exactly one reference followed by one or more
  disturbed captures;
- `DISPLAY_PHOTOMETRIC_STEREO` — at least three mapped directional-light captures,
  optionally accompanied by dark and flat frames.

Plans reject commands, callback URLs and paths by construction. Step counts,
settle delays, identifiers and ordered sequence indexes are bounded before a
provider can contact a camera. A displayed photometric-stereo pattern is bound by
both a stable pattern ID and a lowercase SHA-256 value.

`CaptureProvider.triggerStep(...)` is an exact-once contract. The caller supplies
the observed pattern ID/hash and an idempotency key only after the display has
acknowledged the immutable pattern. A provider must return the original committed
capture when the same normalized request is retried and reject key reuse with
changed input.

Provider health uses shared states ranging from `NOT_CONFIGURED` and `PAIRING` to
`CONNECTED`, `DEGRADED`, `DISCONNECTED`, `INCOMPATIBLE`,
`AUTHENTICATION_FAILED` and `REVOKED`. Asset metadata uses portable basenames,
explicit media types, byte lengths and lowercase SHA-256 values; full and bounded
range reads share the same verified asset identity.

## Build

```bash
mvn -pl measurement-core test
mvn -pl measurement-core verify
```

Provider implementations and durable session persistence belong in the backend.
Optical target generation and image-analysis algorithms build on this module
without depending on Photographer code.

## Robust six-exposure photometry

This module uses `io.github.carstenartur:regelsuche-optimization-sdk:0.5.5`
from Maven Central. The former GitHub Raw repository is no longer configured.
`RegelsucheSdk.version()` and `coordinates()` read the loaded artifact's Maven
metadata so plans, new results and future benchmark output identify the actual
SDK. Existing archived results retain their original recorded version.
See the [migration verification and provenance](../docs/testing/regelsuche-0.5.5-migration.md).

`RobustLightBundle.plan(geometry)` returns an executable manifest with the six
selected directional patterns, the exact nine-decimal light matrix used by
Regelsuche, the search counts and the exact worst inverse infinity norm.
`RobustLightBundle.png(geometry, id)` renders the same pattern raster as the
existing ZIP export. The sequence ID binds the algorithm version, geometry,
selected IDs and raster hashes. Ambient is estimated from these six readings;
a separate dark/flat pair is optional comparison/calibration evidence, not part
of the six-exposure reconstruction.

`RobustPhotometry.reconstruct(...)` accepts six explicitly ordered arrays of
**raw linear luminance including ambient**, with values in `[0,1]`. It calls the
pinned Regelsuche SDK `MeasurementPlanning.reconstructPhotometry()` for every
pixel. Fresnel does not implement a second inverse solver. Subtracting a dark
image before this call would change the meaning of its ambient coefficient.

The returned lower and upper arrays have the order ambient, `g_x`, `g_y`, `g_z`.
They enclose all models admitted by the SDK under the declared absolute error
tolerance and at most one arbitrary bad reading per pixel. Floating-point export
rounds these exact rational endpoints outward. These are **model bounds**, not
confidence percentages or a claim that the camera/display geometry is accurate.

Normal, albedo and ambient previews use the center of the coordinate intervals.
The center of an enclosing box need not itself be a feasible four-dimensional
model. A `VALID` status means that the model has bounds and its `g_z` interval is
front-facing; it does not certify physical accuracy. An interval crossing `g_z=0`
is `AMBIGUOUS`; backward-facing or zero-response models are `NON_PHYSICAL`.
Invalid and interrupted cells retain their explicit masks and have no inferred
surface values. No interpolation fills unfinished cells.

`outlierMask` identifies only readings whose tolerated interval is disjoint from
every prediction in the enclosing coefficient box. It is conservative: a zero
bit does not establish that the image was clean. `suspectMask` is separately
computed from the illustrative center and is only a residual warning. More than
one clipped exposure invalidates a pixel; one clipped exposure may be the
single arbitrary outlier. `MODEL_MISMATCH` is distinct from SDK work/time limits
and user cancellation.

The adapter defaults to 1,024 image samples and a 60-second whole-request budget,
with a hard maximum of 4,096 samples and 120 seconds. Every exact SDK call also
has a work limit and a time limit. There is deliberately no unbounded megapixel
mode: this SDK version rebuilds 15 four-light inverse matrices per pixel and
examines 240 vertices when the tolerance is nonzero. A reusable prepared solver
would belong in Regelsuche, not as a second implementation in Fresnel.

Run the opt-in synthetic accuracy/scaling experiment locally with Java 25:

```bash
mvn -pl measurement-core -am -Dfresnel.photometry.benchmark=true test
```

The JSON in `measurement-core/target/robust-photometry-benchmark.json` contains
the exact selected matrix, synthetic ground truth and input frames, errors,
coordinate bounds, invalid counts, work and wall time for 16×16, 32×32 and
64×64 grids. Every pixel has a distinct model; repeated-pixel cache shortcuts
are not used. Both zero and nonzero tolerance are measured. A 20-megapixel
estimate is explicitly an extrapolation from completed samples, not a measured
full-frame reconstruction. The baseline browser solver is measured separately
against these same fixtures; it is not copied into this module.
