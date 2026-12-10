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

## On-device validation checklist (Phase 3)
1. Settings → Camera capability report → Share. Keep the JSON with the bug report.
2. Each lens button: confirm the label matches the sensor (capability notes list the mapping).
3. Rotate the phone, shoot, and check orientation of saved photos (rear and front).
4. Enable *Also keep an unprocessed JPEG*; compare `FC_*_original.jpg` and `FC_*.jpg` of the same
   frame, and compare the processed photo against a screenshot of the preview (same recipe).
5. Enable RAW; open the DNG in a raw converter; check orientation, colour matrix, black/white level.
6. Enable the performance overlay; record camera fps, preview fps, render CPU/GPU ms, LUT bake
   ms, and capture timings at 30 and (if offered) 60 fps, before and after 10 minutes of use.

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
