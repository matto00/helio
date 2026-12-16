# Google sign-in button assets (HEL-2161)

Everything the "Continue with Google" button needs is served by Helio. Nothing loads from a Google host.
Rules relied on and the date they were read: `openspec/changes/archive/2026-12-16-google-official-signin-button/design.md`.

## Logos

Source: Google's own download, https://developers.google.com/static/identity/images/signin-assets.zip, downloaded
2026-12-15, zip sha256 `ba884069e12093b06bcfd776915081254a7c95094b80d50be2c5dc6bac1c1da1`. The PNGs are copied
byte for byte (the test `GoogleSignInButton.assets.test.ts` pins both hashes).

| File                 | Bundle path                                                                                        | sha256                                                             |
| -------------------- | -------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------ |
| `google-g-light.png` | `Android + Web/PNG @4x/Light/Theme=Light, Show text=No, Shape=Square, Platform=Android+Web@4x.png` | `2bc2ae8e4c67de66d74bf1deed12cd8f22981270266a487576b671b0b4df361c` |
| `google-g-dark.png`  | `Android + Web/PNG @4x/Dark/Theme=Dark, Show text=No, Shape=Square, Platform=Android+Web@4x.png`   | `0da0f2b6250ddbde07200b1d49555111c314fe32bde94c9f7a306227650e50d5` |

Each is the 40x40 icon button at 4x (160x160). The component shows the 20x20 logo through a window at
`background-size: 40px 40px; background-position: -10px -10px`; no pixel is redrawn, recoloured or resized.

## Font

`google-sans-medium-ascii.woff2` (sha256 `0339d634a77dd8efb1ed4ca6bddc092fb6dabea787fc0bb15fb34cc15ac10ab4`) is Google
Sans Medium, subset to U+0020-007E. Google Sans is under the SIL Open Font License 1.1 (`OFL.txt`, sha256
`2b75ef20f13d83a7514aee452c4782c20cdc9ff2dee17600f44d37a06d4fb958`, from
https://raw.githubusercontent.com/google/fonts/d4eb04601981780781306966afb88e876652bab4/ofl/googlesans/OFL.txt), which
allows a subset with the licence text; the file has no reserved font name. The subset keeps name records 0, 13 and 14.

Input: `GoogleSans[GRAD,opsz,wght].ttf` at google/fonts commit `d4eb04601981780781306966afb88e876652bab4`, sha256
`d0a87d835a944b8b40d0e82a5651bb59ab97b936a2aeed5946eb57e7b2a3a90a`.

Command (fontTools 4.68 with brotli; run with `python3 -I`):

```python
f = TTFont(src)
inst = instancer.instantiateVariableFont(f, {"wght": 500, "opsz": 17, "GRAD": 0})
opts = subset.Options()
opts.flavor = "woff2"
opts.name_IDs = [0, 1, 2, 3, 4, 5, 6, 13, 14]
opts.layout_features = ["kern", "liga", "calt", "ccmp", "locl", "mark", "mkmk"]
opts.notdef_outline = True
opts.drop_tables += ["DSIG"]
sub = subset.Subsetter(opts)
sub.populate(unicodes=list(range(0x20, 0x7F)))
sub.subset(inst)
inst.flavor = "woff2"
inst.save(out)
```

`opsz=17` is the axis minimum, so it is what 14px text gets. "Sign in with Google" measures 126.69px at 14px, which
matches the 180px button in Google's bundle (180 - 12 - 20 - 10 - 12 = 126).

### Matched fallback (`Google Sans Fallback`)

Derived from the PINNED instance above (wght 500, opsz 17, GRAD 0), not the variable file's default (wght 400,
opsz 18), by the average-advance method of `scripts/fonts/fallback-metrics.py` (English letter frequency plus the
space) against Liberation Sans Regular, which is metric-compatible with Arial and Arimo:

| Property          | Value   |
| ----------------- | ------- |
| size-adjust       | 106.81% |
| ascent-override   | 90.44%  |
| descent-override  | 26.78%  |
| line-gap-override | 0.00%   |

Choice, not an oversight: only an Arial-family face is declared (the app's other fallbacks also have a DejaVu face).
The font stack continues to `var(--font-sans)`, so a machine with no Arial-family font falls through to the app's
own matched faces. Check: with the font request blocked the button is the same height and the logo barely moves
(`e2e/hel2161-google-signin-button.spec.ts`). The advance-width arithmetic gives 142.66px (Google Sans) against 142.98px
(fallback) for "Continue with Google", a 0.16px logo shift. Measured in headless Chromium on Linux the label is 143px
against 139px, because a local() face is laid out there with whole-pixel hinted advances and the result is the same for
every size-adjust from 104% to 109%; the logo therefore moves 2px, and the e2e bound is that measured 2px.

Rebuilding the font gives a different sha256, because fontTools rewrites the `head` timestamp; the tables otherwise
match.

If a new subset is built, update the hash above and this file in the same change.
