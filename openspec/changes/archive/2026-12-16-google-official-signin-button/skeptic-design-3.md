## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD 5743ea1848e2ac52683f5492f1da7d14f9f601a8 (change directory untracked).

### What I verified (with evidence)

**Round 1 change requests**
1. Page date: resolved. The design records "Last updated 2026-07-07 UTC."; a fresh fetch shows the same text.
2. Matched fallback face: resolved. It is in D3, task 2.1 and the verification list (blocked-font check). The check is achievable: applying the `fallback-metrics.py` average-advance method to Google Sans (wght 500, opsz 17, GRAD 0) and Liberation Sans gives a size-adjust of 106.81%. "Continue with Google" is then 142.66px in the web face and 142.98px in the fallback, so the centred logo moves about 0.16px (limit 1px). This is computed from advance widths, not measured in a browser.
3. Padding rule: resolved. The "fixed padding and size" rule is in the table, D6 explains centring, and the e2e list asserts the 20x20 logo, the 10px gap and the 12px minimum.

**Design facts, re-derived**
- The sha256 of the zip, both PNGs, `OFL.txt` and `GoogleSans.ttf` equal design.md.
- Both PNGs are 160x160. A scan of the area around the 20x20 window found no logo pixel outside it. Fills are `#FFFFFF` and `#131314`; strokes are `#747775` and `#8E918F`.
- The guideline quotations in the table are on the page, including the dark, light and neutral logo captions that support the dark style.
- "Sign in with Google" measures 126.69px, as D3 says. The `opsz` minimum is 17. Name records 0, 13 and 14 are the licence records, and the copyright line reserves no font name.
- The HEL-1859 policy has `font-src 'self' https://fonts.gstatic.com` with no `data:`, as D4 says.
- In `frontend/src`, only `LoginPage.tsx` and `RegisterPage.tsx` render a Google sign-in button. `.auth-secondary-btn` is kept.
- `--control-lg` is 40px with a single definition, so the button and the submit button stay level.
- `elevationTokenGuard` takes exact per-declaration pins, as D8 plans. The font-family guard in `tokenAuditSweep` covers only listed files, none of them in auth. `check-tokens` checks only that `var()` names resolve.
- The service-worker precache pattern includes png and woff2, as the proposal says.

**Coverage**
- Every acceptance criterion maps to a task. I found no placeholder, contradiction or scope drift. No API or schema contract is affected.

**Relied on from round 1, not re-checked:** Vite's `?no-inline` support, the 4px corner in the bundle SVG, and Google's button API page (`logo_alignment`, `width`).

### Verdict: CONFIRM

### Non-blocking notes
- D3: derive the fallback from the pinned instance (wght 500, opsz 17), not the variable file's default (wght 400, opsz 18), and record that in `SOURCE.md`.
- D3: the existing faces also have a DejaVu fallback. An Arial-family face alone is adequate here because the stack continues to `var(--font-sans)`, but `SOURCE.md` should say it was a choice.
- D8: use the existing tokens where they equal Google's values (`--text-sm` is 14px, `--weight-medium` is 500), so the exception covers only real conflicts.
- The blocked-font e2e check passes trivially if the machine has no Arial-family font and both runs use another face. Assert which face rendered in each run.
