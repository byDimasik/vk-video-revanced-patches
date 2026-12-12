## Root cause

On the redesign shell the happen hook receives the **`seek_bar_thumb`** `AppCompatSeekBar` (24 dp tall, z-above), not the visible line. The thumb declares `@android:color/transparent`, so `apply` is handed a plain `ColorDrawable`, while the real line is the **sibling `seek_bar_progress`** bar — whose own `is7/e` drawable Samsung hides: `getProgressDrawable()` answers `null` and the backing field `mProgressDrawable` is still null at apply time. `siblingBar()` only ran for a null drawable and itself demanded a readable drawable, so the flat wrapper was installed on the thumb bar, `drawFlat` centred its rects on the 24 dp bar's `bounds.centerY()`, and the line was never replayed. Result: pills ~10 px above the line as separately drawn slabs, and the visible line untouched.

## Fix (`dd387b6`)

- Non-layer drawables now resolve the **sibling line bar** first (whether or not its drawable is readable) and install the wrapper there; the thumb's own overlay drawable is cleared (`setProgressDrawable(null)`) so the app's pucks stop floating above the line.
- A bar whose own drawable is already our wrapper, or a real non-`ColorDrawable` drawable, keeps its own bar — no regression for a shell that hands the line directly.
- The line rect is captured at install and on rebind (`geometry()` from the line bar's left/top/height/width relative to the host) and `drawFlat` paints the bands on that rect with the line's own `g` thickness; the host bounds remain only the fallback when no geometry was captured.
- Reflective `Drawable`-field fallback (`track()`) reads the bar's first non-`ColorDrawable` drawable when `getProgressDrawable()` answers null.
- Classic (`is7/c` layer) contract and the apply-time containment unchanged; the reflective walk is the only new reflective surface, and it is wrapped in a `Throwable` catch.

## Samsung evidence (SM-G998W, gate build)

- `before.png` / `before-zoom.png`: `9af6c9f`-era build — blue pills and dashes floating ~10 px **above** the thin line, line itself unchanged.
- `after.png` / `after-zoom.png`: same video/timestamp on `dd387b6` — the bands sit **on** the line, aligning with its endpoints and thickness; unplayed line still visible between segments.
- `logcat` on the fixed build: no `apply-fail`, no `VerifyError`, no `flat-fail`.

Capture files (local, referenced by path):
`/home/bydimasik/vk-video-patch-project/before.png`, `before-zoom.png`, `after.png`, `after-zoom.png` (actual copies under `/home/bydimasik/.openclaw/workspace/`).

## Tests

`./gradlew :patches:test` — **296 green, 0 failures**. New/updated structural coverage: sibling routing ahead of the flat installer, thumb overlay cleared, geometry captured on both install and rebind, line rect consumed by `drawFlat`, sibling resolver no longer requires a readable drawable, plus the e2e conditional-manifest update.
