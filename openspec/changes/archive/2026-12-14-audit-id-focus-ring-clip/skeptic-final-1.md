## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `6b4d06cf7863fc58619cc27a2045d2475d6140a4` (red `364f3c8ef`, fix `45d3ebf67`, merge of origin/main
`8480421cd`). The review base was resolved live by `resolve-review-base.sh` as `8480421cd8fd8b3eb9081feb36b15d609da053ae`.
The cwd guard printed `READY`.

### What I verified (with evidence)

- **Diff scope.** `git diff BASE...HEAD` changes `AuditEventTable.tsx` (the onFocus
  `scrollIntoView?.({block:"nearest",inline:"nearest"})`), `AuditEventTable.css` (`scroll-margin: var(--space-2)` on
  the id, and `scroll-padding-top` on the scroll box), `AuditEventTable.test.tsx` (2 tests), the new e2e spec
  (319 lines, under the ~400 limit), DESIGN.md (one sentence) and the change dir. `git diff 45d3ebf67 6b4d06cf7` on the
  audit files, the spec, DESIGN.md, SortableTh.css and the theme is empty, so the merge did not touch the reviewed code.
- **Red before fix.** `364f3c8ef` (parent `58394794f`) adds only the spec and the artifacts, with no product code.
  `git diff 364f3c8ef 45d3ebf67 -- e2e` is empty, so the guard that went red is the guard that ships.
  - I reproduced the red myself in the running app (dark, 390x844), with no second server pair. I stubbed
    `Element.prototype.scrollIntoView` to a no-op, which is the unfixed JS, and pressed Tab 8 times from the scroll
    box to the actor token id. The box stopped at scrollLeft 115 and the ring's right edge was clipped by
    **81.296875 px**. That matches `red-run-light.txt`/`red-run-dark.txt` exactly.
  - With the stub restored, the same real Tab path ended at scrollLeft 200 with the ring 3.70 px inside.
  - So the handler is load-bearing, and the committed red numbers are real. This also covers mutation (a) for the
    horizontal case.
- **AC1, the whole ring is visible at 390 px in both themes, measured in the running app.**
  - Servers came up with `start-servers.sh` on the lane DB `helio_hel2125`, and `assert-phase.sh servers` printed PASS.
  - The e2e spec, run fresh on HEAD with `DEV_PORT=7557 --workers=1 --project=dev`:
    - light: **5 passed (24.4s)**. Token id: scroll 200, clip right −3.70. Long id: all edges inside. Visible id:
      {100,0}→{100,0}. Four-edge Shift+Tab walk over 21 ids: no violations.
    - dark (`HEL2125_THEME=dark`): **5 passed (22.6s)**, with identical numbers.
  - Live Playwright MCP probes:
    - dark, real Tab onto the token id: ring inside. Screenshot
      `/home/matt/Development/helio/.concertino/runs/HEL-2125/evidence/.concertino/scratch/HEL-2125/skeptic-token-dark-390.png`
      shows the full orange ring.
    - light, box scrolled to the bottom, then 8 real Shift+Tabs: the ring top is 8 px below the sticky header, with
      right −4.1 and left −111.9. Screenshot
      `/home/matt/Development/helio/.concertino/runs/HEL-2125/evidence/.concertino/scratch/HEL-2125/skeptic-shifttab-light-390.png`
      shows the ring fully visible under the header.
- **AC2, an e2e check that is red on current code.** Test 1 (actor token id at 390 px) asserts all four ring edges
  against the scroll box's client area and the sticky header, and it is red on base (see above). Every focusable id in
  the table is covered, as the owner ruling requires:
  - the token id, in test 1;
  - the long resource id, in test 2;
  - every resource id plus the token id, in the four-edge Shift+Tab walk (test 4).
- **AC3, desktop layout unchanged.** In my fresh test-5 run at 1280 px, the unfocused and focused geometry (scroll-box
  rect, scrollSize, the five th widths, the four id rects, scroll [0,0], pageScrollY 0) matches `desktop-before.txt`
  number for number, in both themes. A Tab onto the wholly visible id leaves the box at {0,0}.
- **Owner ruling.** The fix is an `onFocus` `scrollIntoView({block:"nearest",inline:"nearest"})` in
  `AuditEventTable.tsx`, plus a token-based `scroll-margin` (`--space-2`). Both are present and match the ruling. The
  `scroll-padding-top` goes beyond the ruling, but the walk shows it is needed: steps 9/14/19/20 had their top edge
  clipped by 4/15/25/21 px without it.
- **Gates, run fresh in WORKTREE_PATH after `npm ci`:**
  - jest `--testPathPatterns=features/audit`: 5 suites, 41 tests passed.
  - jest guard/css/token patterns: 99 suites, 672 tests passed.
  - eslint `--max-warnings=0` on the 3 TS files: exit 0.
  - `npm run typecheck`: exit 0.
  - prettier `--check` on the changed files and DESIGN.md: clean.
- **Visual and design judgment.**
  - The fix reuses the existing `--app-focus-ring` with no new ring styling.
  - Spacing is token-based (`--space-1`, `--space-2`, `--eyebrow-size`).
  - Nothing moves at rest, and light and dark behave identically.
  - The page did not scroll (`scrollY` stayed 0 in every e2e measurement).

### Verdict: CONFIRM

### Non-blocking notes

1. `AuditEventTable.css` `scroll-padding-top` comment, and the `* 1.4` factor. I measured the live header row: the th
   line box is 14 px because of the **14 px lucide sort glyph** (`ICON_SIZE.sm`; `.sortable-th__btn` is 14 px high).
   The mono eyebrow label itself is 13 px (`.sortable-th__label`), and the th `line-height` is `normal`.
   - So `var(--eyebrow-size) * 1.4` is numerically right (14 px) but for a different reason than the comment gives
     ("one line of its mono eyebrow text, the same line the 10px ids measure").
   - A later change to the icon size would not move this value. Test 4 would catch that drift.
   - Correct the comment, or derive the value from the glyph size, when this file is next touched.
2. `red-run-notes.txt` says the runs used `FORCE_COLOR=0`, but the files carry colour sequences, so the note is
   imprecise. It does not affect the evidence, because I reproduced the red independently (81.296875 px).
3. e2e spec line ~316: the message "the box was unscrolled before the Tab" is attached to `m.scroll`, which is the
   post-Tab value. The assertion still proves what it needs to, together with the `hit.before` comparison above it.
4. Mutations (b)-(d) were not re-run on the four-edge walk. I re-ran (a)'s effect live (81.30 px). The walk is a
   superset of the earlier assertions, so the earlier failures still stand.
5. The double-click selection check after a pointer-focus scroll is cited from evaluation-1 and was not re-run by me.
   At 1280 px nothing scrolls, so this matters only at narrow widths.
6. One DESIGN.md line is about 107 characters inside a paragraph wrapped at about 80. Prettier accepts it.

Housekeeping: I created one throwaway user (`hel2125-skeptic-*@example.test`) plus 18 audit rows in the lane DB
`helio_hel2125` only. Audit rows are append-only. Servers were stopped with `stop-servers.sh`, and nothing is listening
on 7557 or 10464.
