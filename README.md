# Noira

> Formerly **FilmCraft**. The package and code namespace (`com.filmcraft`) are unchanged, so updates
> install over earlier builds; photos taken before the rename stay in `Pictures/FilmCraft` and are still
> shown in the gallery. New photos go to `Pictures/Noira`.

A native Android stills camera with an original colour engine and a deliberate, rangefinder-style
shooting experience. Runs on Android 11+ phones with OpenGL ES 3.0 and a Camera2 camera; developed and
validated on a Samsung Galaxy S25 Ultra. Features follow what each phone reports (lenses, manual
controls, RAW, Night, Display P3) and what it can process (see `docs/DEVICES.md`).

* **Original colour science** — parametric pipeline (white balance, film crosstalk, hue-specific
  OkLCh grading with skin protection, film-like tone curves, colour/blue chrome, soft gamut
  mapping), evaluated into a 3D LUT shared by preview and final image.
* **Film looks** — eleven profiles inspired by classic film stocks and camera modes, plus curated
  recipes. Inspired approximations; no affiliation with any manufacturer.
* **Real controls** — DR modes that genuinely protect highlights, manual shutter/ISO/focus only
  where the hardware supports them, Kelvin WB via HAL where possible.
* **Procedural grain**, sharpening and dithering on the GPU, identical in preview and stills.
* **Honest diagnostics** — capability report and a measured performance overlay.

Docs: [Architecture](docs/ARCHITECTURE.md) · [Testing & install](docs/TESTING.md) ·
[Known limitations](docs/KNOWN_LIMITATIONS.md)

Status: phases 1–2 implemented and host-tested; on-device validation has not happened yet.
