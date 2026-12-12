# First-launch introduction

Five pages shown once, before the camera asks for permission (`app/…/onboarding/`). Copy is kept to a
number and a headline per page — no supporting paragraphs or marketing captions.

| Page | Headline | Visual (all real app output) |
|---|---|---|
| 01 Welcome | Photography, your way. | A photograph rendered in the Kerbside recipe inside viewfinder corner marks; fallback: drawn lens/iris |
| 02 Film simulations | Every frame has a character. | The same photograph in five built-in recipes (Kerbside, Golden Hours, Summer 1987, Anamorphic, Silver Street), cross-fading; tap a thumbnail to choose; fallback: the colour checker rendered through each look |
| 03 Recipes | Make it yours. Share it. | The real values of the Kerbside recipe (film, DR, highlights, shadows, colour, colour chrome, grain, white balance) with proportional tracks that draw in, and the recipe's real, scannable QR code ("Share by QR code") |
| 04 Computational | More than a filter. | Draggable before/after: the unprocessed source vs. the same frame in Kerbside |
| 05 Ready | Your perspective. Your camera. | An iris that opens; the page turns to the camera's ink and "Open Camera" fades into the viewfinder |

## Title sequence (first launch)
Before page 1, `BootIntro` plays a 6.6 s title sequence on black:
1. the app icon fades in under a spotlight, and a light sweeps across it;
2. it grows and dissolves into the rangefinder camera it stands for;
3. the camera dims;
4. "N O I R A" appears letter by letter, then "FILM CAMERA EXPERIENCE / FOR ANDROID";
5. everything fades out to reveal page 1.

Tap anywhere to skip to the fade. It is not shown when the system's animations are turned off
(Accessibility › Remove animations).

Assets in `res/drawable-nodpi/` come from the project owner's artwork, with feathered transparent edges
so they sit on any background: `boot_icon.webp` is the app icon artwork, and `boot_camera.webp` is a
frame of the owner's title video. The owner's original video file would allow a smoother sequence.

## Imagery
No stock or invented imagery is used. The photograph comes from, in order:
1. **Photographs bundled with the build** in `app/src/main/assets/onboarding/` (name order, up to five).
   The first is used on every page; on the welcome page all of them rotate, each in a different look.
   Currently bundled, both taken by the project owner (resized to 1280 px, metadata stripped): `01.jpg`,
   a street café; `02.jpg`, a bridge on a mountain at dusk (also used by the sample-recipe sheet). Add more as `02.jpg`, `03.jpg`, … — only photographs you have the rights to.
2. **The user's own photographs**: the newest unprocessed source Noira kept for re-rendering
   (app-private, Settings → Gallery); used only when no photograph is bundled.
3. **No photograph**: the colour checker rendered by the engine through each look, and drawn camera
   graphics.

Every look is rendered by the real still renderer (`StillRenderer.renderBitmap`, same LUT, grain and
finishing as captures), one at a time in the background, so the first page appears immediately.

## Behaviour
* Shown only until completed or skipped (`AppSettings.onboardingDone`, DataStore); Settings → About →
  "Show introduction again" resets it.
* Swipe, Back/Next, Skip, system Back (previous page; exits on page 1), progress pills that track the
  finger, step counter.
* Camera permission is requested when the camera is first shown, not over the introduction.
* Motion: pager-driven parallax (visual moves against the swipe, text slower), fade/scale by distance,
  520 ms page animation, 700–900 ms cross-fades, no springs or bounces.
* Accessibility: headings, descriptions for photographs, charts and controls, "Step n of 5".
