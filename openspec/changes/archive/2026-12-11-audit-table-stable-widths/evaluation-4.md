## Evaluation Report — Cycle 4 (evaluation-4.md)

Reviewed HEAD b277c26b19cf5601952c72609624284b24805fb0. The new commits are:
- 7b21635bf: the hover-against-hovered-row assertion and its red run;
- b277c26b1: Option B, a reserved transparent `border-bottom` that turns `--app-border-strong` on hover, with the text
  moving to `--app-text`. The wash and radius are removed.

### Phase 1: Spec Review — PASS

- evaluation-3 CR1 is resolved through Option B. No exemption was added: `e2e/support/` is untouched in
  `origin/main...HEAD`, the same as in cycle 3.
- `tabIndex={0}` is kept (`AuditEventTable.tsx:38`).
- C1 is honored.
- The acceptance criteria still hold on the final CSS (see Phase 2 and Phase 3).
- tasks.md matches the code.

### Phase 2: Code Review — PASS

**Gates.** All are my own runs in WORKTREE_PATH after `npm ci`, with no pipes.
- lint, format:check, typecheck, check:e2e-types, check:e2e-evidence-paths and check:e2e-user-cleanup are clean.
- Frontend jest: the full suite passed, 1171 suites / 11952 tests. The audit and TokenGuard subset passed, 11 suites /
  68 tests.

**Playwright on the final CSS** (lane DB exported, 7507/10414, 2 workers, one batch at a time):

| Spec(s) | Result | Notes |
| --- | --- | --- |
| `state-surface-contrast-guard-routes-dense` + `focus-presence-guard` | 20 passed | /settings dark and light both pass. pass=8 / fail=5 / advisory=35; the 5 failures are the pre-existing accent-swatch exemptions, with no new one. The id probe is now advisory: a border is a legitimate non-background channel (D4a). |
| hel2075 (light) + hel2047 (both themes) | 6 passed | |
| hel2075 (dark) | 2 passed | |

hel2075 details:
- The new hover probe, at rest and hovered:
  - Light: the border goes from `rgba(0,0,0,0) 1px` to `rgba(33,29,25,0.2) 1px`.
  - Dark: the border goes from `rgba(0,0,0,0) 1px` to `rgba(242,239,233,0.18) 1px`.
  - The id height is 14 px both at rest and hovered.
- At 1280 px, all 11 sort states give widths [147.89, 278.39, 121.80, 87, 234.92], with 0 truncated ids.
- At 390 px: the long id is on 1 line; the scroll box is 864/340; the id is 660/252 before focus and 252/252 when
  focused, with the full `title`.
- No When cells spill in the sans, serif or mono type styles.
- The UUID slack is 36 px.

**The new assertion's red run is a measured failure.**
- Commit 7b21635bf touches only the spec and the red .txt, so it ran on the wash rule.
- The .txt records idBg and rowBg both at `rgb(255,255,255)` (light) and `rgb(35,32,25)` (dark), ratio 1, border none,
  then the assertion error. Those values match my cycle-3 measurement exactly.
- The assertion counts only a drawn border, not a zero-width border's currentColor. That closes the false pass the
  executor reports catching in its first draft.

**Mutations re-run independently on the final CSS** with CSS overrides in a private headless browser, with no code
edits. Probe scripts:
- /home/matt/Development/helio/.concertino/runs/HEL-2075/evidence/.concertino/scratch/HEL-2075/eval4-probe.cjs
- /home/matt/Development/helio/.concertino/runs/HEL-2075/evidence/.concertino/scratch/HEL-2075/eval4-auto-mutation.cjs

Results:
- **Hover border colour forced to `transparent`:** the hovered border equals the resting border in both themes, and the
  ratio stays 1. The new assertion's condition is therefore false, so it goes red.
- **`table-layout: auto`:**
  - Default order: [86,684,79,86,185].
  - Action ascending: [148,278,122,87,235].
  - Action descending and Actor ascending: [86,684,79,86,177].
  - The widths move across sorts, so the widths test goes red. With the override verified active, all states compute
    `tableLayout: "auto"`.
- **`white-space: normal` on the id:** the long id takes 3 lines at 390 px instead of 1, so the 390 px test goes red.

**Other checks:**
- The CSS uses tokens only (`--app-border-strong`, `--app-text`).
- The comment explains why a background would be invisible.
- The `@media (hover: hover)` scope is kept.
- File sizes are fine.

### Phase 3: UI Review — PASS

All checks ran in the running app (7507, lane DB) with a private headless browser. The shared MCP browser was not
used, because it was last seen on another lane's port.

**Hover is visible on a hovered row in both themes.** I composited the drawn underline onto the hovered row background
and measured it:

| Theme | Underline vs hovered row | Text, muted -> full |
| --- | --- | --- |
| light | 1.51:1 | 6.41 -> 16.74:1 |
| dark | 1.71:1 | 6.58 -> 14.16:1 |

The text step is plainly visible. The row-hover vs id-hover screenshots show a clear hairline underline appearing
under the id, plus brighter id text:
- /home/matt/Development/helio/.concertino/runs/HEL-2075/evidence/.concertino/scratch/HEL-2075/eval4-light-row-hover.png
  vs .../eval4-light-id-hover.png
- .../eval4-dark-row-hover.png vs .../eval4-dark-id-hover.png

**It reads as deliberate.** The underline uses DESIGN.md's hover/emphasis border token `--app-border-strong` (§3,
neutral, never accent), and a text step to `--app-text`, like the Ghost and Secondary hover patterns.

**Nothing shifts.** The border is reserved at rest, so the id height is 14 px and the row height 53 px at rest, on
row hover and on id hover, in both themes.

**Other checks:**
- Focus: the `:focus-visible` ring is unchanged (focus-presence-guard passed on /settings in both themes).
- No console errors.
- Widths, no-wrap, scrolling and When fit are re-proven above in both themes.

### Overall: PASS

### Non-blocking Suggestions

These are judgment calls for the skeptic and do not affect the verdict:
- The id span is `display: block`, so the hover underline runs the full column width (about 254 px), past the end of a
  36-character UUID's text. `width: fit-content` / `max-width: 100%` would hug the text, but it would need re-checking
  against the ellipsis and the focus reveal.
- "Created dashboard" wraps to two lines at desktop width with the 17% Action column. This was carried from cycle 3.
- Follow-up candidate, carried from cycle 3: the HEL-866 guard reads the backdrop before forcing hover, so a background
  wash nested in a hover-washed row passes trivially.

### Evaluator housekeeping

- The throwaway user 9010e945-41ee-448c-9e28-10bfc2bd58f9 was deleted by exact id and email (`buildUserDeleteSql`,
  helio_hel2075). Its one directly inserted audit row remains as an orphan, per C1.
- My first cleanup attempt carried a wrong email from a template edit. The script's exact-match guard refused it
  ("0 of 1 recorded users match"), nothing was deleted, and the corrected script then deleted the user.
- Servers were stopped with stop-servers.sh. Nothing was committed or pushed, and no pipes were used on test runs.
