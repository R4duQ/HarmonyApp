# Getting music: Figma references

Exports of the page *Descărcare · Redesign* in the phone's Figma file
(`Bj9Z7C1JD7kaXGK8h5Tw8M`, page `198:3630`). They are the references the
`*FigmaTest` screenshot tests compare against while the redesign in
`docs/redesign/11-download-rules.md` is built.

- `<slug>_light.png`, `<slug>_dark.png`: the 36 screens, 393 × 918 at 1×.
- `<slug>_ro_light.png`: the Romanian versions of the screens with the
  longest copy.
- `<slug>_200_light.png`: font scale 200% (Android's non-linear scale),
  taller than 918 because the screen scrolls.
- `art/`: the six sample covers used on the screens.
- `frames.json`: slug → Figma node IDs (light, dark, variants), plus the
  IDs of the page's sections.

When a screen changes in Figma, export it again under the same name; when
code shows that a screen cannot work as drawn, fix the Figma frame first,
then the export, then the code.

## How the frames match the app

- **Text sits in its whole line box.** Figma keeps the full line height above
  the first line and below the last; Compose trims it by default. The
  redesigned screens set their text with `boxed()` (feature/downloads `ui/`)
  so a 16/22 line takes 22 dp, as in the frame.
- **Tracking follows the app's tokens.** The page's text styles
  `Room/bodySmall`, `Room/label` and `Room/labelSmall` were set to 0.1 px on
  8 Dec, as `RoomType` has them. Exports made before that (every screen
  except the seven `settings_folder_*`) are re-exported as each stage builds
  its screen.
- **How close is close.** `FigmaCompareKit` reports a raw mean channel delta
  and a smooth one (3 × 3 averages). On a correct layout, text-dense views
  measure about raw 7 / smooth 3.6, all from glyph edges; the same render
  moved by 1 px measures 10.4 / 6.0.
