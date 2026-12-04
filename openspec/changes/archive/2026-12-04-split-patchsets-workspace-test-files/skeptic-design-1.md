## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed: ticket.md, proposal.md, design.md, tasks.md of `split-patchsets-workspace-test-files`. The worktree HEAD
is 7856c18dc (equal to origin/main, so equal to the stated base). The only change on the branch is the untracked
change dir. I compared the design against the 4c and 4b archives, including their skeptic-design-1/2 and
skeptic-final-1 reports.

### What I verified (with evidence)

1. **File list and line counts.** I ran `wc -l` over every `*.scala` in
   `backend/src/test/scala/com/helio/services/{patchsets,workspace,assistant,sources}`, including subdirectories.
   - Exactly the 16 listed files are over 400 lines, with the ticket's counts (409 ... 1,346).
   - They sum to 10,309.
   - No other file in those packages or their subdirectories is over 400.
2. **Shape table, checked against each file at the base.** I found the first `should`/`when` line, counted top-level
   blocks, `in {` tests, `EmbeddedPostgres`, `cleanDb`/`TRUNCATE` and the mixins. Every preamble figure matches
   exactly: 101, 197, 360, 204, 34, 218, 110, 162, 134, 309, 134, 270, 160, 183, 296, 217.
   - DataSourceServiceSpec has 19 top-level blocks and WorkspaceContextServiceSpec has 20.
   - PatchSetApplyServiceSpec and PatchSetPreviewServiceSpec each have exactly one top-level block. PatchSetApply has
     about 50 `in {` tests and PatchSetPreviewWriteParity has 4.
   - The DB column is correct:
     - Own EmbeddedPostgres: ConnectorCompletion, WriteParity, Search, Refinement, FormAndConversation (plus
       TempDirectorySupport), Teardown, SourceService, PatchSetPreview, DataSource, WorkspaceContext and PatchSetApply
       (plus JsonProtocols and TempDirectorySupport).
     - No database: ComputeColumnStats, ApplyBudget and AssistantToolExecutorSpec. AssistantToolExecutorSpec's own
       scaladoc says "zero real database". It extends only AnyWordSpec with Matchers and uses mocked repos, with no
       Postgres, Hikari or Flyway references.
     - The two LaterWork originals extend `testsupport.AssistantStandingsFixture` (271 lines). That fixture starts
       EmbeddedPostgres in its `beforeAll` (`:89-90`). Each original overrides `beforeAll`/`afterAll` to add its own
       pools and services.
   - The `cleanDb()` claim is correct. `SourceServiceSpec:83-85` and `DataSourceServiceSpec:170-172` truncate only
     `data_sources RESTART IDENTITY CASCADE`. The other `TRUNCATE` hits in the patchsets and Teardown files are
     `GRANT ... TRUNCATE` statements, not cleaning, so "no cleaning" holds.
3. **Class-count and CI-headroom reasoning.** I subtracted each preamble from its line count.
   - The tests of the eight originals planned as one class fit in one class with room to spare once the preamble
     moves out. The largest test portion is Search at about 210 lines.
   - SourceServiceSpec (about 492 lines of tests) and PatchSetPreviewServiceSpec (about 480) each need 2 classes.
   - DataSourceServiceSpec (about 921) needs 3 classes. WorkspaceContextServiceSpec (about 953) needs 3 or 4.
     PatchSetApplyServiceSpec (about 1,129) needs 3 (about 376 lines each, tight) or 4.
   - That is 8 to 10 extra DB starts, matching D2.
   - The 4c leg times quoted in the design (307/509/440/492 s, run 47276936779) match 4c skeptic-final-1 item 7.
4. **D4 feasibility.** I took the largest gap between consecutive test or block starts as an upper bound on test body
   size: 62 lines (PatchSetApply), 61 (PatchSetPreview), 49 (WorkspaceContext), 46 (AssistantToolExecutor). No test
   body comes near 400 lines, so "none expected" holds. I found no loop-registered tests in the three largest DB
   files.
5. **Pre-empted precedent REFUTEs.**
   - 4b design CR1 (DB-row order) is addressed by D3's per-test row rule and record.
   - 4b CR2 (setup term dropped from the refresh) is addressed by D6, which applies the setup term to the refresh.
   - 4b CR3 (oversized body) is addressed by D4.
   - 4c design CR1 (D2 contradicting D3) is addressed: D2 explicitly lets a support file serve a single class, says
     how that meets the behaviour-group AC, and gives a per-original class count.
   - 4c design CR2 (wrong test counts) cannot recur: the design states no per-file test counts, and its block counts
     are correct.
   - 4c final CR1-2 (stale JUnit) is addressed by D6's per-shard attempt window, its one-fresh-report-per-suite check
     and the evaluator recomputing every row.
   - 4c final CR3 (PR body) is addressed by D6/D8 and tasks 4.2-4.3.
6. **Weights rows.** All 16 suites have a row in `backend/project/test-suite-weights.tsv` (e.g. WorkspaceContextServiceSpec
   20.239, PatchSetApplyServiceSpec 6.893). The header already records the 4a/4b/4c refresh convention that D6
   follows.
7. **HEL-1961 claim.** Local branch `bug/bound-default-rest-read-heap/HEL-1961` is at 83556e0d2, its live worktree
   HEAD, and the commit the design cites. Its merge-base with the base is 4e53a8b37.
   - `git diff --name-only 7856c18dc...<branch>` contains none of the 16 files and not AssistantStandingsFixture
     (grep: "no overlap").
   - It does touch `services/sources/RowCapReadPathsSpec.scala` (114 lines on the branch), `testsupport/PagingRunHarness.scala`
     and `test-suite-weights.tsv` (+5 rows). The claim is correct.
   - It also changes main code the 4d specs exercise (`SourceService.scala`, `RestApiConnectorDriver.scala`). The
     public signature changes I found add only defaulted parameters (`caller: Option[UserId] = None`), so moved test
     code keeps compiling. That is a merge-time, not a design-time, concern.
8. **Name-pinned references.** I ran `git grep -lw` on all 16 names, excluding the archive.
   - Hits are the weights file and scaladoc/comment pointers in test files.
   - Main-code comments: `RefinementEditShape.scala`, `WorkspaceContextComputations.scala`,
     `WorkspaceContextService.scala`.
   - `openspec/specs/workspace-resource-search/spec.md`.
   - Prose in `backend/build.sbt:126` and `MISTAKES.md:222`, both ConnectorCompletionServiceSpec, which keeps its
     name as one class.
   - No hit is a functional pin: no `testOnly` filter or guard allowlist by name. D7's whole-repo `git grep -w` covers
     all of them.
9. **Ticket-id hygiene.** The planning artifacts name only HEL-1975, 1948, 1907, 1926, 1936, 1961, 1973 and 1974.
   None is the parent cleanup epic.
10. **4c scripts exist** at `/home/matt/Development/helio/.concertino/runs/HEL-1974/evidence/scratch/`, as D5
    references.

### Verdict: CONFIRM

The design is grounded: every factual claim I checked against the base tree is correct. Its rules are the 4c rules
that passed both a design gate and a final gate, and it closes each refute those gates raised. The tasks cover every
AC, including line counts, the name and outcome multisets, weights plus shard timings plus HEL-1936, support helpers,
the per-class DB lifecycle, pointers, titles, PR title and body, and the no-other-issue rule. I found no placeholders,
contradictions or scope drift.

### Non-blocking notes

- **HEL-1961 CI-time interaction.** HEL-1961 adds about 52 s of weighted suites: DefaultReadHeapSpec 16, DefaultReadRunLimitsSpec 14,
  DefaultReadLeakSpec 10, DefaultReadDriverSpec 9, DefaultReadPoolsSpec 3. That is on top of 4d's 8 to 10 extra DB
  starts, against leg 2's 51 s of headroom. LPT spreads both, so roughly 12-15 s per leg each. It is still worth a
  line in Risks: whichever lane merges second should check its own leg times against 560 s. D3's acceptance signal
  already measures this on the PR's own CI.
- **Duplication the base already has.** The two LaterWork originals share about 90 near-identical preamble lines
  (pool and service wiring, `refusalOf`, `append`; diff of `PatchSetUndoDatasetLaterWorkSpec:44-161` vs
  `PatchSetUndoInlineDatasetLaterWorkSpec:46-196` shows only 59 differing lines). D2 limits a support trait to classes
  from the same original, so if both preambles move out, two near-parallel support traits result. That is pre-existing
  duplication, not new copying. The C2/D2 evidence should say so, so the final gate does not read it as "a helper
  duplicated into two files". The simplest route avoids the question entirely: move only enough helpers to get each
  file under 400. Inline needs 11 lines and Dataset needs 55.
- **Missing mixins in the table.** The shape table omits `JsonProtocols`/`TempDirectorySupport` on
  PatchSetPreviewWriteParitySpec, `JsonProtocols` on ComputeColumnStats and `WorkspaceContextProtocol` on ApplyBudget.
  D3's "move with every class that needs them" covers them; the executor should carry them over.
- **"Keep together" could exceed 400 lines.** If D3's "where it cannot show that, the tests stay together" ever
  produced a group over 400 lines, that would conflict with the line-limit AC. The 4c design has the same wording and
  it did not happen there. If it happens here, the executor should escalate rather than pick a side.
- **PatchSetApplyServiceSpec is tight at 3 classes.** Three classes average about 376 lines plus headers. If that
  needs a 4th, it is within D2's stated "three or four".
