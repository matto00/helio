## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed `e8eee2e14035fba25469f4e2297add5a35793f45` against base `5743ea1848e2ac52683f5492f1da7d14f9f601a8` (origin/main has not moved).

The product code is correct and passes every check. The one blocking issue is the committed red-run evidence file.

### Phase 1: Spec Review — FAIL
Issues:
- **`red-run-old-button.txt` is a condensed summary labelled as raw output.** The driver brief (constraint C1, owner triage 2026-12-14) requires "the raw runner output of the red run (verbatim stdout saved with Write), not a condensed summary". Task 1.1 is ticked as "save the raw runner output".
  - Its header says "nothing else is filtered. Raw stdout follows."
  - The body then replaces output with hand-written lines: `(same accessible-roles listing as above ...)`, `(RegisterPage: Name ...)`, `each: ENOENT ...`.
  - The Playwright section ends with "(tests 12-17 ... failed the same way)" and a hand-copied single error from a different, `--reporter=line`, run.
  - A note lower down admits the jest abbreviations, so this is not concealment. The header is still false and the rule is not met.
  - The Playwright red run also used an earlier version of the spec (test 10 is titled "moves by at most 1px"), not the one being shipped.

Everything else in Phase 1 passes:
- Guidelines: I fetched Google's page again. Every fill, stroke, text colour, font, wording and logo quote in design.md that the page carries as text matches, as does "Last updated 2026-07-07 UTC". The padding numbers are image alt text and I did not confirm them separately.
- Logo: I downloaded Google's zip again (sha256 `ba884069...`). The light and dark PNGs extracted from the lane's identical copy match the repo files byte for byte (`2bc2ae8e...`, `0da0f2b6...`) and design.md.
- Font: rebuilding with the recorded inputs gives the same tables except the `head` timestamp, and the same fallback numbers. `OFL.txt` matches its recorded hash.
- One shared component is used on both pages. No other screen offers Google sign-in. No existing test file is changed.
- The 2px blocked-font shift is recorded in design.md D3 and SOURCE.md, and the e2e bound of 2px passes. Accepted as the known deviation.

### Phase 2: Code Review — PASS
Gates run by me in the worktree:
- lint, format:check, typecheck, check:tokens: clean.
- `npm test`: root 134 suites / 1377 tests, frontend 1254 suites / 12796 tests, all passed.
- Production build: passed. The font is emitted as a `.woff2` file, both logos as PNG files, and no `data:font` appears in the built CSS.

Issues: none.
- `useGoogleSignIn` is untouched, so the start request, legacy fallback, return path and pending state are unchanged.
- The token-guard pins are exact (one file, one declaration each). The DESIGN.md exception is limited to this button.
- All new files are under 250 lines, and no file grows past 400.
- Mutation evidence: I did not re-run the mutations. I read each against its test, and each reported failure follows from the assertion it names. The file states that its output was filtered.

### Phase 3: UI Review — PASS
- `e2e/hel2161-google-signin-button.spec.ts`: 17 of 17 passed (both pages, 390 and 1280 px, light and dark, blocked font, strict policy, focus ring, pending, zoom, long text).
- In the running app on port 7593, light and dark values are exact. The button is as wide as the submit button (276px at 390). Hover adds only the 1px ring. There is no horizontal overflow.
- Three clicks in quick succession send one start request. The button is then disabled at opacity 0.55 with no hover ring.
- Only console error: the signed-out `401` from `/api/auth/me`, which is expected.
- HEL-1859 policy: `font-src 'self'` and `img-src 'self'` cover the built asset URLs. The executor's one-off run under the full policy is consistent with that.
- Neighbouring specs (hel1757, hel1715, hel813): 48 of 49 passed. The failure was hel813 "768px [mono] surface 1", which found no candidates in the signed-in shell. It passed 3 of 3 on repeat (6 of 6 with the sans variant) and this diff does not touch that surface.

### Overall: FAIL

### Change Requests
1. Replace `openspec/changes/google-official-signin-button/red-run-old-button.txt` with verbatim output.
   - Run the current versions of the three `GoogleSignInButton*.test.*` files and `e2e/hel2161-google-signin-button.spec.ts` against the old button (the pages and `auth.css` from `5743ea184`, without the new component, stylesheet and assets). Then restore the files, or use a detached worktree.
   - Save the complete stdout of each run with the Write tool: no pipes, no "same as above" lines, no output merged from another run. If `DEBUG_PRINT_LIMIT=0` is used, keep the line that says so.
   - Keep the header accurate, and say that the run was repeated after implementation against the old code.
   - No product code change is needed.

### Non-blocking Suggestions
- The archive path is hardcoded as `2026-12-16-...` in DESIGN.md, `GoogleSignInButton.css` and `SOURCE.md`. If the change is archived on another date, update all three.
- The committed `.woff2` sha256 cannot be reproduced exactly, because fontTools rewrites the `head` timestamp. A sentence in SOURCE.md would save the next person a false alarm.
- At 195 CSS px (200% of 390) the label breaks inside words ("Con / tinu / e"). Nothing is clipped, as the spec requires, and the width is below the 320px reflow target. The page heading already overflows its card at that width.

### Follow-ups
None worth a ticket.
