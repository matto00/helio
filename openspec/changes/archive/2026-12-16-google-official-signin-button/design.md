## Context

`LoginPage.tsx` and `RegisterPage.tsx` each render `.auth-google-btn` with `<span>G</span>`. The class shares its CSS recipe in `auth.css` with `.auth-secondary-btn` (the consent page). Behaviour lives in `useGoogleSignIn(returnPath)` and is already shared. No other screen offers Google sign-in (searched `frontend/src` and `e2e`).

## Guideline text relied on

Read 2026-12-15 from https://developers.google.com/identity/branding-guidelines (the page says "Last updated 2026-07-07 UTC.").

| Topic | Text or value on the page |
| --- | --- |
| Custom buttons | "If you, however, need to adapt the button to match your app design, adhere to the following guidelines." |
| Wording | "Sign in with Google", "Sign up with Google", or "Continue with Google" |
| Light | "Fill: #FFFFFF Stroke: #747775 \| 1px \| inside Font: #1F1F1F \| Google Sans Medium \| 14/20" |
| Dark | "Fill: #131314 Stroke: #8E918F \| 1px \| inside Font: #E3E3E3 \| Google Sans Medium \| 14/20" |
| Neutral | "Fill: #F2F2F2 Stroke: No stroke Font: #1F1F1F" (not used) |
| Font | "The button font is Google Sans Medium." |
| Padding, web | 12px left of the logo, 10px right of the logo, 12px right of the text (image alt text) |
| Padding and size | Do: "Stick with the Google "G" with fixed padding and size." |
| Logo | "Regardless of the text, you can't change the size or color of the Google "G" logo." |
| Logo | "It must be the standard color version (the standard color gradient super G logo) and appear on a white background." |
| Logo, themes | Do: "Use the Google brand color for Google icon for dark, light, and neutral modes." Don't: "Put the standard color Google "G" icon on a colored background other than light, dark, or neutral." |
| Logo, sizes | "If you need to create your own custom size Google logo, start with any of the logo sizes included in the download bundle." |
| Shapes | "Rectangular, Pill" |
| Size | "You can scale the button as needed for different devices and screen sizes," with the aspect ratio preserved |
| Prominence | "displayed at least as prominently as other third party sign-in options"; "approximately the same size and have similar visual weight" |
| States | No hover, pressed, focus or disabled rule on the page |

"Appear on a white background" conflicts on its face with the approved dark style. Google's own dark assets in the bundle put the colour logo on `#131314`, and the do/don't captions allow light, dark and neutral, so the dark style is used exactly as the bundle ships it.

What may be customised: theme, shape, width, scale, the three wordings and their translation. What may not: logo colour, logo proportions, the fills, strokes, text colours and font above.

## Assets (all served by Helio)

Source bundle: https://developers.google.com/static/identity/images/signin-assets.zip, downloaded 2026-12-15, sha256 `ba884069e12093b06bcfd776915081254a7c95094b80d50be2c5dc6bac1c1da1`.

| Repo file (under `frontend/src/features/auth/ui/google/`) | Bundle path | sha256 |
| --- | --- | --- |
| `google-g-light.png` | `Android + Web/PNG @4x/Light/Theme=Light, Show text=No, Shape=Square, Platform=Android+Web@4x.png` | `2bc2ae8e4c67de66d74bf1deed12cd8f22981270266a487576b671b0b4df361c` |
| `google-g-dark.png` | `Android + Web/PNG @4x/Dark/Theme=Dark, Show text=No, Shape=Square, Platform=Android+Web@4x.png` | `0da0f2b6250ddbde07200b1d49555111c314fe32bde94c9f7a306227650e50d5` |
| `google-sans-medium-ascii.woff2` | subset of Google Sans, see D3 | recorded in `SOURCE.md` |
| `OFL.txt` | https://raw.githubusercontent.com/google/fonts/d4eb04601981780781306966afb88e876652bab4/ofl/googlesans/OFL.txt | `2b75ef20f13d83a7514aee452c4782c20cdc9ff2dee17600f44d37a06d4fb958` |

A `SOURCE.md` beside them records the sources, hashes and the exact subset command.

## Decisions

**D1. One component, `GoogleSignInButton({ returnPath })`.** It calls `useGoogleSignIn` itself, so each page keeps only its `returnPath`. Same element (`button type="button"`), same accessible name ("Continue with Google" exactly, logo `aria-hidden`), same `disabled={pending}`. It has its own stylesheet, `GoogleSignInButton.css`; `.auth-google-btn` leaves `auth.css`, and `.auth-secondary-btn` keeps its recipe unchanged.

**D2. The logo is Google's icon-button PNG, byte for byte, shown through a 20x20 window.** The bundle has no bare logo: the smallest official asset is the 40x40 icon button (160x160 at @4x) with the 20x20 logo at (10,10). A `span` of 20x20 uses it as `background-image` at `background-size: 40px 40px; background-position: -10px -10px`. The window shows the logo and the asset's own fill, which equals the button fill, so nothing is redrawn, recoloured or resized. @4x stays sharp at 2x density with 200% zoom. Rejected: the bundle SVGs (they paint the gradient through `foreignObject`, which Safari renders unreliably inside an image, and using only the logo means editing the file); `g-logo.png` (not from the download bundle and not square).

**D3. Google Sans Medium, self-hosted, printable ASCII only.** The font is under the SIL Open Font License with no reserved font name, so a subset may be shipped with its licence text. Built from `GoogleSans[GRAD,opsz,wght].ttf` at google/fonts commit `d4eb0460` (sha256 `d0a87d835a944b8b40d0e82a5651bb59ab97b936a2aeed5946eb57e7b2a3a90a`), pinned to `wght=500, opsz=17, GRAD=0`, subset to U+0020-007E, woff2. `opsz=17` is the axis minimum, so it is what 14px text gets. At 14px "Sign in with Google" measures 126.7px, matching the bundle's 180px button (180 - 12 - 20 - 10 - 12 = 126), so letter spacing is `normal`. `@font-face` family name `Google Sans`, weight 500, `font-display: swap`; the stack is `"Google Sans", "Google Sans Fallback", var(--font-sans)`. `DESIGN.md` requires a matched fallback for every new web face (HEL-1678), so `Google Sans Fallback` is a `local()` face over the Arial family with `size-adjust` and the ascent, descent and line-gap overrides computed by the method in `scripts/fonts/fallback-metrics.py`, inputs and numbers recorded in `SOURCE.md`. The check: with the font request blocked, the button is the same height and the logo moves by at most 2px compared with the loaded face. (The advance widths alone give 0.16px. Measured in headless Chromium on Linux it is 2px: hinting rounds each fallback advance to a whole pixel, so the label is 139px against 143px, unchanged for every `size-adjust` from 104% to 109%.) The subset keeps the licence name records (IDs 0, 13, 14). The whole printable ASCII range is kept so a change between the approved wordings never falls back.

**D4. The font file must never become a `data:` URL.** The policy on the HEL-1859 branch has `font-src 'self' https://fonts.gstatic.com` with no `data:`, and Vite inlines assets under 4 KB. The font URL carries `?no-inline`, and the built output is checked. Images allow `data:` and both PNGs are above 4 KB.

**D5. Theme mapping.** `data-theme="light"` uses Google's Light style, `data-theme="dark"` uses Dark. It follows the app's theme, not the system's.

**D6. Size and shape.** Full width like the submit button, `min-height: var(--control-lg)` (40px, the same as the submit button and Google's own asset), with the logo window `flex: none`. The 1px inside stroke plus padding gives at least 12px at each side, the logo is always 20x20 and the logo-to-text gap is always 10px. The logo and text are centred as one group, so the side space grows with the width while the fixed padding around the logo does not change. Google's own button does the same: its API has a custom `width` (up to 400px) and `logo_alignment: "center"` (https://developers.google.com/identity/gsi/web/reference/js-reference, read 2026-12-15). A left-aligned logo far from centred text would look unlike the submit button above it. Corners are 4px, Google's rectangular shape. `min-height` rather than `height` with vertical padding lets long text or text-only zoom wrap instead of clipping.

**D7. States.** Google gives no state rules, so none of the specified values change in any state. Hover adds a 1px ring outside the button in the stroke colour (`box-shadow`), inside `@media (hover: hover)` and only when not disabled. The logo window is opaque, so a hover overlay under it would show a box around the logo, and one above it would tint the logo. Focus keeps the app's global `:focus-visible` ring. Pending keeps today's `opacity: 0.55` and `cursor: not-allowed`.

**D8. Conflicts with DESIGN.md.** For this button only, Google's rules win over the token rules: literal fills, strokes and text colours, the Google Sans family, the 4px corner (tokens are 6/9px) and the hover ring. A short comment in `GoogleSignInButton.css` and a documented exception in `DESIGN.md` (beside the existing hardcoded-colour exception) say so. Guards that pin literals (known: `theme/elevationTokenGuard.css.test.ts`, for `box-shadow` and `border-radius`) get an exact pin with that reason, never a wider rule.

## Verification

- Jest, red first: both pages render the shared component; name is exactly "Continue with Google"; the logo is hidden from assistive technology; no lone "G" text; both PNGs match the bundle hashes; the font is not inlined. Existing `GoogleSignIn.test.tsx`, `LoginPage` and `RegisterPage` tests pass with no assertion weakened.
- E2e `e2e/hel2161-google-signin-button.spec.ts`, red first, on both pages at 390 and 1280 px, light and dark: computed fill, stroke, text colour, font size, line height, corner, height at least that of the submit button, the 20x20 logo, the 10px gap and at least 12px on each side; the blocked-font layout check from D3; the Google Sans face is the one actually rendered; the logo file is served from the app's origin and decodes; with `font-src 'self'; img-src 'self'` on the document nothing about the button is blocked; a keyboard focus shows the app's ring; click leads to the pending state with one start request (mocked, never reaching Google).
- One-off: the production build under the full policy from the HEL-1859 branch, and 200% zoom and long text, with screenshots beside the email form.

## Risks

- HEL-837 and HEL-1716 edit the same pages. The diff there is one import and one element per page.
- Google can change its guidelines. `SOURCE.md` and this table record what was relied on and when.

## Gate-Chain Implications Checklist

Not applicable: no change to `.husky/**` or a script it runs.
