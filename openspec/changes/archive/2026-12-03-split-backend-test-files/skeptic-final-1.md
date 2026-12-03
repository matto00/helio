## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `d8be92f1637f0eefcc1d42acb31ce54d7f321f65` against the live base `a6aaa3a5434628d069f3dea78f8ea367d15b85fa`.
I resolved the base with `resolve-review-base.sh` (exit 0). The spawn-cwd guard printed
`READY ... branch=task/split-backend-test-files/HEL-1972`. The diff is backend test code only, plus comment and
scaladoc pointers, one doc line, the weights file and evidence. There is no UI, so no servers were started.
My raw outputs are in the main checkout's `.concertino/scratch/HEL-1948/skeptic-final-1/`.

### What I verified (with evidence)

1. **No test was dropped, renamed or altered.** I ran both sides fresh myself.
   - **At HEAD:** I moved `test-reports` aside first, then ran `testOnly` on the 44 affected suites. These are the 40
     spec classes from the 12 files plus the four `DraftSave*Race/Deadlock` consumers. Result: exit 0, "Total
     number of tests run: 1358", "Suites: completed 44, aborted 0" and `hel1468-guard failed=0`. The fresh XML has
     1358 testcases and 0 failures.
   - **At the base:** I created a detached worktree at `a6aaa3a54` in scratch and ran the 15 original suites. Result:
     exit 0, 1358 tests, 15 suites.
   - **The two name lists match.** The sorted JUnit testcase full names from base and HEAD are byte-identical
     (`diff` empty). Both have sha256 `50dc3d04...c688`, which also equals the committed
     `evidence/baseline-affected-names.txt`. That means the executor's baseline record is independently reproduced,
     not just self-consistent.
   - **Logs are from this worktree.** Each log names only its own worktree path. The base worktree was then
     removed with `git worktree remove`.
   - **The full run outside the affected set.** I did not re-run the 8-shard full `testFull`. Outside the affected
     set the diff changes only comments, and the evaluator independently re-ran all 8 shards and got the same name
     multiset hash (`83851bcf...`) as the baseline.
2. **Bodies and helpers moved verbatim, and none was copied.** This check is my own and does not rely on the
   evaluator's parser.
   - I took the concatenation of the 12 originals at base (9,867 lines, matching the ticket) and the 12 files plus
     40 added files at HEAD, and built the sorted multiset of trimmed non-blank lines for each side.
   - The raw diff has 78 lines missing from HEAD. Every one is a class header, an import, or a `private` declaration
     whose modifier was widened.
   - I then stripped `private`/`protected[...]`, package/import/class/trait/object headers, brace-only lines and
     comments, and diffed again. **0 lines are missing.** The only 12 added lines are repeated subject headers: 8x
     `"InProcessPipelineEngine" should {`, 3x `"PipelineAnalyzeService.analyze" should {` and 1x
     `"PipelineAnalyzeService.analyzeNodes" should {`. Repeating the subject is design D1's mechanism for keeping
     full names.
   - So every assertion, fixture and helper line exists exactly as often as before. A copied helper would appear as
     an extra line, and none does.
   - The implicit `ExecutionContext` lines are equal in count before and after, so no new implicit was added.
3. **Line counts.** Every added or modified file under the domain, spark and testsupport packages is at most 400
   lines; the largest is `InProcessPipelineEngineConnectorsSpec.scala` at 398 by `wc -l`. Four files are still over
   400, and none of them grew, so CONTRIBUTING.md:24 places them in the backlog:
   - `PipelineStepConfigCodecSpec` 485/485, `PipelineAnalyzeRoutesSpec` 731/731, `PipelineRunServiceSpec`
     2737/2737 and main `PipelineStep.scala` 424/424 (before/after).
   - Each of them carries only a one-line comment rename, which I read.
4. **Lifecycles.**
   - **EmbeddedPostgres:** only `InProcessPipelineEngineConnectorsSpec` (the sole user of `liveSqlConfig`) starts
     it. Its `beforeAll`/`afterAll` is verbatim from the base, including `super.afterAll()`.
   - **HelioRouteTest (C3):** `InProcessPipelineEngineSpecSupport` has the self-type `HelioRouteTest`. Its `ec` is
     still a non-implicit `ExecutionContext.global`, and `engine` still takes RouteTest's implicit executor. All
     nine engine classes mix in `HelioRouteTest`.
   - **Spark:** `SparkJobSubmitterSpec` keeps `BeforeAndAfterAll` and `afterAll { submitter.spark.stop() }`. The
     `submit` block is in its own class, `SparkJobSubmitterSubmitSpec`, where each case builds and stops its own
     submitter. `SparkJobSubmitter.spark` is a `lazy val ... getOrCreate()` (main lines 37-45), so a stopped session
     is recreated on the next access, and both classes passed in my run.
   - **`staticPayloads`:** this per-instance map moved to the `SparkStaticDatasetSupport` trait and is keyed by
     UUID.
5. **Weights file.** `backend/project/test-suite-weights.tsv` has a row for each of the 29 new spec classes and still
   has every kept-name original. It contains no duplicates, and it sorts cleanly under `LC_ALL=C`.
   - Every `domain/spark/testsupport` row resolves to an existing class, except `RestApiConnectorSpec` and
     `SqlConnectorSpec`. Both are pre-existing rows at the base and outside this change.
   - The Spark rows sum to 10.552 + 8.577 = 19.129, which is the original 18.129 plus 1.0, as D6 specifies.
   - The added `#` comment line is ignored by `TestShards.scala:44`.
   - Task 3.6 (refreshing the rows from CI) is correctly still open as a post-PR step.
6. **Parent-epic id.** I looked up the parent epic's id from HEL-1948's title in Linear and searched for it. It has
   **0 hits** in the diff, the four commit messages and every file of the change dir (including the untracked
   `evaluation-1.md`). The branch names HEL-1972 only.
7. **Static gates.** `npm run check:scala-quality` reports "clean (313 soft warning(s))" (exit 0). The new support
   files are soft-budget warnings only.
8. **Pointer edits.** I read all of them. Two examples:
   - `docs/live-draft-preview.md` now points at `ExpressionEvaluatorFunctionsSpec.scala:38-46`, and those lines are
     the `round` tests.
   - The scaladoc pointers in main name the classes that now hold the cited tests.

### Verdict: CONFIRM

### Non-blocking notes
- design.md D4 still describes moving the lock-probe helpers, but the implementation moved the `RaceOrder`/`RaceWriter`/`RaceOutcome` types into `DraftRaceTypes.scala`, which skeptic-design-2 accepted. Reword D4 and the D2 `nodeStep` sentence before archiving so they match the code.
- `InProcessPipelineEngineTreeWalkSpec.scala:15` still calls `InProcessPipelineEngineSpec` "2600+ line", which is stale. Also, six class headers contain a double space in `HelioRouteTest  with`.
- The PR body still needs the before/after line counts, the CI shard times and the HEL-1936 note (AC). Task 3.6 (refreshing the weights from CI) is also still to do.
