# Building, installing and testing

## Requirements
* JDK 17+ (built with 21; bytecode targets 17)
* Android SDK with platform 36 and build-tools 36 (`local.properties`: `sdk.dir=...`)

## Build
```bash
./gradlew assembleDebug
```
APK: `app/build/outputs/apk/debug/app-debug.apk`.

A minified build (signed with the debug key, for local profiling only):
```bash
./gradlew assembleRelease
```

## Install on the phone
Enable developer options and USB debugging, then:
```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Host unit tests
```bash
./gradlew test
```
Covers: colour maths (transfer functions, matrices, OkLab, Bradford/Kelvin, tint sign), tone
curve monotonicity and neutrality, every film profile (neutral preservation, gamut, mono
neutrality, skin protection), LUT vs. engine error bounds (trilinear and tetrahedral), grain
statistics, recipe JSON round-trip / forward compatibility / validation, white-balance planning,
lens classification, request planning (DR, manual exposure clamping, fps, focus), still
geometry/rotation.

## On-device self-test (Phase 3)
Settings → Diagnostics → **Validation self-test** → RUN SELF-TEST, then SHARE for a JSON report.
For a complete report, first (a) enable RAW and take one photo, and (b) enable the performance
overlay and tap **MEASURE 10 s** in the viewfinder, once at 30 fps and once at 60 fps (if offered).

| Check | What it measures | Pass condition |
|---|---|---|
| GPU | GL renderer/version, half-float render target, max texture size | half-float available (else WARN) |
| Colour parity ×5 looks | The still shader vs. the double-precision engine on a 217-patch synthetic YUV chart (checker, RGB lattice over the whole LUT cube, grey ramp, hue sweep), patch interiors only | mean ≤ 1.0, p99 ≤ 3, max ≤ 6 (8-bit levels). A host-side model of an ideal GPU (half-float, tetrahedral, dither, rounding) reaches mean ≈ 0.55, max ≈ 3.2 for every profile |
| Rotation & mirroring | Still output for 90/180/270 and mirrored vs. an independent CPU definition of clockwise rotation | ≤ 1% of sampled pixels differ by > 3 levels |
| LUT bake | 65³ bake time on the phone's CPU | INFO only |
| DNG | Re-reads the last DNG with an independent TIFF parser: DNGVersion, model, CFA IFD, size vs. RAW stream, CFA pattern, black/white levels, ColorMatrix1 (non-singular), illuminant, AsShotNeutral, strip bounds, raw pixel statistics | every structural check PASS |
| Preview frame rate | Benchmarks recorded with MEASURE: camera and preview fps (avg/p5/min), render CPU and GPU ms, thermal status | "sustained" only if the slowest 5% of seconds reach 95% of the requested rate |
| Capture timing | Acquisition, GPU+readback, encode+save per shot | INFO only |

The GPU checks also run as instrumented tests (no camera needed):
```bash
./gradlew connectedDebugAndroidTest
```

## On-device validation checklist (Phase 3)
1. Settings → Camera capability report → Share. Keep the JSON with the bug report.
2. Each lens button: confirm the label matches the sensor (capability notes list the mapping).
3. Rotate the phone, shoot, and check orientation of saved photos (rear and front).
4. Enable *Also keep an unprocessed JPEG*; compare `FC_*_original.jpg` and `FC_*.jpg` of the same
   frame, and compare the processed photo against a screenshot of the preview (same recipe).
5. Enable RAW; open the DNG in a raw converter; check orientation, colour matrix, black/white level.
6. Enable the performance overlay; record camera fps, preview fps, render CPU/GPU ms, LUT bake
   ms, and capture timings at 30 and (if offered) 60 fps, before and after 10 minutes of use.

## Recipe creator checks (0.4.0)
1. Tap the recipe name (top left) → **EDIT CURRENT**. A built-in opens as an editable copy ("My …").
2. Drag sliders in each tab (FILM, TONE, COLOUR, HUES, GRAIN, WB, MONO for B&W films): the viewfinder
   follows within a frame or two; it sharpens to full quality ~0.3 s after you stop.
3. Hold **HOLD: BEFORE**: the viewfinder shows the camera image without the recipe while held.
4. **SAVE**, then take a photo: the saved image matches the viewfinder.
5. Recipe sheet → **LIBRARY ›**: favourite (☆), rename, duplicate, share/export, delete (⋮ menu);
   **IMPORT** an exported `.fcrecipe` file; it appears under "My recipes" as imported.
6. Close and reopen the app: the active look should appear almost immediately (LUT cache).

## RAW development checks (0.5.0, beta)
1. Settings → enable **Develop photos from RAW (beta)** and **Also keep an unprocessed JPEG**.
   The top bar shows **RAW DEV β**.
2. Take photos in good light, indoors, and in low light. Each shot saves `FC_…jpg` (RAW-developed),
   `FC_…_isp.jpg` (camera-processed, same recipe) and `FC_…_original.jpg` (camera, no recipe).
   Compare the first two: brightness should match; look at noise, detail, colour and highlights.
3. Run the self-test: **RAW development (GPU vs reference)** must PASS; **RAW development (last
   photo)** shows the exposure correction used.

## HDR checks (0.8.0, beta, zero shutter lag)
1. Tap the **HDR** chip to **AUTO** or **ON**. The viewfinder should look about the same (the
   stream is darker but lifted back). Shoot a high-contrast scene: the shutter is instant.
2. Take several shots quickly in a row; none should fail ("Timed out" was fixed).
3. Compare with HDR OFF: highlights keep detail, shadows lighter and cleaner, no ghosts on moving
   people.
4. Self-test: **HDR merge (GPU vs reference)** must PASS; **HDR (last photo)** lists what was
   merged (diagnostics only — the camera itself does not show frame counts).

## Phase 8 checks (0.10.0)
1. **Night:** in a dark room tap **NIGHT** (shown only if the camera offers it). The viewfinder
   restarts; take a photo holding still — "NIGHT · HOLD STILL n%" shows progress, then "Saved".
   Compare with the same scene with Night off (and with HDR ON). Try 3×/5×: if Night cannot zoom,
   the app says so.
2. **Wide colour:** Settings → Capture → **Wide colour (Display P3)**. Shoot saturated flowers,
   neon or a red/green object; view the JPEG in Samsung Gallery (colour-managed): colours beyond
   sRGB should look richer than the same shot with the option off.

## RAW HDR checks (0.9.0, beta)
1. Turn on **Develop photos from RAW (beta)** and set **HDR ON**. Shoot a high-contrast and a dim
   scene; the shutter stays instant.
2. Self-test: **RAW HDR merge (GPU vs reference)** must PASS; **HDR (last photo)** says "(RAW)",
   how many RAW frames were merged and the exposure match.
3. Compare against the same scene with HDR on but RAW development off (camera-frame HDR):
   shadow noise, fine detail and highlight colour.

## Shutter feedback checks (0.8.4)
1. Touch the shutter and hold: a light tick. Release: a crisp double tap in step with the sound,
   and the viewfinder blinks black.
2. Settings → Shutter: CLASSIC (FilmCraft's synthesised leaf shutter), SYSTEM, OFF; haptics and
   animation toggles.
3. Silent or vibrate mode: no sound (unless the region requires one — then the system sound).

## Gallery checks (0.6.0)
1. Take a few photos, then tap **VIEW** (bottom left): the photo opens in FilmCraft.
2. Drag across the photo: left of the line is the image before the recipe, right is the photo.
3. **RE-RENDER** → tap different recipes: a preview appears within ~1 s; **SAVE AS NEW PHOTO**
   creates `FC_…_r1.jpg` next to the original (the original is unchanged).
4. **ALL** shows the grid; **SHARE**, **OPEN** and **DELETE** (Android asks to confirm) work.
5. Settings → Gallery shows the space used by sources; **CLEAR SOURCES** frees it.

## Recipe files
Recipes are JSON with extension `.fcrecipe`:
```json
{
  "format": "filmcraft.recipe",
  "schemaVersion": 1,
  "recipes": [ { "id": "user.my_look", "name": "My look", "film": { "profileId": "negative" },
                 "dynamicRange": "dr200", "tone": { "highlights": -1.0, "shadows": 1.0 } } ]
}
```
Unknown fields are ignored, missing fields take defaults, out-of-range values are clamped with a
warning, unknown profiles fall back to `standard`. Newer schema versions are migrated forward via
`RecipeCodec.migrations`.
