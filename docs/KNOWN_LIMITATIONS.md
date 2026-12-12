# Known limitations

Stated plainly so nobody mistakes intent for verified behaviour.

## Validation status on the Galaxy S25 Ultra
Verified on the device (self-tests, 2026-12-11):
* GPU colour matches the reference engine for 5 looks (worst 2.3 of 255 levels; limit 6);
  rotation/mirroring for all orientations.
* RAW development, camera-frame HDR merge and RAW HDR merge each match their double-precision
  references on the GPU (worst 1.25 / 1.85 / 1.47 levels; limit 8; 22–40 ms on test frames).
* DNG files: structure, size (4080x3060), CFA, black/white levels (64/1023), ColorMatrix1,
  AsShotNeutral and pixel data all valid.
* Capture works with JPEG + DNG; preview and camera run at 30 fps with ~1.3–2.8 ms GPU per frame;
  a single shot takes ~1.0 s from shutter to saved file (in the background).

Still unverified:

* Which camera ids / physical cameras Samsung exposes to third-party apps, and whether each lens
  works DIRECT or only via logical zoom. Run Settings → *Camera capability report* and share it.
* Forcing the 3x/5x sensors with physical streams (with and without RAW) depends on Samsung
  accepting those stream combinations; the app falls back and reports it when not.
* With a forced lens, manual ISO/shutter limits shown are the logical camera's; the camera clamps
  requests to the tele sensor's own range (e.g. ISO 50 minimum on the 3x).
* Preview orientation and front-camera mirroring. The preview uses the SurfaceTexture transform
  matrix supplied by the camera service; stills apply `SENSOR_ORIENTATION` + device orientation
  (unit-tested arithmetic). Front stills are saved un-mirrored unless Settings → Capture → Mirror selfies is on (JPEG and kept source; DNG never).
* Tap-to-focus/metering coordinate mapping on rotated sensors and at zoom ratios ≠ 1.
* DNG files pass the on-device structural checks; opening them in a raw converter (Lightroom etc.)
  has not been reported yet.
* Image quality of RAW development and HDR against Samsung's processing (needs photo comparisons).
* Preview frame rate, GPU time, LUT bake time and capture latency. The performance overlay
  (Settings → Diagnostics) reports measured values; no performance figure is claimed here.
* `EXT_disjoint_timer_query` availability (GPU ms shows "n/a" without it).

## Image pipeline
* **By default the input is the ISP's processed YUV**, already tone-mapped and colour-rendered by
  Samsung; looks vary with Samsung's scene-dependent processing.
* **RAW development (beta)** is single-frame: no multi-frame noise reduction or HDR merge, so at
  high ISO it is noisier than Samsung's processing; no local tone mapping (shadows are not lifted
  the way the ISP lifts them); highlights are clamped at the weakest-gain channel (no highlight
  reconstruction); the viewfinder shows the ISP rendering, so detail and noise differ from the
  preview. Brightness is matched to the ISP frame by median only. GPU-vs-reference agreement is
  checked by the self-test; image quality against Samsung's processing has not been evaluated yet.
* Film profiles were designed numerically against reference patches; they have **not** been tuned
  against real S25U photographs. Expect revisions.
* Kelvin white balance without HAL CCT support (pre-Android 16 or unsupported HAL) uses HAL
  daylight and assumes it is 5500 K; the result is approximate and flagged `WB≈` in the viewfinder.
* Display P3 (optional): the viewfinder shows sRGB, so colours beyond sRGB are clipped there but not
  in the photo. Apps and screens without colour management show P3 JPEGs slightly desaturated.
* Night mode is the vendor's extension: its exposure, noise reduction and tone are Samsung's
  (Noira applies the look on top); no RAW, manual exposure, HDR or flash; zoom only if the
  extension accepts it; processing may take several seconds.
* 10-bit HLG capture is not used (deferred; the RAW paths provide the highlight headroom).
* No clarity/local contrast stage yet (the recipe schema reserves it; it has no effect and is
  not shown in the UI).
* **Multi-frame HDR (beta, off by default)** merges the camera's processed YUV frames (not RAW),
  so it cannot undo the ISP's own tone mapping, and 8-bit frames limit how far shadows can be
  lifted. While HDR is on, full-resolution frames stream continuously (zero shutter lag), which
  uses more power and heat than normal preview. The darkening is fixed per mode (AUTO 1 EV,
  ON 2 EV), not adapted per scene. The viewfinder shows the look but not the local tone mapping.
  It is skipped with flash. Fast motion keeps the newest frame's content there (sharp but noisier).
* Still processing holds the full frame in RGBA16F on the GPU (≈ 8 bytes/pixel; ~100 MB at
  12 MP). The S25 Ultra does not expose its 200 MP mode to third-party apps; 12 MP is the max.
* LUT interpolation error vs. the direct engine is bounded by tests (max < 0.02 of full scale
  at extreme saturated blues; mean ≈ 0.0002).

## Camera control
* Manual controls appear only when the module reports MANUAL_SENSOR; otherwise disabled.
* With LOGICAL_ZOOM lenses the HAL may switch sensors itself (e.g. to the main sensor in low
  light for the 3x position). The active physical id is read per frame; the UI does not yet
  surface a mismatch prominently.
* DR400 needs −2 EV of AE compensation; if the camera's EV range is narrower, the applied DR is
  reduced and the top bar shows "(limited)".
* Flash uses the standard AE precapture sequence; red-eye handling is the HAL's.

## App features not yet built
* The shutter is hidden while the recipe editor is open (save or cancel to shoot).
* Recipe "noise reduction" can only choose between the camera's modes (standard = HIGH_QUALITY,
  low = MINIMAL, off = OFF); there is no stronger-than-standard setting.
* Re-rendering works for photos taken with 0.6.0 or later while their source is kept; older
  photos only offer before/after when an `_original` was saved. Re-rendering cannot change white
  balance, exposure or dynamic range (they were applied at capture). Sources are JPEG (8-bit), so
  strong tone changes on re-render have less latitude than at capture.
* The gallery shows only photos Noira saved; there is no zoom in the photo view yet.
* Video.
