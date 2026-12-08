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
