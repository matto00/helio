## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed `91420a7422245414ae8b2eb18339376f50018dd3` against `5743ea1848e2ac52683f5492f1da7d14f9f601a8` (origin/main after a fresh fetch, also the merge base).

Screenshots are in `/home/matt/Development/helio/.concertino/runs/HEL-2161/evidence/.concertino/scratch/HEL-2161/skeptic-final/` (file names below).

### What I verified (with evidence)

**Google's guidelines — met.**
- I fetched Google's page again ("Last updated 2026-07-07 UTC"). The light and dark fill, stroke, text colour, font, 14/20 size, wording, padding and logo rules quoted in design.md match it, with the date read.
- Both logo PNGs are byte-identical to the files in Google's unpacked bundle (sha256 `2bc2ae8e...`, `0da0f2b6...`).
- Beside Google's own "Show text=Yes" buttons at the same scale, the logo, typeface, text weight, corner and stroke look the same in both themes (`vsgoogle.png`).
- "Appear on a white background" conflicts on its face with Google's dark style. The design says so and follows Google's shipped dark asset. I agree.

**One shared component, prominence — met.** Both pages render `GoogleSignInButton`; `useGoogleSignIn` is untouched. The button is exactly the submit button's size: 276x40 at 390 px and 334x40 at 1280 px, on both pages.

**Served by Helio, HEL-1859 policy — met.** I built for production and served `dist` from a local server with the policy read from the HEL-1859 branch, enforced instead of report-only.
- On both pages in both themes the logo and the font return 200 from Helio's origin and the Google Sans face loads.
- The only violation is `script-src-attr inline`. It comes from the existing `onload` attribute on the app font link in `app.html`, which the HEL-1859 branch already replaces. It is not caused by this change.

**Behaviour unchanged — met** (running app on port 7593, start request mocked).
- A double click sends one start request.
- With start answering 500 or failing on the network, both pages fall back to `/api/auth/google`, once.
- Opening `/pipelines/abc?x=1` signed out and clicking stores `helio.auth.returnTo` = `/pipelines/abc?x=1`.
- Enter on the focused button makes it pending: disabled, dimmed.
- The error box and its logic are not in the diff. The only console error is the expected signed-out 401.

**Visual judgment — good** (`m390.png`, `m1280.png`, `states.png`). It sits well under the submit button in both themes. The 4px corner beside 9px corners is visible but is Google's shape and is documented. Hover is a clear 1px ring that changes none of Google's values, focus is the app's orange ring (2px, 2px offset), and there is no horizontal overflow.

**200% zoom and long text — met.** At 200% of 1280 the layout is normal. At 200% of 390 the label wraps inside words, with nothing clipped and the logo intact. The page heading is already cut off at that width, independently of this change (`zoom.png`).

**DESIGN.md exception — sound.** It is limited to this control, lists each literal, and the token-guard pins are one file and one declaration each.

**Tests.** The new tests measure computed values and the face really rendered, and the blocked-font test proves that the two faces differ, so it cannot pass emptily. I read the mutation record against the assertions; I did not repeat the mutations.

Gates I ran at this head:
- `e2e/hel2161-google-signin-button.spec.ts`: 17 passed.
- jest `features/auth/` and `elevationTokenGuard`: 34 suites, 291 tests passed.
- lint, typecheck, format:check, check:tokens, production build, `openspec validate --strict`: all exit 0.
- I did not re-run the full `npm test`; the evaluator reports it green for the same code.

Servers stopped; ports 7593, 10500 and 17593 are free. No tracked file changed.

### Verdict: CONFIRM

### Non-blocking notes
- **LOW, real: fixed line height with a larger browser text size.** `GoogleSignInButton.css` sets `line-height: 20px` while the font size is in rem. With the browser's default text size at 32px instead of 16px, the wrapped lines touch or overlap (`textsize.png`). At 24px (Chrome's "Very large") they are tight but legible. Browser zoom is not affected, and the rest of the page already breaks at that size. `line-height: calc(20 / 14)` still gives 20px by default and fixes it; I checked that in the running app. It can go in with any later edit of this file and does not need a ticket.
- `LOGO_ASSET` in `e2e/support/hel2161-google-button.ts` is exported but never used.
- The archive path `2026-12-16-google-official-signin-button` is written in DESIGN.md, the stylesheet and SOURCE.md. Archive on that UTC date or update all three.

### Follow-ups
None worth a ticket.
