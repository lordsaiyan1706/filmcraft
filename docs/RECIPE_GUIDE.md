# Recipe guide

A paged guide in the introduction's design (`app/…/guide/`), explaining what each recipe setting does.

* **Where it opens:** the camera shows a one-time "Recipe guide" card after the introduction, until the
  guide is opened or the card is dismissed (`AppSettings.recipeGuideSeen`). It is always available from
  the recipe library (GUIDE) and Settings → About → Recipe guide.
* **Pages:** recipes, film profile, dynamic range, highlights & shadows, colour, colour chrome, white
  balance, grain & sharpness, then "Make your own." Its "Create a recipe" button opens a new recipe in
  the editor over the live viewfinder, and "Browse all recipes" opens the library.
* **Examples are real:** each example is a recipe (`RecipeGuideContent`) rendered from the bundled
  photograph by the still renderer (`LookRenderer`, shared with the introduction), so it shows what the
  setting does. With no bundled photograph, the engine-rendered colour chart is shown. Grain is shown as
  a close crop so it can be seen at phone size.
* **Dynamic range** is drawn rather than rendered: it changes capture exposure (DR200/DR400 underexpose
  by one or two stops and the tone curve brings the mid-tones back), which a finished photograph cannot
  show.
* A unit test checks that every page's examples are valid recipes and visibly different from each other.

## Sample user recipes

The recipe library and the camera's recipe sheet have a **User recipes** section: the user's own
recipes first, then six samples shipped with the app (`BuiltInRecipes.SAMPLES`), marked "Sample". They
are not in the built-in categories. Choosing a sample opens **How it was made**
(`SampleRecipeDialog`):
* the recipe's own photograph rendered in it (hold to see the original);
* the community recipe it started from;
* one step per setting group, with the value read from the recipe itself (`SampleNotes`, so it cannot
  disagree with the recipe) and the reason for it;
* what the original uses that Noira has no equivalent for.

Its buttons are "Edit a copy" (opens a copy in the editor) and "Shoot with it".

### Sample photographs

Each sample has the photograph that suits its look (`SampleNotes.Note.photo`). Photos are resized to
1280 px with metadata removed.

| Recipe | Photograph | Source |
|---|---|---|
| High Noon | `samples/cliff_beach.jpg`, cliffs over a turquoise bay | Unsplash (free licence), supplied by the project owner |
| Daily Bright | `samples/coast_view.jpg`, coastline from a hill | Unsplash (free licence), supplied by the project owner |
| Summer Reel | `samples/river_valley.jpg`, river valley in evening light | Unsplash (free licence), supplied by the project owner |
| Daylight Neg | `samples/lake_couple.jpg`, couple wading in a lake | Unsplash (free licence), supplied by the project owner |
| Desert Motel | `onboarding/01.jpg`, street café | Project owner |
| Neon Hours | `onboarding/02.jpg`, mountain bridge at dusk | Project owner |

Unsplash's licence allows use in an app without permission. Photographer credit is appreciated and
should be added here once the photographers' names are known. It does not cover sale of the photos
unmodified or building a competing image service.

## How the samples were made

Six built-ins (High Noon, Daily Bright, Summer Reel, Daylight Neg, Desert Motel, Neon Hours) take their
direction from film-simulation recipes published for recent X-Trans VI cameras on Fuji X Weekly. Names
and values are Noira's own:

* Film simulations map to Noira profiles (bold chrome colour → Vivid, muted chrome → Reportage).
* Grain: weak 0.3, strong 0.65; small 0.8, large 1.4.
* Colour chrome and blue: weak 0.5, strong 1.0.
* Tone, colour, sharpness and white-balance shifts keep their numbers.
* Fluorescent white balance → 6500 K. Auto dynamic range → DR200. Exposure compensation is the low end
  of the suggested range.
* Clarity and the cameras' area-based dynamic-range modes have no equivalent and are left out.

They are reinterpretations for this engine, not equivalents of any camera's output.

## Sharing recipes by QR code

* **Share:** in the recipe library, a recipe's menu has "Share as QR code". It shows the code and can
  share it as an image with the recipe's name ("Share image"). "Share as file" still exports the
  `.json` recipe file.
* **Import:** the library's IMPORT menu has three options:
  * "Scan QR code": the Google Play services code scanner, so Noira needs no extra camera permission.
    The scanner is downloaded by Play services on first use.
  * "QR code from a picture": a screenshot or photo of a code, read on the device with zxing.
  * "Recipe file".
* **Payload** (`RecipeQr`): `noira://r/1/` + base64url(deflate(compact recipe JSON)), about 700
  characters for the built-ins. QR level M; payloads over 1800 characters are refused and shared as a
  file instead. Being a link, a code scanned with the phone's own camera app can open Noira
  (`noira://r` intent filter), which asks "Add …?" before importing.
* Imports go through the same validation and id handling as recipe files.
* Tests check that every built-in survives payload → QR image → scan → recipe, and that malformed codes
  are rejected.

## Test shot in the recipe editor

"◉ TEST SHOT" in the editor takes a real photo with the draft and shows it over the viewfinder. Nothing
is saved. The unprocessed frame (camera processing, aspect-ratio crop, 1600 px long side) is kept in
memory and re-rendered with the draft on every change, debounced by 180 ms. It uses the same 65³ LUT
and finishing as a photo.

Exposure, dynamic range, white-balance mode and noise reduction are applied by the camera when the
photo is taken. When one of them changes, the shot says "Retake to see: …" instead of pretending.
Test shots always use the camera's processing, even when "Develop photos from RAW" is on.
"LIVE VIEW ✕" returns to the viewfinder; saving or cancelling the recipe discards the shot.
