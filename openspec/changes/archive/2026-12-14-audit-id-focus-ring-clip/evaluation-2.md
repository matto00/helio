## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `45d3ebf675a6c58d4034fe5372f72248633fc04b` (red `364f3c8ef`, fix `45d3ebf67`). Base is
`58394794ff65c94e9f27d1a00b2aa4add5a346f5`, resolved live by `resolve-review-base.sh`. The cycle-1 commits
`0895711bd`/`43eeffad6` are superseded. `git diff 43eeffad6 HEAD -- frontend` is empty, so the product code is the code
cycle 1 measured. Cycle 2 touches only the spec, the evidence, tasks.md, design.md and the DESIGN.md wording.

### Phase 1: Spec Review — PASS

Each cycle-1 change request, checked:
1. **CR1, raw red evidence from the committed spec: resolved.**
   - `red-run-light.txt` and `red-run-dark.txt` are full runner stdout. They include blank lines, code frames, trace
     attachments, Error Context lines, the expect diff and the summary. The handling notes are kept apart in
     `red-run-notes.txt`.
   - The test lines in the files (184/198/210/236/275) match `git show 364f3c8ef:e2e/hel2125-audit-id-focus-ring.spec.ts`.
   - `git diff 364f3c8ef 45d3ebf67 -- e2e` is empty, so the guard that went red is the guard that ships.
   - The red is committed before the fix.
   - The numbers are internally consistent with my cycle-1 and cycle-2 measurements: the token id is +81.296875 px
     red against −3.70 px fixed.
2. **CR2, four-edge walk: resolved.** Lines 258-262 now loop over left, right, top and bottom, and the false comment is
   gone. The walk is red on base with 24 violations in both raw files: right edge +38.875 px on the fillers, top edge
   4/15/25/21 px, left edge 159.125 px.
3. **CR3, the 1280 px assertion: resolved.** It now compares `m.scroll` (after the Tab) with `hit.before`, plus `{0,0}`.
   The executor reports mutation (e) failing it (scroll `{0,324}`). That is a claim: I did not re-run it, because it
   needs a product edit.
4. **CR4, task 2.3: resolved.** The evidence now says plainly that the executor did not run the double-click check, and
   cites my cycle-1 measurement instead. tasks.md says the same.

The ACs and the owner ruling are met (see Phase 3). The DESIGN.md and design.md wording now match the
`scroll-padding-top` value (header height plus the ring's 4 px reach). All non-retired CONSTRAINTS C1-C9 are honored:
red before fix, no file past ~400 lines (the spec is 319 lines), raw red evidence.

### Phase 2: Code Review — PASS

Gates, run fresh by me on HEAD in WORKTREE_PATH after `cd frontend && nice -n 19 npm ci`:
- `npm run lint`: clean.
- `npm run format:check`: "All matched files use Prettier code style!"
- `npm run typecheck`: clean.
- `npm test`: root 134 suites / 1377 tests passed. Frontend 1215 suites / 12314 tests / 20 snapshots passed.
- `npm --prefix frontend run build`: succeeded.
- There are no backend changes.

The product code is unchanged since the cycle-1 review: minimal typed handler, token-based CSS, meaningful unit tests.
The guard changes are correct and, together with the raw red files and the 1280 px mutation, can now fail.

### Phase 3: UI Review — PASS

Servers: `start-servers.sh` with the lane DB `helio_hel2125` exported in the same command, then `assert-phase.sh
servers` printed PASS. On HEAD:
- `e2e/hel2125-audit-id-focus-ring.spec.ts`, light: 5/5 passed.
  - Token id: `scrollLeft 200`, right clip −3.70 px.
  - Long id: inside.
  - Visible id: `{100,0}` → `{100,0}`.
  - Four-edge Shift+Tab walk: no violations over 21 ids.
  - 1280 px: post-Tab scroll `{0,0}`, ring inside.
- The same spec in dark: 5/5 passed, same numbers.
- My cycle-1 probes (all-edge walk in both themes, token id at 1100 and 768 px, pointer-focus plus double-click
  selection, 1280 px post-Tab offsets) ran on byte-identical product code. They still stand.
- No console errors in any test. Servers stopped with `stop-servers.sh`; nothing is listening on 7557/10464.

As in cycle 1, I did not reproduce the red myself. It needs a second server pair on unfixed code, which constraint C1
rules out. The raw files are consistent with every independent measurement I have.

### Overall: PASS

### Non-blocking Suggestions
- `red-run-notes.txt` says the runs used `FORCE_COLOR=0`, yet the raw files contain ANSI colour sequences (`[2m`, `[31m`)
  in the expect diffs. Playwright colours its diffs regardless. The note could say so, so it does not read as a
  contradiction.
- Mutations (a)-(d) were not re-run on the four-edge walk. The walk's assertion set is a superset of the old one, so
  each mutation's earlier failure still holds; this is acceptable as stated.
- At e2e spec line 316, the message "the box was unscrolled before the Tab" is attached to `m.scroll`, the post-Tab value.
  Together with the line above it, this does prove the before value was `{0,0}`, but naming `hit.before` would read
  more directly.
- The rewrapped DESIGN.md sentence leaves one line at ~107 characters, while the paragraph is otherwise wrapped at about
  80. Prettier accepts it.
