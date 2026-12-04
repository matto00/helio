## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `c904eb9fc9e5b5083f1e3ba2f4d56bbd8f6ef4bd`. The base was resolved live with `resolve-review-base.sh` as `7856c18dc08e7f5d24d40a41f33d7b96ba38f630`, which equals `merge-base HEAD origin/main`. The spawn-cwd guard returned READY. My scripts and downloaded artifacts are in the main checkout's `.concertino/scratch/HEL-1975/skeptic-final/` (`vb.py`, `junit.py`, `w.py`, `run-*.json`, `art-<run>/shard-N`). There is no UI change, so no servers were started.

### What I verified (with evidence)

1. **The code is verbatim (independent multiset check).**
   - Method: for the 16 originals at base and the 44 resulting files at HEAD (16 kept originals, 12 new classes, 16 support traits), I compared the multiset of trimmed lines. I dropped package/import lines, blank lines and brace-only lines, and treated `private`/`protected` as the same.
   - Every base line is still present, except the 16 class headers.
   - Lines that exist only after the split are of three kinds:
     - class and trait headers;
     - HEL-1975 doc comments;
     - repeated subject lines: `"PatchSetApplyService.apply" should {` x3, `"PatchSetPreviewService.preview" should {` x1 and `"computeColumnStats" should {` x1. These are reopened blocks with the same subject, so the full test names do not change.
   - Not one assertion, body, fixture or title line was added or lost.

2. **D5.5 CI JUnit comparison.** I downloaded `backend-junit-reports-shard-0..3` for three runs and counted only reports whose suite `timestamp` falls inside that shard's own job window.
   - Base-tree run: **47295364614**, the main push CI run whose head is exactly `7856c18dc` (attempt 1, success). It has 935 fresh suites and 11,727 tests, all ok. It also has 2,553 stale restored reports, which I excluded.
   - PR run **47314588915** (head `a6fda59f9`): 947 fresh suites (935 + 12 new) and 11,727 tests, all ok.
   - PR run **47322733804** (head `c904eb9fc`, attempt 1): 947 fresh suites and 11,727 tests, all ok. It finished `completed success` at 11:33Z, with every job green, e2e and frontend included.
   - No fresh suite has a duplicate report in any of the three runs.
   - The multiset of full test names, and of (name, outcome), is **identical** between the base run and each PR run: 0 removed, 0 added. The JUnit `name` field carries the full `<subject> should <title>`; I checked this on `PatchSetApplyServicePipelineStepSpec`.

3. **Weights (C5): all 28 rows recomputed from run 47314588915.**
   - For each suite I took the one fresh report: JUnit `time`, report timestamp and shard.
   - For all 28 rows, `.tsv` value minus JUnit time equals max(1.0, setup from `per-class-setup-times.txt`). Every term is at least 1.0. Examples:
     - `WorkspaceSearchServiceSpec`: setup 0.8, so the term is 1.0.
     - `AssistantToolExecutorGateSpec`: setup 0.0, so the term is 1.0.
     - `PatchSetPreviewWriteParitySpec`: 7.373 + 3.7 = 11.073.
   - Every refreshed value appears on its suite's line in `ci-weights-refresh.txt`. Result: 0 bad.
   - `git diff -U0` of the `.tsv` touches exactly 28 distinct suite names, plus one `#` header line naming run 47314588915 and the formula.

4. **Leg times for the latest head run 47322733804.** These are the "Compile and test" step times from the jobs API, against the 560 s signal:

   | Leg | Start | End | Duration |
   |---|---|---|---|
   | 0 | 11:11:09 | 11:17:23 | **374 s** |
   | 1 | 11:10:59 | 11:18:50 | **471 s** |
   | 2 | 11:11:01 | 11:17:18 | **377 s** |
   | 3 | 11:11:57 | 11:17:47 | **350 s** |

   All four legs are at or under 560 s; the worst has 89 s of headroom. The committed `ci-weights-refresh.txt` correctly gives the leg times of run 47314588915, labelled as that run (532/428/442/333). Those figures are true as stated.

5. **Structure.**
   - **Per-class DB lifecycle.** Every DB-backed support trait is a `trait`, never an `object`, so its EmbeddedPostgres state belongs to each class instance. Each one starts `VerifiedEmbeddedPostgres` in its own `beforeAll` and closes it in `afterAll`. The two LaterWork traits extend `AssistantStandingsFixture` and call `super.beforeAll()`.
   - **Linearization.** Each class mixes its Support trait last. Support's `beforeAll`/`afterAll` is therefore the most-derived override and its `super` reaches `TempDirectorySupport`/`HelioRouteTest`, the same chain as the original class body.
   - **C4 record (`c4-fresh-db-record.txt`).** It covers every multi-class DB original. I spot-checked the riskiest claims against the base blob of `WorkspaceContextServiceSpec`:
     - The 4.1 to 4.2 owner-scoping pair stays together in the first class.
     - `connectors should have length 1` (base :1044) comes from the only userA connector create (:1031).
     - `respB.joinHints shouldBe empty` (:1009) is still non-vacuous: the test writes its own userA/userB `order_id` types.
     - All 64 `DataSourceServiceSpec` tests start with `cleanDb()`. That is claimed and consistent with the record.
   - **Implicit deviation.** `split-method.txt` names it: the `mat`-carrying support traits `extends HelioRouteTest with BeforeAndAfterAll`, so `mat` still wins over `RouteTest.materializer`, as it did in the original class. It is applied for uniformity to 7 traits; WorkspaceSearch and Refinement keep the self-type. The verbatim check shows no implicit re-declaration was added. `RouteTestBaseGuardSpec` passed in CI.
   - **Name pointers.**
     - Every edit outside the 16 originals is a comment-only one-word swap, and none adds a line. Three of the touched files (`AuditMutationInstrumentationSpec` 1229, `PipelineAnalyzeProposalRoutesSpec` 705, `DataSourceRoutesSpec` 2870) were already over 400 at base, with identical line counts before and after; they belong to other waves' scope.
     - I re-checked the remaining hits for the old names. Each "LEFT" entry in `name-references.txt` is accurate; for example, the 'double' test is still in `DataSourceServiceSpec:319`. The title-embedded `PatchSetApplyServiceSpec` in `ConditionalFormatsWriteSpec:113` is correctly left alone, because titles must not change.
     - No script or workflow pins these names; I grepped `.github` and `scripts`.
   - **Files touched outside `backend/src/test`:** `backend/project/test-suite-weights.tsv`, `backend/src/main/.../RefinementEditShape.scala` (a one-word comment swap only) and the change dir. No Flyway migration was edited.
   - **File lengths.** Every `.scala` file this diff touches in the four packages is at or under 400 lines; the largest is `RefinementEditShapeSpec` at 394. All 47 counts in `line-counts-after.txt` match HEAD.

6. **The epic id (read from Linear as HEL-1948's parent; deliberately not written here).**
   - It has 0 hits in the added lines of `git diff 7856c18dc...HEAD`, in the commit messages and in the branch name.
   - It has 0 hits in the change dir, including the untracked evaluation reports.
   - It has 0 hits in the PR #1361 title and body. The body names only HEL-1975 ("Closes") and HEL-1948 ("Part of"), and has no claude.ai/session link.

7. **ACs traced.**
   - Re-measure, before/after counts: `line-counts-before/after.txt`.
   - Names and (name, outcome) unchanged: local shards (evaluator) plus my CI JUnit comparison.
   - Weights: item 3.
   - Shared fixtures in support traits, not copied: the multiset shows no duplicated line beyond the base.
   - DB lifecycle per class: item 5.
   - Pointers: item 5.
   - At or under 400 lines: item 5.
   - CI green: run 47322733804.
   - Titles byte-identical: item 2.
   - PR title/body: item 6.

### Verdict: CONFIRM

### Non-blocking notes
- At Delivery the PR body should report the leg times of whichever run covers the final squashed head. Those are 374/471/377/350 s for run 47322733804 if the tree is unchanged.
- Two verbatim-moved comments now point at a class name whose helper has moved to a support trait: `PatchSetPreviewServiceSupport:224` ("See `PatchSetApplyServiceSpec`'s identical helper") and `WorkspaceSearchServiceSupport:152/178`. The named classes still exist and the code is verbatim, so these are cosmetic.
- The C4 record says the SchemaValidity tests' whole-response schema validation now covers fewer incidental userA rows. That is disclosed and acceptable.
