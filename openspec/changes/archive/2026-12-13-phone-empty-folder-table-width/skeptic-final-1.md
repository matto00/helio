## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD e1d4946613e4875b6ff13a58cb82ce9536f99164 against BASE 638c31ad53c91c175bb1dab7ee04d56fbe663c07
(resolved live by `resolve-review-base.sh`, main/origin). Merged main (HEL-2105) touches no `frontend/` file
(`git diff --name-only cc0759b53 638c31ad5 | grep -c frontend` = 0).

### What I verified (with evidence)
- **Diff.** Production change is comments only: one comment line in `SourceListTable.tsx:140`, an extended comment in
  `SourceListTable.css:25-28`. Guards: a renamed and extended jest case (`SourceListTable.folders.test.tsx:95-101`) and
  a new e2e spec `e2e/hel2106-empty-folder-width.spec.ts` (77 lines). Spec delta adds one requirement to
  `resource-folders`. No scope drift.
- **AC1 (empty folders laid out like no folders, unless the design says why not).** design.md D1 takes the allowed
  branch and says why: the empty folder header is real UI and pinned, and removing the rule would not give the
  no-folder geometry anyway (rows keep "Move to"). I checked this against the running app, not the probe file:
  - Mutation applied (D3: `--foldered` only when a source is filed) at 390 px: table 342 px, scrollLeft max 79. At
    scroll end the "Empty one" header has scrolled off and the name is clipped ("one"), the rows overflow past the
    header band, "2 seconds ago" wraps over three lines and rows grow taller. Screenshots:
    `.concertino/runs/HEL-2106/evidence/openspec/changes/phone-empty-folder-table-width/skeptic-final-mutated-light-end.png`,
    `...-mutated-dark-end.png`.
  - HEAD: table 840 px, scroll range 498, header "Empty one" and its actions stay pinned at both scroll ends, rows
    one line high. Light and dark parity hold. `...-head-light-end.png`, `...-head-dark-start.png`,
    `...-head-dark-end.png`.
  - The mutated layout is visibly broken, so D1 is a sound design call, not a rationalisation. No console errors in
    either run.
- **AC2 (red first).** D1 keeps shipped behaviour, so the only possible red is a mutation red. I reproduced it myself
  with the exact D3 mutation (applied with `git apply`, reverted with `git apply -R`; `git status` then showed only the
  evaluator's untracked `evaluation-2.md`):
  - jest `SourceListTable.folders`: 1 failed, 5 passed (the HEL-2106 case, class `source-list-table` received).
  - e2e `hel2106-empty-folder-width`: 2 failed (375 and 390 px). Name x 62 -> -20 / -17 against scroller left 24,
    trigger 315 -> 233 / 330 -> 251, table 327 / 342 < 840. This matches `red-e2e.txt` line for line.
  - The pinned-header assertions fail as well as the width assertion, which is what D1 depends on.
- **AC2 (geometry kept).** At HEAD, `hel2106-empty-folder-width` + `hel2078-overview-widths` full files: 14 passed,
  twice in a row (2 workers, lane DB). `:162 "each table keeps its base geometry"` passed at 375 and 390 px both times.
  It asserts that each no-folder table is as wide as its scroller. The 390 px foldered-with-items sources table
  measures sw=840 with the trigger pinned at 330 at both ends.
- **Jest at HEAD:** `--testPathPatterns=SourceListTable`: 4 suites, 25 tests passed.
- **Evaluator claims.** Lint, typecheck, format and full jest are pasted as exit 0 in evaluation-2.md. Nothing in
  this round changes runtime code, so I relied on them and re-ran only the targeted jest and e2e.
- **Design standard.** No style, token or component change, so DESIGN.md compliance is unchanged. The existing
  foldered layout matches its sibling (the pipelines and connectors tables also scroll at phone width).

### Verdict: CONFIRM

### Non-blocking notes
- The jest "guard" is mostly the pre-existing case renamed. The old case already rendered folders with nothing filed
  (`renderHarness([])`), so it would have caught the mutation too; cycle 1's red showed this ("the pre-existing case
  and the new duplicate"). The design skeptic's note that the existing foldered case "passes under the D3 mutation"
  was wrong. This is harmless: the e2e spec is the guard that matters.
- `expect(scroller.right).toBeGreaterThan(scroller.left)` in the e2e spec proves nothing (the evaluator noted this too).
- Test residue in the lane DB (helio_hel2106) from my screenshot script: users
  `hel2106-skeptic-mutated-1797167796329@example.com` and `hel2106-skeptic-head-1797167809490@example.com`, each with 2
  sources and 1 folder. The lane DB only.

### Follow-up candidates (not filed)
- None.
