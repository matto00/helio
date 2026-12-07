## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed commit: 99da5a13c00076d3f888ab84e2b8a9401b25f437 (base 6cca881e433665e269c8888f3e4681d104ee77ff, resolved live).

### Phase 1: Spec Review — PASS
Issues: none.

- AC1: met. `DashboardPipelineFedFlagSpec` has the case "be false when the creator holds the dashboard editor grant but no grant on the Output's pipeline" (lines 164-168). It asserts flag `false` and panel list `Vector(Some("removed"))`. There is also a viewer-grant case and a positive control (pipeline `editor` grant: `true` / `Vector(None)`). The positive control shows the fixture fails only the pipeline half.
- AC2: met, and I reproduced it myself (see Phase 2).
- Tasks 1.1-2.4 are all done and match the diff. Scope is test-only: `git diff main -- backend/src/main` is empty. No schema or API change, and no statement change, so `DashboardListStatementCountSpec` is untouched and green.
- `workflow-state.md` CONSTRAINTS is `[]`. The driver brief's coordination constraints (no WeightedReadPool, SourceRows* or refinement/assistant gate files) are honored.

### Phase 2: Code Review — FAIL
Issues: one canonical code-quality finding (comment accuracy). Everything else passes.

Gates I ran myself in WORKTREE_PATH (backend-only diff, so no frontend gates apply beyond the hook checks):

- `nice -n 19 sbt -J-Xmx3g "testOnly ...DashboardPipelineFedFlagSpec ...DashboardListStatementCountSpec"` on the unmutated HEAD: 12 run, 12 succeeded.
- The same command again after my mutations were restored: 12 of 12 green. `OutputStandingOps.class` was recompiled at 14:54:04, after the restore at about 14:54:00, so this green run executed the restored code, not a cached class.
- `npm run check:scala-quality`, `npm run check:openspec` and `npm run format:check` all passed. The spec is 200 lines, under the ~400 split threshold, and is not in the size-warning list.

Mutation evidence I re-ran myself (the executor piped sbt output, so its `.txt` files are hand-curated excerpts, not raw logs). Each mutation was written to `OutputStandingOps.scala`, run, then restored with `git checkout --`. Results come from the JUnit report `target/out/.../TEST-com.helio.api.routes.dashboards.DashboardPipelineFedFlagSpec.xml`, which is rewritten on every run:

- **M2 (the ticket's literal hazard):** the pipeline half is dropped only in the `pipelineFedDashboardIds` statement. Result: tests=11, failures=2. The failures are at `DashboardPipelineFedFlagSpec.scala:166` and `:173`, the flag assertions of the no-grant and viewer-grant cases. The positive control and all 8 earlier cases stayed green. This matches the executor's `evidence-m2-red.txt` line for line, so its curated evidence is accurate in content.
- **M3 (evaluator-added):** the pipeline half is dropped only in `liveOutputIds`, the panel list's `outputAccess` statement, and the flag statement is left intact. Result: tests=11, failures=2, at `:167` and `:174`, with `Vector(None) was not equal to Vector(Some("removed"))`. This answers the open question: the panel-list parity assertion is guarded on its own. Under M1 it is never reached only because the flag assertion fails first. Under M3 the flag passes and the `outputAccess` assertion goes red.
- I did not re-run M1. It is the union of M2 and M3, and both halves are now independently red-proven.

Other checks:

- **Executor claim "EmbeddedPostgres, so the lane DB was unnecessary":** verified. `TwoUserRlsApiFixture` (`backend/src/test/scala/com/helio/testsupport/TwoUserRlsApiFixture.scala:51`) starts `VerifiedEmbeddedPostgres`. The spec never touches `helio_hel2014`. My runs exported the lane `DATABASE_URL` anyway, per C14.
- **Executor claim about the backgrounded commit hook:** no process has its cwd under the HEL-2014 worktree (checked by scanning `/proc/*/cwd`). The only JVMs running are PIDs 3619910 and 3620289, both with cwd `/home/matt/Development/helio/.concertino/scratch/HEL-2001/eval-c2/backend`, which belongs to another lane and was not touched. No stray process from this lane remains.
- **Fixture:** `seedOutputOnPipeline` (lines 36-43) uses the same column list and NULL `node_step_id` / `root_id = pipelineId` shape as `OutputHistoryFixtures.seedPipelineWithOutput`. It seeds on `privilegedDb`, so RLS does not interfere, and `reset()` truncates `pipelines` CASCADE, so cleanup is covered. The cases list as A (the dashboard owner), so the dashboard half passes for B's Output through B's dashboard `editor` grant. The design is sound.
- DRY, readability, type safety, security and error handling: nothing to flag in a test-only diff. There is no dead code and nothing over-engineered.

**Finding (canonical code quality, CONTRIBUTING.md "Comments": a comment that silently stops being true):**
`backend/src/test/scala/com/helio/api/routes/dashboards/DashboardPipelineFedFlagSpec.scala:46`. The scaladoc of `dashboardWithCreatorOutputOnForeignPipeline` ends with "Returns the dashboard id.", but the method returns `(String, String)`, the dashboard id and the pipeline id (line 47, used as `val (dash, pipelineId)` at lines 170 and 178). The comment is untrue in the PR that introduces it.

### Phase 3: UI Review — N/A
No changed file matches `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**`; the only `openspec/` changes are under `openspec/changes/`. No servers were started.

### Overall: FAIL

### Change Requests
1. `backend/src/test/scala/com/helio/api/routes/dashboards/DashboardPipelineFedFlagSpec.scala:46`: replace "Returns the dashboard id." with "Returns (dashboard id, pipeline id): the pipeline id lets a case add a grant on it." Or drop the sentence; the tuple type and the call sites already say it. No other change is needed. Re-run the spec once and confirm 11/11 green.

### Non-blocking Suggestions
- The executor's `evidence-*.txt` files are hand-curated excerpts of piped sbt output, which goes against the brief's no-pipe rule. Their content matches my independent re-run (same failing lines 166/173, same 9-pass/2-fail split), so they are trustworthy in substance. Consider adding a one-line header to each saying it is an excerpt, and that this evaluation reproduced M2 from a raw JUnit report.
- Consider adding an `evidence-m3-red.txt` for the panel-list-only mutation above, so the committed evidence also shows the `outputAccess` assertion is independently guarded (lines 167/174 red under M3). Today that is shown only in this report.
- The no-pipeline-grant case also passes the panel-list expectation through the shared constant. No action needed; noted only because the ticket names the flag statement as the hazard, and M2 pins exactly that.
