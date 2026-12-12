Closes #120.

## Root cause

On the redesign seek view the apply hook receives the transparent `seek_bar_thumb` (24 dp, z-above) with a `ColorDrawable`, while the visible line is the sibling `seek_bar_progress` bar. Samsung hides that bar's own `is7/e` drawable (`getProgressDrawable()` null, `mProgressDrawable` null at apply time), and the flat path wrapped the thumb, centring the bands on the 24 dp thumb bar — pills ~10 px above the line, drawn as separate slabs.

## Fix

- Route non-layer drawables to the sibling line bar regardless of drawable readability; clear the thumb's overlay drawable.
- Keep a bar that already carries our wrapper or a real non-`ColorDrawable` drawable.
- Capture the line rect at install/rebind (`geometry()`) and paint the bands on it with the line's own `g` thickness; host bounds only as fallback.
- Reflective `Drawable`-field fallback (`track()`) when `getProgressDrawable()` is null.
- Classic layer contract and apply containment unchanged.

## Evidence

Samsung SM-G998W before/after: bands ~10 px above the line → on the line, aligned with its endpoints and thickness; zero apply-fail / VerifyError. `:patches:test` 296 green. Details and capture paths: https://github.com/byDimasik/vk-video-revanced-patches/issues/120#issuecomment-7641977118

## Tests

`./gradlew :patches:test` — 296 green. Structural coverage for sibling routing, thumb clear, geometry capture/reuse, and the drawer's line rect.
