# First-launch introduction

Five pages shown once, before the camera asks for permission (`app/…/onboarding/`).

| Page | Headline | Visual (all real app output) |
|---|---|---|
| 01 Welcome | Photography, your way. | A photograph rendered in the Kerbside recipe inside viewfinder corner marks; fallback: drawn lens/iris |
| 02 Film simulations | Every frame has a character. | The same photograph in five built-in recipes (Kerbside, Golden Hours, Summer 1987, Anamorphic, Silver Street), cross-fading; tap a thumbnail to choose; fallback: the colour checker rendered through each look |
| 03 Recipes | Make it yours. | The real values of the Kerbside recipe (film, DR, highlights, shadows, colour, colour chrome, grain, white balance) with proportional tracks that draw in |
| 04 Computational | More than a filter. | Draggable before/after: the unprocessed source vs. the same frame in Kerbside; tags name shipped features only (multi-frame HDR, RAW development, colour engine) |
| 05 Ready | Your perspective. Your camera. | An iris that opens; the page turns to the camera's ink and "Open Camera" fades into the viewfinder |

## Imagery
No stock or invented imagery is used. The photograph comes from, in order:
1. **Curated photographs bundled with the build**: put your own JPEGs (taken with FilmCraft, unprocessed
   sources work best) in `app/src/main/assets/onboarding/`; the first file in name order is used.
2. **The user's own photographs**: the newest unprocessed source FilmCraft kept for re-rendering
   (app-private, Settings → Gallery). After an update, the introduction therefore shows the user's work.
3. **No photograph** (fresh install): the colour checker rendered by the engine through each look, and
   drawn camera graphics. Captions always say which of these is shown.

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
