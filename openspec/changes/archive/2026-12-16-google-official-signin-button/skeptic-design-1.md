## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 5743ea1848e2ac52683f5492f1da7d14f9f601a8 (change directory untracked).

### What I verified (with evidence)

- **Hashes.** `sha256sum` of the zip, both chosen PNGs, `OFL.txt` and `GoogleSans.ttf` all equal design.md.
- **Logo window (D2).** Pixel scan of both 160x160 PNGs: the logo occupies x 10.0-29.75, y 10.0-30.0 (CSS px), so a 20x20 window at (-10,-10) holds it whole. Fill is (255,255,255) in light and (19,19,20) = `#131314` in dark, equal to the button fills; strokes are `#747775` and `#8E918F`.
- **Padding and text.** In the bundle's 180px button the logo starts at 12.0 and the text ink at 42.25, matching 12 + 20 + 10.
- **Shape.** The bundle's rectangular SVG uses a 4px outer corner. The dark SVG does paint through `foreignObject`, as D2 says.
- **Font (D3).** `fvar` is opsz 17-18, wght 400-700, GRAD -50-200. OFL 1.1, and the copyright line declares no reserved font name.
- **CSP (D4).** The HEL-1859 branch has `font-src 'self' https://fonts.gstatic.com` (no `data:`) and `img-src 'self' data: https:`. The installed Vite 8.1.6 supports `?no-inline`. Both PNGs (7192 and 7470 bytes) are above the 4 KB inline limit.
- **Guideline page.** Fetched twice. Every quotation in the design's table is on the page, except as listed below.
- **Scope.** Only `LoginPage.tsx` and `RegisterPage.tsx` use `.auth-google-btn`; `.auth-secondary-btn` is shared with the consent page, and the design keeps it. Every acceptance criterion maps to a task.

### Verdict: REFUTE

The approach is sound. Three corrections to the artifacts are needed, all small.

### Change Requests

1. **design.md, "Guideline text relied on": the statement "the page shows no last-updated date" is false.** The page ends with "Last updated 2026-07-07 UTC." (reproduced in two fetches). The ticket makes this record an acceptance criterion. Replace the statement with that date.

2. **design.md D3 and D8: an unacknowledged conflict with a binding DESIGN.md rule.** DESIGN.md lines 436-440 say "a new web face needs matched fallback faces too (HEL-1678)", so the cold-load swap does not reflow the page. D3 adds a web face with `font-display: swap` and falls back to plain `var(--font-sans)`, and D8, which lists the conflicts, does not mention it. Google's rules do not require this departure, so "Google's rules win" does not cover it. With centred content the swap also moves the logo sideways. Either add metric-matched `local()` fallback faces for the button's face (derived as in `scripts/fonts/fallback-metrics.py`), or record a reasoned exception in D8 and DESIGN.md with a measurement of the swap shift. State which, and add it to tasks.md (2.1 or 3.3) with its check.

3. **design.md table and D6: the padding rule is incomplete and D6 departs from it without saying so.** The page also says, as a "Do": "Stick with the Google "G" with fixed padding and size." The table omits this. D6 centres the content in a full-width button, so the space left of the logo is far more than 12px. Add the rule to the table, and state in D6 that 12px is the minimum side padding, the 10px logo-to-text gap is fixed, and why centring is acceptable. Google's own button API documents `logo_alignment: "center"` and a custom `width` up to 400px (https://developers.google.com/identity/gsi/web/reference/js-reference). The e2e check should assert the 20x20 logo, the 10px gap and the 12px minimum; none is in the verification list now.

### Non-blocking notes

- D6: wrapped text needs vertical padding as well as `min-height`, and the logo window needs `flex: none`, or it can shrink with long text.
- D7: limit the hover ring to `:not(:disabled)`, as today's button does.
- D3: keep the licence name records (IDs 0, 13, 14) when subsetting. `pyftsubset` drops 13 and 14 by default, and `OFL.txt` is not itself served.
- Task 3.3: the known literal guard is `theme/elevationTokenGuard.css.test.ts`, which pins exact `box-shadow` and `border-radius` declarations. Naming it would help.
- tasks.md has an empty "Standing Constraints" heading, and workflow-state.md has `CONSTRAINTS: []`, although the driver brief has binding constraints.
