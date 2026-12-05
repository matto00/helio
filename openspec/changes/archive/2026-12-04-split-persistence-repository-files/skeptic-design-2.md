## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD af2a9bbeaa4202f63c9ce7df8748910acccf4d63 (planning artifacts still uncommitted in the worktree).

### What I verified (with evidence)

- **Spawn guard**: `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio branch=task/split-persistence-repositories/HEL-1982`.
- **Round-1 change requests are addressed in the text.**
  - CR1: design Context and D5.2 now use `DbContext`'s real API (`withUserContext`, `withSystemContext`, `withSystemPinnedSession`), and the checker prints base totals.
  - CR2: D1 rules (a)-(c), plus the D5.1 non-member check and the third D5.4 mutation, are present and mirrored in tasks C2.
  - CR3: D2 is now symmetric and names the referencing file. Tasks C3 matches.
- **Line counts**: `wc -l` gives 1545 / 1418 / 912 / 821 / 453 / 407 = 5556, matching the artifacts.
- **Feasibility of "vals stay in class, traits hold only defs"**:
  - The class bodies contain no protected, `private[this]` or `@tailrec` members, and no nested types or objects. All nested types are in companions.
  - There are no non-member statements in any class body. The only 2-space non-def line is `PipelineStepRepository.scala:1542`, the top-level `ReparentRejected` ctor arg.
  - Class-body vals: Step 37-40, 45 (lazy) and 1052. DataSource 36/38/40/44. Run 34-37. Pipeline 22-25/31/36. Output 32. NodeSnapshot 95.
  - The largest single member is `DataSourceRepository.applyMigrationForTest`, about 154 lines. Every file can reach about 350 lines by moving whole members.
- **Widening `ctx`/`ec`/`locks` to `private[pkg] val` against test subclasses**:
  - Subclasses with bodies all live in `com.helio.services.*`, where `private[pipelines]`/`private[sources]` members are inaccessible: LateFinisherSpecBase:74/95/131, Hel1516GranteeDriftPreviewSpec:206/213/219, the FaultyDataSourceRepository specs, RunPathHeapSpec:68, OutputBackfillGrantRecheckSpec:45/56 and others.
  - None of those bodies uses its own `ctx`/`c` constructor parameter, so the params do not become fields and there is no param/field clash.
  - The only anonymous subclass in a widened package is `DataSourceReferenceGuardDeleteSpec.scala:258`. Its body does not reference `ctx`/`ec`.
- **Guards and tests that bind to the six files by path (new finding, not covered by the artifacts)**: `git grep` for the six file names under `scripts`, `backend/src/test`, `frontend`, `.github`:
  - `scripts/check-node-root-encoding.mjs:48-53` (`TARGET_FILES`) scans a hard-coded file list that includes `OutputRepository.scala` and `NodeSnapshotRepository.scala`.
    - Its `KNOWN_EXEMPTIONS` (lines 107-134) are keyed on `file` = `NodeSnapshotRepository.scala` with scopes `overwriteRowsActionRendering`, `listRows` and `nodeFilterFragment`.
    - `scripts/check-node-root-encoding.selftest.mjs:122` asserts "real NodeSnapshotRepository has 3 raw hits", and lines 132-176 mutate the real file text.
    - CI runs both (`.github/workflows/ci.yml:56-57`). `.husky/pre-commit` does not, so a local commit will not catch a break.
    - The guarded predicates sit at `NodeSnapshotRepository.scala:181/183` (overwriteRowsAction), `:234/235` (listRows) and `:258/259` (nodeFilterFragment). Those are exactly the cohesive "Rows" group a natural split would move.
  - `backend/src/test/scala/com/helio/services/sources/RestSourceConstructionSiteSpec.scala:98-102` pins the excluded RestSource rehydration site by file path `.../sources/DataSourceRepository.scala` plus exact text. That text is at `DataSourceRepository.scala:77`, inside `private def rowToDomain` (line 56). The spec asserts `sites.exists(isExcludedRehydrationSite) shouldBe true`.
- **Comment pointers inside test sources**:
  - `WorkspaceContextServiceSpec.scala:127` cites `PipelineStepRepository.scala:747-772` for `executionOrder`. That range is already stale: the member is at :1398.
  - `frontend/src/features/pipelines/state/draftOps.test.ts:64/205/263` cite PipelineStepRepository members by file.
- **Parent-epic id in a to-be-committed artifact**:
  - `grep -c` of the parent epic id over the change dir finds 1 hit, in `ticket.md` (the `.concertino/runs/<epic>/evidence/pending-escalation.md` path in the Agent notes).
  - Archived sibling changes commit `ticket.md` (e.g. `openspec/changes/archive/2026-12-04-split-pipelines-sources-test-files/ticket.md`). Of this change dir, only `workflow-state.md` is git-excluded (`.git/info/exclude:21`).
  - Linear confirms the id in that path is HEL-1982's parent.

### Verdict: REFUTE

The core approach is sound and the round-1 holes are closed. Two path-bound checks, though, couple to exactly the files being split, and the plan does not mention either. Under the plan's own "test sources unchanged" rule (D5.5, proposal Non-goals), the natural split either breaks CI after a green local run, or silently stops a guard from scanning moved code. A third problem: a to-be-committed artifact carries the parent epic id.

### Change Requests

1. **Plan for `scripts/check-node-root-encoding.mjs` and its selftest (design D4/D5.6/D6, tasks 2.1/3.5).**
   - **The failure modes.**
     - If `overwriteRowsAction`, `listRows` or `nodeFilterFragment` leaves `NodeSnapshotRepository.scala`, the guard reports STALE exemptions and the selftest's "3 raw hits" assertion fails. Both happen in CI only, not pre-commit.
     - If any member of `OutputRepository`/`NodeSnapshotRepository` moves into a new trait file, that code silently leaves the guard's `TARGET_FILES`. The guard becomes vacuous for it, which is worse.
   - **Required.** Pick one and record it in design.md:
     - (a) Pin those three members (and every member carrying a `node_step_id`/`nodeStepId` predicate) to stay in their original files.
     - (b) Name an explicit, permitted guard edit: add every new trait file split from those two repositories to `TARGET_FILES`, move the exemption `file` keys, and update the selftest's real-file reads.
   - **Either way:**
     - add `npm run check:node-root-encoding` and `npm run check:node-root-encoding:selftest` to the D5.6 gates and task 3.5;
     - state that a new pipelines trait file split from a `TARGET_FILES` member must itself be in `TARGET_FILES`.
2. **Plan for `RestSourceConstructionSiteSpec` (design D4/D5.5).**
   - The spec pins `rowToDomain`'s `RestSource(...)` construction to the path `.../sources/DataSourceRepository.scala`. Moving `rowToDomain` to a trait file fails the spec, and the only fix is a test edit, which D5.5 forbids.
   - Required: design.md must state that `rowToDomain` (the line at `DataSourceRepository.scala:77`) stays in `DataSourceRepository.scala`.
   - Add a general rule to D4 so the next such guard is caught at planning time: before grouping, run `git grep` for each of the six file paths/names across `scripts/`, `backend/src/test`, `.github/` and `frontend/`. Any path-bound guard or test fixes its members in place. Commit the hit list with the D6 list.
3. **Reconcile D6 pointer updates with "test sources unchanged" (design D5.5/D6, proposal Non-goals).**
   - D6 says to update comment pointers that name the wrong file. Some of those pointers live in test sources: `WorkspaceContextServiceSpec.scala:127`, and `draftOps.test.ts:64/205/263` in frontend tests.
   - D5.5 requires `git diff --stat <base> -- backend/src/test` to be empty.
   - State which wins. Either allow comment-only edits in test files (listed, and excluded from the D5.5 diff by a named exception), or leave test-file pointers untouched and record them in the hit list.
4. **Remove the parent epic id from `ticket.md`** (ticket AC "never names the parent epic"; tasks C7).
   - `ticket.md`'s Agent notes cite `.concertino/runs/<parent-epic-id>/evidence/pending-escalation.md`.
   - `ticket.md` is committed and archived with the change (sibling archives contain it), so this writes the id into the PR's diff.
   - Replace the path with a neutral reference such as "the parent epic's run evidence", and add a task (4.x) to grep the whole branch diff for the id before delivery.

### Non-blocking notes

- D2's widening of `ctx`/`ec` is safe against every current subclass I found, as listed above. A future subclass inside `persistence.pipelines`/`persistence.sources` that captures a same-named constructor param would hit a loud compile-time clash, not a silent one.
- D5.3: mixing in a trait changes the class's JVM interface list and adds forwarder methods. The javap diff should list the trait interfaces as expected additions, which D5.3 already says.
- `scripts/check-scala-quality.mjs` warns, without failing, on files over 250 lines. Expect warnings on the roughly 350-line traits. They are not gate failures.
