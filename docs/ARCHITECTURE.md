# FilmCraft — Architecture

FilmCraft is a native Android stills camera for the Samsung Galaxy S25 Ultra (and other Camera2
devices) with an original, parametric colour engine. Its film looks are *inspired* approximations
built from first principles; nothing here is derived from, or claims to reproduce, any
manufacturer's proprietary processing.

## 1. Repository audit (start of work)

The repository was empty (no commits, no files). Everything here is new. No existing code
constrained the design; the toolchain is AGP 8.13 / Kotlin 2.2 / compileSdk 36 / minSdk 33.

## 2. Target hardware and what the platform actually lets an app do

S25 Ultra camera hardware (public specifications):

| Module | Sensor | Approx. 35 mm eq. | Aperture |
|---|---|---|---|
| Ultra-wide | 50 MP | 13 mm (0.6x) | f/1.9 |
| Main | 200 MP, 1/1.3" | 24 mm (1x) | f/1.7 |
| Tele 3x | 10 MP | 67 mm | f/2.4 |
| Tele 5x (periscope) | 50 MP | 111 mm | f/3.4 |
| Front | 12 MP | ~26 mm | f/2.2 |

SoC: Snapdragon 8 Elite (Adreno GPU, OpenGL ES 3.2, Vulkan 1.3).

### Measured on a Galaxy S25 Ultra (SM-S938B, Android 17, capability report of 2026-12-11)

* Camera ids: `0` back **logical** (physical `2`, `5`, `6`, `7`; zoom ratio 0.6–10), `1` front
  (12 MP), `2` back ultra-wide (also openable directly), `3` second front mode.
* Physical sensors: `5` main 6.3 mm f/1.7, `6` 3x tele 7.9 mm f/2.4 (4000×3000), `7` 5x tele
  18.6 mm f/3.4, `2` ultra-wide 2.2 mm f/1.9. Only `2` is openable on its own.
* Max output 4080×3060 (12 MP) YUV/JPEG/RAW; **no 200 MP mode for third-party apps**
  (`ULTRA_HIGH_RESOLUTION_SENSOR` absent).
* RAW_SENSOR, MANUAL_SENSOR, MANUAL_POST_PROCESSING on every back sensor; ISO 12–3200, shutter
  1/12000–0.18 s (logical camera), AE/AWB lock, 60 fps AE range, EV ±2 in 0.1 steps.
* No `COLOR_CORRECTION_MODE_CCT`: Kelvin WB is engine-side (approximate, flagged).
* OIS is listed as OFF-only on the logical camera (ON on physical ones): the app leaves the key
  unset there so the HAL default applies.
* Extensions: NIGHT, BOKEH, FACE_RETOUCH. Colour spaces: sRGB, Display P3, BT.2020 HLG.
* Optical zoom ratios from focal lengths are 2.74 (3x) and 5.06 (5x). Samsung may switch
  sensors only at the nominal 3.0/5.0; `LensVerifier` checks the active physical id and moves
  to the nominal ratio if needed, else shows a "crop" badge.
* Device validation (self-test, same date): GPU colour parity PASS for 5 looks (worst max error
  2.3 levels, limit 6), rotation/mirroring PASS, Adreno 830 with half-float targets, LUT bake
  241–271 ms warm (≈2 s on a cold start).

What matters is not the hardware but what Samsung exposes through Camera2 to third-party apps,
which differs from the stock camera and changes between firmware versions. The app therefore
**never hardcodes capabilities**. `camera/capabilities` reads every relevant
`CameraCharacteristics` key at runtime, and the in-app *Capability report* (Settings →
Diagnostics) renders and shares it as JSON. Expected but unverified behaviour on S25U:

* A logical back camera (id `0`) with `LOGICAL_MULTI_CAMERA` and a `CONTROL_ZOOM_RATIO` range
  covering ultra-wide to tele; physical sub-cameras may or may not be openable directly.
* RAW_SENSOR and MANUAL_SENSOR on the main sensor; on other sensors this varies.
* The 200 MP mode, if exposed, appears only via `ULTRA_HIGH_RESOLUTION_SENSOR` and
  `SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION` stream configurations.
* Samsung's multi-frame processing (the stock camera's night/HDR stack) is **not** available to
  Camera2 apps except, possibly, via CameraX/Camera2 *extensions* (`extensions` field of the report).

### Lens strategy
`LensClassifier` groups modules by physical sensor, computes 35 mm equivalents from the *active*
sensor area, and for each sensor chooses:

1. **DIRECT** — the physical id is openable on its own (exact sensor, full manual control);
2. **LOGICAL_ZOOM** — reach it through the logical camera with the zoom ratio at which the HAL
   switches to it. The active physical id is read back from every capture result
   (`LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID`) so the UI never claims a lens that is not in use;
3. sensors reachable neither way are omitted rather than faked by digital crop.

**Forced lenses (0.8.1).** Zoom-ratio switching lets the HAL pick the sensor, and with a RAW
stream configured Samsung keeps the main sensor (3x/5x became crops). For LOGICAL_ZOOM lenses
other than the default sensor, every stream is now bound to the lens's physical sensor with
`OutputConfiguration.setPhysicalCameraId`, requests use zoom ratio 1.0, taps are mapped into the
lens's field of view, and RAW/DNG metadata come from that sensor's own result and
characteristics (Settings → Capture → "Force tele lenses", on by default; off restores HAL-chosen
sensors and faster 1x/3x/5x switching). If the HAL rejects the combination the session falls back, in order: forced lens
without RAW, then zoom-ratio switching (verified per frame, CROP badge) — and the app says which.

## 3. Module structure

```
app                    Compose UI, ViewModels, DI wiring, navigation
core/design            Theme, typography, shutter, ruler dials, chips (no logic)
camera/capabilities    CameraCharacteristics -> immutable CameraModule model, lens classification, report
camera/core            Controls model, RequestPlanner (pure), Camera2Session, PerformanceMonitor
image-engine/core      Pure-Kotlin colour engine (JVM, no Android) + LUT baking + grain model
image-engine/gpu       EGL/GLES 3.x preview renderer and full-resolution still renderer
recipe/engine          Recipe schema, JSON codec + migrations, validation, compiler, built-ins (JVM)
storage                MediaStore/EXIF export, DNG, DataStore settings, storage estimate
```

The two JVM modules (`image-engine:core`, `recipe:engine`) contain all the colour science and are
tested on the host in double precision. Everything that touches hardware is behind small,
data-in/data-out seams (`RequestPlanner.plan`, `RecipeCompiler.compile`, `LutBaker.bake`) so
behaviour can be tested without a device.

## 4. The colour engine

### Pipeline order (per pixel, `image-engine/core/pipeline`)

1. **Input decode** — inverse sRGB transfer (ISP output is display-referred sRGB).
2. **Working space** — linear Rec.2020 (wide enough that saturated input never clips during
   grading; hue/chroma work is done in OkLab/OkLCh derived from it).
3. **White balance** — Bradford chromatic adaptation for engine-side Kelvin/tint, then
   luminance-normalised R/B shift. Done first, in linear light, because WB is a property of the
   scene illuminant and all later stages assume neutral greys are neutral.
4. **Exposure / DR gain** — linear gain, including the +N stops that undo the DR exposure
   reduction (see §5). Linear because exposure is linear in photons.
5. **Film crosstalk matrix** — white-preserving 3×3 mixing that models dye-layer interaction,
   the main source of each profile's overall colour character.
6. **Monochrome** (mono profiles) — spectral-weight mix with optional coloured filter, before
   tone so the curve shapes the grey scale exactly like it would a colour image.
7. **Hue stage** (OkLCh) — eight hue anchors with Gaussian (σ = 24°) interpolation for hue shift,
   chroma and lightness; a skin mask around hue 55° protects skin from large shifts.
8. **Tone** — monotone Steffen spline in log-stops (shadows/highlights/contrast/black point/toe,
   highlight roll-off sized by DR headroom). Applied as a blend of per-channel and max-RGB ratio
   preserving, by `hueFidelity`, so saturated highlights don't skew hue.
9. **Finishing** — split toning, *colour chrome* (darkens deep saturated colours to restore
   tonal separation), *blue chrome* (the same for blues), saturation with a tanh chroma limit,
   skin attenuation.
10. **Soft gamut mapping** — OkLCh chroma compression against a precomputed, smoothed sRGB
    boundary (200 L × 720 h) with a knee at 82%; never hard clips, so gradients stay smooth.
11. **Output encode** — sRGB OETF.

### LUT = cache, not the engine
The parametric engine is evaluated into a 65³ RGBA16F 3D LUT (`LutBaker`, ~110–190 ms on 4
desktop threads; measured on device in the perf overlay). Both preview and final photos read
**the same LUT**: preview with hardware trilinear filtering, stills with tetrahedral
interpolation in the shader. Tests bound the LUT approximation error against the direct engine
(mean < 0.0015, p99.9 < 0.012, max < 0.02 in sRGB code values, tetrahedral).
The LUT cannot represent spatial operations, so those run as shader passes:

* **Sharpening** — unsharp mask on a 5-tap blur, in input space, *before* the LUT.
* **Grain** — procedural: PCG-hashed lattice value noise, two octaves, size relative to the
  image's short side (so preview and 50 MP output look the same at the same viewing size),
  luminance-dependent amplitude (strongest in mid-tones, as with silver), optional chroma grain,
  attenuation when the grain cell is smaller than a pixel (downsampled preview).
* **Dither** — sub-LSB triangular noise before 8-bit quantisation (no banding in skies).

### Preview vs final
Same LUT, same grain/sharpen GLSL (`ShaderLibrary.COMMON`), parameters from the same
`CompiledRecipe`. Differences are only those forced by resolution (interpolation kernel,
grain/downsample attenuation). The camera never waits for the preview: the GL thread latches the
newest frame and drops older ones; captures run on their own EGL context.

### Final still path
YUV_420_888 at the largest 4:3 size → plane copy honouring row/pixel strides → GPU pass 1
YUV→RGB (full-range BT.601, the JFIF convention Camera2 YUV follows) into RGBA16F → pass 2
rotation/mirror + `finish()` (LUT tetrahedral + sharpen + grain + dither) → readback → JPEG with
EXIF (exposure, lens, recipe in UserComment) → MediaStore `Pictures/FilmCraft`. Optional:
unprocessed copy of the *same frame* (`_original`), and DNG from the RAW stream via `DngCreator`.

## 5. Capture parameter planning

`RequestPlanner` is a pure function `(CameraModule, CaptureControls, RecipeCaptureInputs) →
RequestPlan` with warnings for anything it had to change. Notable rules:

* **Dynamic range (DR200/DR400)** — real highlight headroom, not a tone curve trick. Auto mode:
  AE compensation −1/−2 EV (limited by the advertised EV range; the plan reports how many stops
  were actually applied). Manual: sensor ISO = chosen ISO / 2^stops. The engine then applies
  +stops of gain with a highlight roll-off that uses the preserved headroom. Plan and LUT are
  swapped together so the preview never shows the underexposed frame uncompensated.
* **White balance** — HAL presets when the recipe's mode maps to one; Kelvin via
  `COLOR_CORRECTION_MODE_CCT` (Android 16) when supported; otherwise HAL daylight plus an
  engine-side Bradford correction from an assumed 5500 K (flagged in the UI as `WB≈`).
* **Manual exposure** — 1/3-stop shutter and ISO scales filtered to the sensor's real ranges;
  manual controls are disabled when `MANUAL_SENSOR` is absent.
* **Focus** — tap AF uses a single trigger then holds; manual focus only when the module reports
  a minimum focus distance and manual sensor support.
* **Frame rate** — 60 fps is requested only if an AE target range reaches 60; the overlay shows
  what is delivered.

### Recipe library storage
User recipes live in one versioned `.fcrecipe` document in app storage (`RecipeStore`), written
atomically. A database was considered (Room) and rejected: recipes are small documents that
already have a versioned, migrating, validating codec; a table schema would duplicate it and
add a dependency. The import/export format and the on-disk format are the same.

### Look preparation
The colour LUT is a pure function of the compiled `ColorParams`; baked LUTs are cached on disk
(`LutCache`) keyed by a hash of those parameters, the grid size and `EngineVersion`, so a recipe
used before loads in milliseconds and a changed engine never serves stale looks. While a slider
moves, a 33³ LUT is shown (≈8x cheaper) and the 65³ follows 300 ms after the last change; a
photo taken meanwhile is always rendered with the 65³ LUT.

### RAW development (phase 4, beta)
When enabled, each shot captures the RAW_SENSOR frame alongside the YUV frame. The RAW frame is
developed on the GPU (`StillRenderer.renderRaw`, mirrored step by step by the double-precision
reference `RawDevelop`):

1. normalise with the frame's dynamic black/white levels, lens-shading map
   (`STATISTICS_LENS_SHADING_CORRECTION_MAP`, requested for RAW captures) and white-balance gains
   (`COLOR_CORRECTION_GAINS`);
2. Malvar-He-Cutler demosaic (5x5 gradient-corrected; exact for linear fields, tested);
3. highlight clamp at the weakest-gain channel's clip level (neutral, never magenta, highlights);
4. the frame's own `COLOR_CORRECTION_TRANSFORM` (camera RGB -> linear sRGB);
5. joint-bilateral noise reduction (luma 5x5, chroma 7x7 taps at stride 2) with range limits from
   the frame's `SENSOR_NOISE_PROFILE`; strength follows the recipe's noise-reduction setting;
6. exposure gain + filmic base curve (rational ACES-fit approximation, mostly hue-preserving) +
   sRGB encoding, giving a display-referred image that enters the colour engine exactly where the
   camera's YUV would — so every recipe and LUT is shared by both paths.

Exposure is matched per shot: the gain makes the developed image's median brightness equal to the
camera-processed frame's (what the viewfinder showed), bounded to +-3 EV. Nothing essential is
guessed: if a frame lacks black/white levels, gains or a colour matrix, the photo falls back to the
camera-processed path and the app says why. The viewfinder remains ISP-based, which is why the
feature is labelled beta.

### Multi-frame HDR (phase 6, beta) — zero shutter lag
Follows the published HDR+ design (Hasinoff et al., SIGGRAPH Asia 2016, and Google's descriptions
of zero-shutter-lag HDR+); no Google code or binaries are used. While HDR is on:

* The stream is darkened by `HdrPlanner.extraStops` (AUTO 1 EV, ON 2 EV; recipe DR counts, total
  max 2 EV) through the same path as DR200/DR400, and the viewfinder's look lifts it back — so
  highlights are protected in every frame and the preview still looks normal.
* `Camera2Session` streams full-resolution YUV frames into a ring (`ZslRing`, newest 6) via a
  repeating burst (every other frame), with the HAL's ZERO_SHUTTER_LAG noise/edge modes.
* The shutter takes the newest mergeable frames already in the ring (same exposure compensation
  and zoom, sensor exposure within 20%), copies them out of the camera buffers (~100 ms) and
  returns — no burst after the press, nothing to hold still for. If the ring cannot supply two
  frames (just switched on), a normal single shot is taken.
* In the background, `FrameSelector` makes the sharpest of the three newest frames the reference
  (as HDR+ does) and leaves out frames below half its sharpness (mean squared Laplacian of luma);
  `TileAligner` aligns the rest to it, the GPU merges them with ghost rejection, and `LocalTone`
  compresses large-scale brightness. The photo gets exactly the viewfinder's look (same LUT and
  DR lift).
* **The recipe stays in charge of the mood:** local tone mapping always holds highlights (that is
  what the burst's headroom is for) but lifts shadows only at 60% of that strength, scaled by the
  recipe's own shadow intent (`tone.shadows`, `tone.blackPoint`) — a dark, crushed recipe gets no
  shadow lift, an open-shadow recipe a little more (`HdrPlanner.toneStrengths`).

Image buffers: the YUV reader holds ring frames plus 4 buffers for the camera; it is drained on
every callback and after every release, so a full reader never loses a frame (this was the cause
of the "Timed out waiting for 5000 ms" captures in 0.7.0's post-press burst).

### RAW-domain HDR (0.9.0, beta) — merge before development
With HDR on **and** "Develop photos from RAW" on, the zero-lag ring holds RAW_SENSOR frames (each
with its own capture result; lens-shading maps requested) instead of camera-processed YUV. On
the shutter:

1. Each frame becomes a half-resolution grey image of its 2x2 CFA tiles (`RawQuad.grayFromMosaic`);
   `FrameSelector` picks the sharpest recent one as reference; `TileAligner` aligns the others.
2. The GPU packs every frame into **quads** — one RGBA16F texel per 2x2 CFA tile, levels applied —
   and merges them with the same robust weights as the YUV merge (luma = mean of the 4 CFA
   samples). Each colour plane is merged separately; nothing is demosaiced before the merge.
3. The merged mosaic is developed **once** (shading, white balance, demosaic, the reference frame's
   colour matrix, noise reduction with the noise model divided by the effective frame count,
   exposure + base curve), local tone mapping holds highlights / lifts shadows per the recipe, and
   the recipe LUT finishes it.
4. Exposure: the developed median is matched to the median of the viewfinder's camera image
   (measured before the look), the same brightness reference the single-shot RAW path uses.

The reference chain (`RawQuad`, `BurstMerge.mergeChannels`, `RawDevelop.developMerged`,
`LocalTone`) is checked against the GPU in the self-test ("RAW HDR merge").

### Phase 8: Night extension and wide colour
**Night.** Samsung exposes a NIGHT Camera2 extension. In Night mode the camera is opened as a
`CameraExtensionSession` (preview + YUV still sizes from `CameraExtensionCharacteristics`); only
the extension's available request keys are sent; the still is the vendor's multi-frame night
result as YUV, which FilmCraft finishes with the recipe LUT/grain exactly like any capture.
RAW, manual exposure, HDR/ZSL, DR underexposure and flash are off in Night (an extension session
does not offer them). Processing progress is shown when the camera reports it (Android 14+).

**Display P3.** With "Wide colour" on, the capture session requests `ColorSpace.Named.DISPLAY_P3`
(falls back to sRGB per stream layout if the HAL refuses). Frames are then P3-encoded: the
viewfinder look reads P3 and outputs sRGB for the display; the still look reads and writes P3 and
the JPEG carries a P3 ICC profile (bitmap colour space) with EXIF ColorSpace "uncalibrated". RAW
development multiplies the camera's colour matrix by sRGB→P3 so wide colours never pass through
an sRGB clamp. Kept sources remember their colour space for re-rendering.

**10-bit HLG — deferred.** HLG10 frames are scene-referred 10-bit; using them needs a third
development path (HLG decode + tone rendering) in front of the engine. The RAW paths already give
the highlight headroom HLG would add, are validated on the device, and cost less to maintain.

### Gallery and re-rendering (phase 7)
Every capture also keeps an app-private **source**: the same development (ISP or RAW) rendered
without the recipe, JPEG q95, with its capture facts (`SourceStore`, budget 0/1/3 GB, oldest
evicted first). Re-rendering applies a different recipe to the source on the GPU
(`StillRenderer.renderBitmap`, same finish/LUT/grain code as captures) with the capture's DR
compensation; white balance and exposure stay as shot because they were applied by the camera.
Results are saved as new files (`FC_…_rN.jpg`) with the original's capture EXIF; originals are
never modified, and deletion always goes through Android's own confirmation.

## 6. Standard Android vs custom

| Area | Standard (platform) | Custom (FilmCraft) |
|---|---|---|
| Sensor readout, demosaic, AE/AF/AWB, NR | Camera2 / Samsung ISP | — |
| Colour rendering, tone, film looks | — | parametric engine + LUT |
| RAW development (opt-in) | RAW_SENSOR + per-frame metadata | demosaic, shading, WB, CCM, NR, base curve (GPU) |
| Grain, sharpening, dither | — (ISP edge mode set to HIGH_QUALITY for stills) | GLSL |
| DR modes | AE comp / ISO | exposure plan + engine headroom |
| RAW | `DngCreator` | — |
| Storage | MediaStore, ExifInterface, DataStore | — |
| Multi-frame stacking | unavailable to third parties (see limitations) | planned (Phase 6) |

## 7. Risks

1. **ISP-rendered input.** The engine grades the ISP's display-referred output. Samsung's tone
   mapping and colour vary per scene; looks will be less consistent than from RAW. Mitigation:
   RAW-based pipeline (Phase 4); `TONEMAP_MODE` options from the report.
2. **Lens exposure.** Samsung may not expose all physical cameras; LOGICAL_ZOOM may switch sensors
   on its own in low light. Mitigation: per-frame active id verification shown in the UI.
3. **200 MP mode.** Max-resolution streams need separate sessions, are slow, and need tiled GPU
   processing (RGBA16F at 200 MP is 1.6 GB). Not attempted yet.
4. **Thermal.** Sustained 60 fps preview + grain may throttle. Mitigation: thermal listener drops
   to 30 fps and disables analysis; measured numbers are on-screen.
5. **Profile tuning.** Built-in looks were designed numerically (patch analysis), not tuned on
   real S25U photographs.

## 8. Phased plan

| Phase | Scope | Status |
|---|---|---|
| 1 | Engine, recipe system, capability discovery, request planning | done, host-tested |
| 2 | Camera2 session, GPU preview/still, export, UI, perf monitor | done, compiles; not device-validated |
| 3 | On-device validation: self-test (GPU colour parity, rotation, DNG structure, measured fps benchmark, capture timing), instrumented GPU tests | done on S25U: colour + geometry PASS; DNG check and fps benchmark still to run |
| 4 | RAW development (beta, opt-in): own demosaic, shading, WB, colour matrix, noise reduction, filmic base curve, exposure matched to the ISP frame; feeds the same engine/LUT | done (host-tested; device check pending). Display P3 output moved to phase 8 |
| 5 | Recipe editor with live preview (fast 33³ LUT while dragging, 65³ when idle and for every photo), hold-to-compare, user library (favourites, duplicate, rename, delete), `.fcrecipe` import/export, disk LUT cache, recipe noise-reduction mapped to HAL modes | done (host-tested; device check pending) |
| 6 | Multi-frame HDR/noise merge (beta): zero-shutter-lag ring, sharpest reference, tile alignment, robust GPU merge, recipe-aware local tone mapping; RAW-domain merge when RAW development is on | done (host-tested; device check pending) |
| 7 | In-app gallery: grid, photo view with before/after wipe, re-render with another recipe (live preview, saved as a new `_rN` file with the original's EXIF), share/open/delete (system-confirmed); app-private sources with a size budget | done (host-tested; device check pending) |
| 8 | Night extension (vendor multi-frame result + FilmCraft look), Display P3 wide colour (capture, engine, RAW matrix, JPEG ICC, gallery). 10-bit HLG deferred (see below). 200 MP not exposed on S25U — dropped | done (host-tested; device check pending) |
