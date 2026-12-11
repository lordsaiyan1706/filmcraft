# Running on any Android phone

Noira reads what each phone can do instead of assuming a particular model.

## Requirements
* **Android 11 (API 30) or newer.** Lens switching on multi-camera phones uses the zoom-ratio API
  added in Android 11.
* **OpenGL ES 3.0** (the look, viewfinder and still processing are GLES 3.0 shaders).
* A Camera2 camera (any hardware level; LEGACY devices get fewer controls).

## Features by Android version (everything else works from Android 11)

| Feature | Needs | Below that |
|---|---|---|
| Night (vendor extension) | Android 12 + the phone offering it | Night not shown |
| Sensor-accurate RAW on logical multi-cameras | Android 12 (per-sensor results) | Logical camera's metadata used |
| Night accepting zoom and other keys | Android 13 | Extension defaults |
| Rich haptics with touch attributes | Android 13 | Same effect, plain vibration |
| Knowing whether a shutter sound is legally required | Android 13 | The system enforces it where required |
| Display P3 capture | Android 14 + camera support | sRGB |
| Camera Kelvin white balance | Android 16 + HAL support | Approximate Kelvin, flagged `WB≈` |

## Device tiers (`DeviceProfile`)
Measured once at start from total RAM, Android's low-RAM flag and the media performance class.

| Tier | Rule | Still processed up to | Noira RAW development up to | Multi-frame HDR | Viewfinder stream |
|---|---|---|---|---|---|
| High | ≥ 7.5 GB RAM or performance class ≥ 13 | 16.9 MP | 25.5 MP | yes | ≤ 1920x1440 |
| Standard | 3.5–7.5 GB | 12.6 MP | 16.9 MP | yes | ≤ 1920x1440 |
| Light | < 3.5 GB or low-RAM device | 8.4 MP | 12.6 MP | no | ≤ 1440x1080 |

* The still size is the largest 4:3 camera output inside the tier's budget **and** the GPU's
  `GL_MAX_TEXTURE_SIZE`. Phones exposing 48–200 MP outputs get the largest size that fits instead of a
  frame that would run out of memory.
* RAW larger than the development budget is still saved as DNG; it is just not developed by Noira
  (the camera's processing is used).
* HDR also needs half-float GPU render targets.
* Settings → Diagnostics shows the tier this phone got.

## Force secondary lenses
On phones that reach extra lenses through the main camera's zoom (a logical multi-camera), the
setting binds those lenses to their own sensor. Settings lists the lenses it applies to on this phone,
or says it is not available: on phones whose lenses are separate cameras, or that have one lens.

## Not yet verified on other phones
Only the Galaxy S25 Ultra has been tested. Other phones may differ in:
* stream combinations a vendor accepts (the session falls back through simpler configurations and
  reports what it used);
* YUV plane layouts (handled generically: strides and pixel strides are honoured);
* how lenses are exposed (logical zoom vs. separate cameras).

The camera capability report and validation self-test (Settings → Diagnostics) are the way to check
a new phone.
