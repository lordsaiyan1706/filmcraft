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
`BootIntro` plays once, before the introduction pages: the app icon comes apart and is assembled into
the rangefinder camera, then the wordmark, then a welcome screen.

**Layers** (`res/drawable-nodpi/intro_*.webp`, positions in the generated `IntroLayers.kt`). They are
cut from the owner's artwork by `art/intro/make_layers.py`:
* icon: top housing with the dial, silver trim, leather body with the red window, NOIRA plate;
* camera: top plate, chassis with the lens cut out, bottom trim, lens.

Drawn in code: the lens mount (bayonet with lugs) and sensor revealed in the empty mount, lens-ring
highlights that turn with the lens, the glass reflection, the red indicator glow, the studio light and
contact shadows.

**Timeline** (`IntroTimeline`). One clock drives every property as a function of time: eased curves,
and a small overshoot only where parts lock together.

| Keyframe | ms | What moves |
|---|---|---|
| 01 | 0–500 | icon scales 0.75 → 1 under the light; red indicator glows |
| 02 | 500–1000 | housing (with dial) lifts, plate drops, shadows open between them |
| 03 | 1000–1600 | exploded along the vertical axis; the trim separates |
| 04 | 1600–2300 | chassis with open mount and sensor appears; top plate lowers in, trim rises in; icon parts dissolve into them |
| 05 | 2300–3000 | lens comes from in front, turns 110° onto the bayonet, locks; reflection crosses the glass |
| 06 | 3000–3800 | settle (2.5 % → 1), red indicator lights, hold |
| 07 | 3800–4400 | camera scales to 0.86 and fades into black |
| 08 | 4400–5000 | N O I R A letter by letter, "FILM CAMERA EXPERIENCE / FOR ANDROID" |
| 09 | 5000–6000 | wordmark rises to a header (red dot); welcome headline (serif), line, Get Started →, Skip |

**Flow.**
* **Get Started** opens the introduction pages; it is the only Get Started (page 1 has a Next arrow).
  The dark welcome screen gives way to the light page through a soft-edged circle growing from the
  button (750 ms) while the welcome text fades.
* The app's leaf-shutter click (with haptic) plays as the lens locks (K06), under the same rules as a
  photo: the shutter-sound setting applies, and silent or vibrate mode mutes it. It does not play
  when the animation is skipped past that point.
* The system launch screen (Android 12+) is plain black with no icon, so the start is one continuous
  black into the sequence.
* **Skip** completes onboarding and opens the camera.
* A tap during the animation jumps to the welcome screen.
* Reaching the welcome screen persists `AppSettings.introSeen`, so the sequence does not replay.
* "Show introduction again" (Settings) resets it.
* With system animations off, the welcome screen shows at once.

**Checking frames without a device:** `./gradlew :app:testDebugUnitTest -PintroFrames --tests '*IntroFramesTest*'`
renders the real composable at 100 ms steps with Robolectric (native graphics; the test lives in `app/src/introFrames` and is only compiled with that flag) into
`app/build/intro-frames/`.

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
