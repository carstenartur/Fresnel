# Canon PowerShot G5 X Mark II: robust six-exposure practice procedure

## Status and purpose

This is a repeatable **physical test procedure**, not a report of a completed
camera measurement. The implementation and automated tests use synthetic
intensities, generated image files and simulated camera services. No photographs
from a real PowerShot G5 X Mark II were available for this qualification.

The objective is to determine whether six selected screen illuminations can
produce useful surface-normal and relative-albedo estimates on your actual
display, camera and object. The mathematical guarantee assumes a correct linear
model, a known absolute error bound on at least five readings and at most one
arbitrarily corrupted reading per sampled pixel. It does not establish those
assumptions for photographs.

Use the existing **Surface scanner** and **Saved experiments** for every run.
Keep actual camera datasets as `OPTICAL_UNVALIDATED`. A synthetic or mock-camera
dataset must be labelled `SYNTHETIC`. Neither label constitutes optical
validation. Retain the original camera files, the experiment bundle and this
completed protocol together.

## 1. Prepare an independently checkable scene

1. Mount the camera and display rigidly. Put the object approximately opposite
   the screen centre, with the camera next to or above the display. Start with a
   small matte target on a rigid planar support. Avoid metallic, translucent,
   glossy or strongly textured materials in the first measurement.
2. Measure the illuminated screen width and height, native raster, distance to
   the object centre and camera offsets. Enter the measurements in the scanner.
   Record the measurement uncertainty and a photograph of the complete setup.
   The geometric model treats screen patches as effective point sources and the
   object as compact relative to the screen distance. A large object requires
   separate spatial calibration.
3. Use a plane whose orientation can be set independently of Fresnel: for
   example, a rigid board on a measured tilt fixture. Record its reference normal
   in the camera coordinate system (image right, image up, toward the camera).
   Test front-facing and at least two nonzero tilts about each axis. A checked
   inclinometer or angle fixture supplies a reference with its own uncertainty;
   the software result cannot be its own reference.
4. Fix monitor brightness. Disable automatic brightness, dynamic contrast, HDR,
   night colour modes, screensavers and notifications. Use the same display
   profile for every run. Let the display reach a stable operating state, then
   verify stability with repeated photographs of an unchanged patch. Record the
   actual wait and observed drift; do not assume a universal warm-up duration.
5. Reduce and keep room illumination constant. A fitted ambient coefficient
   allows constant ambient light; changing room light between exposures violates
   the model. Keep the camera, subject, zoom and display geometry fixed.

## 2. Lock the camera response

Use the Canon manual's sections **M: Manual**, **Shooting in Manual Focus Mode**,
**Capturing Natural Colors (White Balance)**, **Auto Lighting Optimizer** and
**Adjusting ND Filter Settings**. Canon documents manual exposure and focus,
fixed white balance and a switchable ND filter for this model. Auto ISO can still
change exposure in manual mode, and automatic tone correction can change image
brightness. These settings must therefore be controlled for this experiment.

Suggested starting configuration (adjust once before the recorded sequence):

| Setting | Initial choice and check |
|---|---|
| Exposure mode | M; fix shutter speed and aperture. |
| ISO | Fixed ISO 125 as a starting point, not Auto ISO. |
| Aperture | Approximately f/4 as a starting point; verify depth of field. |
| Shutter | Start around 1/10 s or slower if needed; verify absence of bands and clipping on your display. This is not a guaranteed flicker-free setting. |
| Focus | Manual, checked at magnified view; do not refocus between patterns. |
| White balance | Fixed or custom; identical for all files. |
| Zoom and framing | Fixed; use upright, unmirrored, identically oriented rasters. |
| Processing | Keep picture style and noise processing identical. Disable automatic brightness/tone adjustment and exposure bracketing. |
| ND filter | Fixed Off or fixed On; never automatic during the sequence. |
| Flash | Off. |
| Image stabilization | For a rigid tripod setup, follow Canon's tripod advice and record the selected setting. |
| Files | Retain RAW plus JPEG when convenient. Fresnel's current workflow accepts JPEG/PNG, not native CR3. |

The robust input path accepts opaque 8-bit RGB/sRGB JPEGs or PNGs. It rejects
grayscale, 16-bit and other colour-space encodings with an RGB8 export
instruction, because Java's implicit colour conversion can change numerical
intensities. For example, an untagged grayscale PNG with encoded value 128 can
produce a different `getRGB()` value than an RGB PNG containing 128. This is a
software input convention, not a sensor calibration.

Processed JPEG values are not automatically linear measurements. The selected
power-law gamma is an approximation. For a stronger physical test, develop all
RAW files with one fixed documented pipeline, no per-image automatic adjustment,
and export supported upright PNGs. Use gamma 1 only when the exported samples
are actually linear. The present input path still samples display RGB; it is not
a raw sensor radiometry pipeline. Preserve conversion settings and originals.

Take repeated flat and patch exposures before the measurement. Check that the
brightest useful regions remain below clipping and the dimmest useful regions
remain above the noise floor. Increasing exposure is useful only before the
six-frame run; change settings between runs, not within a run.

## 3. Establish an error-bound hypothesis separately

The reconstruction tolerance is an **absolute bound in normalized linear
luminance**, not a percentage, standard deviation or confidence level.

Record repeated readings of a fixed homogeneous target under every selected
illumination. Estimate repeatability, black-level error, quantization after
linearization and temporal drift. Compare predictions from independently
calibrated light coefficients with held-out observations. Geometric light
coefficients alone do not account for display nonuniformity, lens shading,
extended-source effects, camera response error or interreflection.

Choose and record an error bound before evaluating the held-out test data. State
which error sources it includes. A maximum residual observed in a finite sample
is an empirical bound for that sample, not a proof for all future photographs.
If the bound changes after inspecting results, retain both runs and describe the
change. A larger tolerance may restore model compatibility while making normals
too uncertain to use; it does not demonstrate improved accuracy.

For real JPEGs, a zero tolerance usually tests an unrealistic exact arithmetic
model. Reserve zero-tolerance acceptance checks for precisely constructed
synthetic readings. Never classify inconsistent data as a solver failure merely
because a physical dataset does not fit an exact synthetic model.

## 4. Acquire the six selected exposures

1. In **Surface scanner**, choose the robust six-exposure method and prepare the
   plan. Record its sequence identity and the six pattern IDs. The selected IDs
   depend on geometry; do not assume the standard demonstration's IDs apply to
   another screen. A missing robust plan is a setup failure, not permission to
   choose six arbitrary patterns.
2. Start with a small region of the planar target and a small reconstruction
   budget. The exact method returns a sampled preview. Record original image
   dimensions, sample spacing, requested sample limit and processed sample count.
   Enlarging the displayed preview does not produce additional reconstructed
   pixels.
3. **Photographer path:** pair the existing provider, select the actual camera
   and confirm the exposure/focus locks. The adapter must advertise the required
   session, external-pattern, capture and media capabilities. Start the existing
   synchronized full-screen sequence. Do not assume that a model name alone
   establishes that the installed adapter supports remote capture.
4. For each frame, the full-screen raster must remain visible through settling,
   triggering and acceptance. Verify that exactly the six selected IDs are
   accepted in order. Leaving full screen or hiding the tab must interrupt the
   sequence. Cancel an interrupted pending shot before starting another run.
5. **Manual path:** display each selected pattern, wait for the display to settle,
   expose without disturbing the setup, and explicitly assign that file to its
   pattern ID. File order and filename alone are not evidence of correct
   assignment. Use the displayed thumbnails to check the assignment. Keep all
   six frames identically oriented and registered.
6. Save the experiment, run the reconstruction, and export the complete bundle.
   Confirm that the six original file hashes, ordered plan, reconstruction
   settings, evidence label and result are present after reopening/importing it.

Neither entering full screen nor preparing a plan should trigger an accidental
shutter. An optional setup dark/flat pair is additional acquisition effort and
must be counted separately from the six measurements used by the robust solver.

## 5. Read the result before trusting a surface

- Inspect the validity/status map first. Outside-region, clipped, inconsistent,
  nonphysical/ambiguous and unfinished samples have different meanings. A sample
  stopped by a time/work budget is **not** evidence of optical inconsistency.
- Inspect the ambient and diffuse-coefficient interval widths. These are
  coordinate-wise enclosures under the stated model, not statistical confidence
  intervals. A displayed interval midpoint is illustrative: the centre of a
  bounding box need not itself be a jointly feasible solution.
- Inspect the outlier map with its legend. A reading incompatible with every
  vector in the returned enclosure is stronger evidence than a large residual
  from an illustrative midpoint. An ambiguous culprit must not be reported as a
  uniquely identified bad exposure.
- Compare the normal map with the known plane orientation. Compare relative
  albedo only within fixed exposure, lighting and processing conditions.
- Inspect the actual source images for movement, changing shadows, clipping,
  bands and specular highlights. Correct image dimensions and a successful
  numerical result do not establish spatial correspondence of all six files.
- If two or more readings per pixel violate the model, the one-outlier guarantee
  no longer applies. Such data may be rejected or may mimic another valid
  surface. A validity bit is not a detector for every model violation.

## 6. Compare against the existing reconstruction fairly

For each fixed target orientation, acquire both methods in alternating order.
Repeat at least five complete runs per method without moving the target, then
repeat after remounting to measure setup sensitivity. Record actual settling,
exposure, transfer and reconstruction times separately.

| Method | Measurements used | What the comparison can establish |
|---|---:|---|
| Robust SDK method | 6 selected directional exposures | Ambient plus three diffuse coefficients and model-dependent enclosures. |
| Existing default photometry | 8 directional + dark + flat = 10 | Existing normal/albedo estimate, residual and heuristic confidence. |
| Existing four-light option | 4 directional + dark + flat = 6 | Equal total shot count, different redundancy and outlier handling. |
| Optional same-light numerical control | The same selected 6 + dark + flat = 8 | Isolates solver behaviour more closely; this is a benchmark/control dataset, not the default conventional capture sequence. |

The six-versus-ten comparison saves four measured exposures (40%) for that
default configuration. It does not imply 40% less total elapsed time, and it
does not imply an advantage over the existing four-light option's six shots.
Keep setup/calibration and repeat shots in a separate total-acquisition column.

Evaluate normals at the **same source coordinates and object region**, with the
same orientation convention. Compare measured computation only at equal sample
counts as well as at each method's supported production resolution. Report the
server JVM and browser runtime separately; they are different implementations
and execution environments.

For known reference unit normal n and estimated unit normal m, report angular
error in degrees as acos(clamp(n dot m, -1, 1)). Report median, 95th percentile,
worst error, valid fraction, interval widths, missed/ambiguous outlier fraction
and run-to-run variation. For ambient or coefficient tests, compare in the same
normalized luminance units. Use independent reference measurements for absolute
photometric accuracy. The angle between the two methods measures disagreement,
not either method's error.

Choose acceptance thresholds before the physical run. Example project targets
for a first matte-plane pilot are median angular error at most 5 degrees,
95th-percentile error at most 10 degrees and at least 95% usable samples in an
unoccluded central region. These are proposed engineering criteria, not measured
performance or manufacturer specifications. Include the reference fixture's
uncertainty when deciding whether a difference is meaningful.

## 7. Repeatable stress and recovery checks

| Check | Procedure | Required observation |
|---|---|---|
| Clean synthetic data | Run the Maven and browser regression commands from the qualification guide. | Known coefficients lie inside returned bounds; the synthetic label remains explicit. |
| One synthetic outlier | Add +0.27 to one generated intensity, retaining unmodified originals. | The model encloses the truth when its other assumptions hold. Label the modified dataset synthetic, even if derived from a photograph. |
| One physical disturbance | During one selected exposure only, introduce a documented local reflection/occluder; retain a clean reference run. | Record actual error and culprit ambiguity. Do not assume the disturbance is spatially isolated or that five readings still satisfy the bound. |
| Two disturbances | Repeat with two affected exposures. | Document loss of the guarantee; rejection is not universally guaranteed. |
| Saturation | Deliberately clip a test region in a separate run. | The clipping/invalid display must identify excluded samples; no zero-valued valid normal is substituted. |
| Wrong mapping | Swap two input IDs in a separate copy. | Numerical compatibility may be lost, but no universal automatic detection is promised. Correct manually and retain the evidence. |
| Wrong raster | Supply one differently sized image. | Reconstruction is rejected with a usable explanation. |
| Camera interruption | Leave full screen after a trigger and before acceptance. | No exposure is silently accepted as a different pattern; resume/cancel obeys the existing session protocol. |
| Reconstruction cancellation | Cancel a running analysis. | The attempt closes without publishing unfinished samples as a complete result; another analysis can be started. |
| Budget limit | Request more work than a short budget permits. | Processed count, termination and uncomputed mask agree; there is no claimed full-image result. |
| Persistence | Save, export, delete the local browser state, then import the bundle. | Pattern IDs, source hashes, settings, result and evidence label are restored consistently. |

## Run record template

```text
Run ID / date / operator:
Fresnel base + patch / Regelsuche SDK:
Evidence kind: OPTICAL_UNVALIDATED
Camera model / firmware / Photographer version / adapter:
Display model / native raster / physical dimensions:
Distance / camera offsets / measurement uncertainties:
ISO / shutter / aperture / focus / zoom / WB / ND / processing:
Reference target / reference normal / reference uncertainty:
Sequence ID / selected IDs / six source SHA-256 values:
Gamma / absolute error tolerance / justification / validation data:
Object region / original dimensions / sample spacing / requested samples:
Processed / valid / invalid-by-reason / termination:
Ambient and coefficient errors / interval widths / known-truth inclusion:
Normal median / p95 / max error / repeatability:
Outliers: introduced / certain / ambiguous / missed:
Acquisition / transfer / processing elapsed times:
Comparison experiment IDs / source alignment:
Bundle filename / independent reference evidence:
Acceptance criteria / pass-fail / unresolved limitations:
```

## Primary references

- [Canon G5 X Mark II official support and specifications](https://www.usa.canon.com/support/p/powershot-g5-x-mark-ii).
- [Canon Advanced User Guide, English](https://gdlp01.c-wss.com/gds/4/0300036174/03/PowerShot_G5_X_Mark_II_Advanced_User_Guide_EN.pdf), especially manual exposure, focus, white balance and ND-filter sections.
- [Canon Erweitertes Benutzerhandbuch, Deutsch](https://gdlp01.c-wss.com/gds/7/0300036177/01/PowerShot_G5_X_Mark_II_Advanced_User_Guide_DE.pdf).
- [Released Regelsuche 0.5.5 SDK source](https://github.com/carstenartur/Regelsuche/blob/817dbfd6dac52b7efb2db48ab205a69b4472de54/regelsuche-optimization-sdk/src/main/java/de/regelsuche/sdk/optimization/MeasurementPlanning.java).
- [SDK migration and artifact provenance](regelsuche-0.5.5-migration.md); the earlier numerical qualification retains its original Preview.2 provenance.
- [Photographer integration contract](../integrations/photographer-provider.md).
- [Scanner method and workflow](../plugins/display-photometric-stereo.md).
