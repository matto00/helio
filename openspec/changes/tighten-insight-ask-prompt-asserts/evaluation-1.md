## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed commit: `1f4adb7c74a604a0e7afe1ef47cea85151270dd1` (diff base `528cba85f601c4dae83d412a9be462d382d6e7bc`, resolved live via `resolve-review-base.sh`).

### Phase 1: Spec Review — PASS
Issues: none.

- AC1 (both checks assert on parsed data, and a mutation shows each can now fail):
  - `InsightRendererSpec.scala:91-94` parses the retry note (the text before `<insight_data>` with the first prompt's prefix removed) and the data block. It pins the note as a literal and checks that the retry data block equals the first one.
  - `AskDataServiceSpec.scala:250-256,263` parses the `- ` reason bullets under a required header and pins the exact list.
  - Both expected strings are literals, not derived from the validator (D1/D2).
  - Mutations re-run independently: I applied the two production patches recorded in `mut-renderer.txt` and `mut-ask.txt` to `InsightRenderer.noteFor` and `AskPrompts.correction`, then ran `testOnly InsightRendererSpec AskDataServiceSpec`. Result: 30 passed, 2 failed, exactly the two tightened tests (`InsightRendererSpec.scala:93`, `AskDataServiceSpec.scala:253`). The patches were reverted and the tree is clean again. Under both mutations the mutated text still contains `rejected`/`'999'` and `99`, so the old `include` checks would stay green.
- AC2 (split under the line guide, no test lost):
  - The five split specs are 100-174 lines and the base trait is 56, all under ~250.
  - My own `testOnly` of the 7 affected suites ran 69 tests in 7 suites, all passing. That equals the 37+8+24 baseline.
  - The `split-tests-before.txt` / `split-tests-after.txt` name lists are identical once the suite column and header line are removed.
- Driver additions:
  - `amountsRead` was reused and moved unchanged into `InsightRenderServiceSpecBase` (only `private` became `protected`).
  - Counts and names are recorded.
  - No mutation is committed: `git diff --name-only` shows no `backend/src/main/**` changes.
- Structural-only split: I ran my own check of the sorted-line multiset of the original file (`git show 528cba85f:...InsightRenderServiceSpec.scala`) against the 5 new specs plus the base trait. It differs only in:
  - package/import/class-header lines and the class doc comment;
  - 4 setup members changing from `private` to `protected` (`ec`, `hour`, `wired`, `amountsRead`);
  - blank lines and closing braces.

  No test-body line was added, removed or changed. Every top-level `should` group appears once, in the original order.
- CONSTRAINTS C1-C8 were honored. C7: `InsightRefreshGrantRecheckSpec` and the RLS harness are not in the diff. C5: no mutation is committed.
- Tasks 1.1-1.7 are all marked done and match the diff. This is a test-only change, so no API, schema or spec deltas apply.

### Phase 2: Code Review — FAIL
Gates (fresh runs in WORKTREE_PATH, lane DB `helio_hel1919`, `ANTHROPIC_API_KEY` empty):
- `cd backend && sbt testFull`: exit 0. 10806 tests succeeded, 0 failed, 825 suites, 0 aborted, and the hel1468 guard reported `failed=0 aborted=0 unreadable=0`.
- `testOnly com.helio.services.insights.* com.helio.services.ask.*`: 98 passed, 13 suites.
- `npm run check:scala-quality`: clean (soft size warnings only, none for the changed files).
- Frontend gates: N/A (no `frontend/**` change).

Issues:
1. **Dead code: unused imports in the new split files ([mechanical], "No dead code — no unused imports").** The executor copied the original file's import block into every split file without pruning it. I compiled the test sources with `-Wunused:imports -Xmaxwarns 100000`, set only for that sbt session (no file edited). It reports these 16 unused imports in files this diff creates:
   - `InsightRenderServiceSpecBase.scala:5` `com.helio.domain.model._`, `:10` `slick.jdbc.PostgresProfile.api._`, `:13` `scala.concurrent.duration._`, `:15` `scala.jdk.CollectionConverters._`
   - `InsightRenderRunSpec.scala:10` `com.helio.domain.model._`, `:14` `slick.jdbc.PostgresProfile.api._`, `:18` `scala.jdk.CollectionConverters._`
   - `InsightRenderGuardsSpec.scala:13` `scala.jdk.CollectionConverters._`
   - `InsightRenderQuotaModelSpec.scala:7` `slick.jdbc.PostgresProfile.api._`, `:8` `scala.concurrent.duration._`, `:10` `scala.jdk.CollectionConverters._`
   - `InsightRenderCoalescingTickSpec.scala:4` `com.helio.domain.model._`, `:7` `slick.jdbc.PostgresProfile.api._`, `:9` `scala.concurrent.duration._`, `:11` `scala.jdk.CollectionConverters._`
   - `InsightRenderReadsSpec.scala:11` `slick.jdbc.PostgresProfile.api._`, `:15` `scala.concurrent.duration._`

   (`AskDataServiceSpec.scala:4,21` also has unused imports, but they predate this diff and are not in scope.)

Other checks:
- DRY: the helpers are private to their single callers, as D3 says.
- Readability: the new helpers have doc comments.
- Type safety: no escape hatches.
- Tests meaningful: proven by the mutations above.
- Over-engineering: none.
- Behavior-preserving split: verified above.

### Phase 3: UI Review — N/A
No changed file matches `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**`. The change is test-only.

### Overall: FAIL

### Change Requests
1. Remove the 16 unused imports listed under Phase 2 Issue 1 from `InsightRenderServiceSpecBase.scala`, `InsightRenderRunSpec.scala`, `InsightRenderGuardsSpec.scala`, `InsightRenderQuotaModelSpec.scala`, `InsightRenderCoalescingTickSpec.scala` and `InsightRenderReadsSpec.scala`. Change nothing else.
   - Verify with `sbt -J-Xmx3g 'set Test/scalacOptions ++= Seq("-Wunused:imports","-Xmaxwarns","100000")' Test/compile` and grep the output for `services/insights/InsightRender`. Expect zero hits.
   - Re-run the 7 affected suites and confirm 69 tests, all green.
   - This is import-only, so the recorded body-identity and count evidence stays valid; there is no need to regenerate it.

### Non-blocking Suggestions
- `InsightRendererSpec.scala:91-92`: `beforeData(client.requests.head.user)` is computed twice. Binding it once as `val firstPrefix` would read more clearly.
- `InsightRenderServiceSpecBase.scala:3,11` imports from `spray.json` in two statements. They could be merged into one `spray.json.{JsArray, JsNumber, JsObject, JsString, JsonParser}`.
