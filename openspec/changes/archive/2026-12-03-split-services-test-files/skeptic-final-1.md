## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD ebdb88cb06b49dda3e462b96703d0fb746934de3. Base resolved live with `resolve-review-base.sh` (main/origin):
db252ac8c56e4d7fc8f6fb8760d78e20feeb4b36. Spawn-cwd guard: READY. No UI, so I started no servers. I ran no CI rerun and no sbt.
My scratch (CI artifacts and parse scripts) is in `/home/matt/Development/helio/.concertino/scratch/HEL-1974/sk*/`.

### What I verified (with evidence)

1. **The test code is verbatim (independent check).** I took the trimmed, non-blank, non-import lines of the 14 originals
   at db252ac8c and compared them, as a multiset, with every changed or new file in the four packages at HEAD, ignoring
   `private`/`protected`/`private[pkg]` prefixes. Only 16 base lines are missing: the 14 original class headers (plus 2
   continuation header lines) and the two pointer comments in `PipelineRunGuardIntegrationSupport` that evaluation-1 CR2
   asked to be reworded. The only new non-doc lines are `package` lines, class/trait headers, and the two reopened
   subjects (`"PipelineService.create (single-call transactional shape)" should {`, `"Concurrent edge-adding writes" should {`).
   No assertion, value, timeout or title changed, and no `implicit` was removed.
2. **D5.5: CI JUnit name multisets are identical.**
   - Base run choice: no CI run exists on db252ac8c. PR #1357's last CI run is 47250063311 (head d06a2c980, attempt 1,
     success). `git rev-parse d06a2c98^{tree}` equals `db252ac8c^{tree}` (139bc388…), so that run tested exactly the base
     tree.
   - Freshness filter: I counted only reports whose suite `timestamp` falls inside that run's own window. For the base
     that is 02:14 to 02:45. For the PR run, shards 1 to 3 are 05:09 to 05:33, and shard 0 (attempt 2, artifact
     15812827290) is 05:33 onwards.
   - Base: 926 suites, 11,727 testcases, no duplicate suites, 2,502 stale reports skipped. PR run 47271805013: 935 suites,
     11,727 testcases, no duplicates, 2,553 stale skipped.
   - The sorted name multisets have equal sha256: `1c703bcf…448c`. The PR run's (name, outcome) multiset equals the base's
     (`82cf52ea…`). That sha also equals the sorted `evidence/after-full-names.txt`, so local and CI agree.
   - Only the 14 originals' per-class counts moved, and the sums match (173 = 173): 25→14+11, 25→14+11, 30→17+13, and
     93→13+19+8+12+17+12+12. Every other suite's count is unchanged.
   - The newer run 47276936779 (ebdb88cb0) gives the same name sha and 935 suites, with 1 failure (see 6).
   - Merge-ref delta: main gained 4e53a8b37 (RowCapRunSpec) and 8774fe15e (frontend) after db252ac8c. Neither changes a
     test title, so the comparison holds.
3. **Line counts.** No file in `services/{pipelines,proposals,alerts,auth}` is over 400 lines. The largest touched file
   in those packages is 382 lines. Four other files got comment-only edits: OutputRoutesSpec, PipelineRunRoutesSpec,
   RefinementServiceSpec and AssistantTelemetrySpec. Each was 1 line changed for 1 line, so none grew.
4. **DB lifecycle is per class.**
   - Each of the 23 classes mixes in exactly one lifecycle trait.
   - The lifecycle traits each own one `beforeAll`/`afterAll` and one EmbeddedPostgres start. The SeedSupport and
     HarnessSupport traits extend LifecycleSupport and LockSupport.
   - All state is held in trait vars, not objects, so nothing is shared JVM-wide.
   - I spot-checked the C4 record:
     - The global reads in the split families are id- or name-scoped, apart from the delta-style `countAssertionRows`.
     - LanesAndRoots uses `listSummaries(owner)` with a `should not contain <unique name>` check.
     - The pg_locks waiter count is per embedded server.
     - The conversation tests use `newUser()`.
   - The record holds.
5. **Name pointers.**
   - Every updated pointer resolves:
     - "does not mutate last_run_status" is in PreviewOutputsSpec.
     - stepRowCounts is in LaneAwarePreviewSpec.
     - The HEL-888 GUARD test is in PersistedTruncationSpec.
     - seedDsWithData and seedGrantee are in SeedSupport.
     - seedWriterPipeline is in CycleDetectionServiceSupport.
     - The API-level and duplicateStep tests are in CycleDetectionServiceApiSpec.
     - FakeClaudeTransport is in DashboardAuthoringServiceSupport.
   - Every LEFT AS IS pointer also resolves:
     - The composeTruncationNotice unit tests are still in PipelineRunServiceSpec:187.
     - The `maxInputTokens = 1` trigger and the repair tests are still in DashboardAuthoringServiceSpec.
     - The upsertsource pinned cases are still in PipelineCreateTransactionalSpec.
   - No Flyway file and no workflow file was touched.
6. **The RowCapReadPathsSpec failures are a pre-existing flake, not this diff.**
   - Run 47271805013, attempt 1, leg 0 failed "extract its head of rows inside the permit…" with the `"RELEASED"` entry
     missing.
   - Run 47276936779 (ebdb88cb0), leg 0 failed the same test with an extra leading `"RELEASED"`. That is the previous
     test's asynchronous `holding` release landing after `log.clear()`.
   - Both are ordering races inside that spec, the same class of race HEL-1971 fixed in RowCapRunSpec. The spec is not
     in the diff.
   - The decisive evidence: frontend-only PR #1358 (HEL-1967), run 47268164917 attempt 1, job 144823888602, failed the
     **same test** at 04:43:13. The diff only changes which suites share leg 0, and therefore the timing.
7. **Leg times are within 560 s.**
   - Run 47271805013: legs 1/2/3 took 304/430/460 s, and leg 0 took 530 s (attempt 1, failed) then 460 s (attempt 2).
   - Run 47276936779, sharded by the refreshed weights: 307/509/440/492 s.
   - All legs are at or under 560 s.
8. **Guards.**
   - CI `frontend` (47271805013) passed `check:scala-quality` and `check:test-temp-dir-hygiene` (`ci.yml:141-143`).
   - The guard specs ran inside the CI backend legs, and all four legs were green after the one rerun.
   - Evaluator cycle 2 pasted its guard-spec results. I did not re-run sbt.
9. **Parent epic id: zero hits.** I checked the diff, the commit messages, the branch name and the PR title and body
   (`grep -c`). The PR body names HEL-1974 and HEL-1948 only.
10. **The weights rows do not all match the C5 formula.**
    - I recomputed each refreshed row as (JUnit `time` from run 47271805013, freshness-filtered as in 2) + max(1.0,
      `evidence/per-class-setup-times.txt` setup). 20 of 23 match.
    - Three rows were priced from **stale restored reports** of an earlier run. Their timestamps are
      2026-12-04T02:44:52, 02:46:38 and 02:47:04, which is before run 47271805013 started at 05:09:

| Row | In file | Stale JUnit used | Fresh JUnit (report) | Correct row |
|---|---|---|---|---|
| alerts.AlertRuleServiceSpec | 3.801 | 2.201 (02:44:52) | 1.457 (shard 2, 05:16:31) | 3.057 |
| alerts.AlertEvaluationServiceSpec | 3.681 | 2.581 (02:46:38) | 1.923 (shard 1, 05:12:12) | 3.023 |
| proposals.AuthoringTelemetrySpec | 4.052 | 1.452 (02:47:04) | 1.442 (shard 1, 05:12:21) | 4.042 |

    `evidence/ci-weights-refresh.txt` calls these times "fresh". Its filter ("timestamp on the run day, >= 2026-12-04T00:00")
    cannot tell this run apart from earlier runs on the same day. Those reports came from 02:44–02:47, after the base run.
    The table's JUnit column is wrong for these three rows. Nobody gated this file: it was written after evaluation-2.

### Verdict: REFUTE

The split itself is sound, and I would ship the test code as it stands: the names and the code are verbatim, the
lifecycle is per class, and CI is green apart from a flake that is proven pre-existing. The refute is about committed
evidence and binding records:
- One committed artifact makes a false freshness claim.
- Three weight rows break constraint C5.
- The PR does not record what the ticket and lane rules require.

All of it is cheap to fix.

### Change Requests

1. **`backend/project/test-suite-weights.tsv`**: set `com.helio.services.alerts.AlertRuleServiceSpec` to 3.057,
   `com.helio.services.alerts.AlertEvaluationServiceSpec` to 3.023 and
   `com.helio.services.proposals.AuthoringTelemetrySpec` to 4.042. Each is that suite's own run-47271805013 JUnit time
   plus its measured setup (table above).
2. **`evidence/ci-weights-refresh.txt`**:
   - Correct those three rows: their JUnit values, leg numbers (AlertRule leg 2, AlertEvaluation leg 1, AuthoringTelemetry
     leg 1) and refreshed values.
   - Replace the method sentence. Freshness has to be judged per shard artifact against that attempt's own job window:
     shards 1 to 3 from 05:09 to 05:33, shard 0 attempt 2 from 05:33. A same-day timestamp is not enough.
   - Add a check that each suite has exactly one fresh report.
   - Say that the first version used stale 02:44–02:47 reports for these three rows.
3. **PR #1360 body.** Bring it to what the ticket ACs, D6 and lane rule C11 require (4b's PR #1357 shows the shape):
   - **Line counts:** the before and after line counts, or at least the before table plus the after maximum. The AC says
     "in the PR".
   - **CI legs:** the four backend legs' "Compile and test" times from the final run, against 560 s.
   - **HEL-1936:** the note on the effect on HEL-1936.
   - **JUnit comparison:** base run 47250063311 on d06a2c980, whose tree equals db252ac8c, 926 suites and 11,727 tests;
     PR run(s), 935 suites and 11,727 tests; identical name multiset.
   - **Rerun:** name the one literal `gh run rerun --job` on 47271805013 leg 0 (RowCapReadPathsSpec).
   - **Second failure:** name the second failure of the same test on 47276936779. Cite the pre-existing evidence: PR #1358's
     run 47268164917, job 144823888602, failed the same test, and that PR changed no backend code.
4. **Orchestrator, not executor.** This is the second unlisted failure of RowCapReadPathsSpec on this PR. Under C11 a
   second failure parks: do not issue another rerun on your own authority.
   - Raise a follow-up triage escalation for the RowCapReadPathsSpec race. It is the sibling of HEL-1971: `log.clear()`
     races the previous test's async `held.success` release, and RELEASED is logged after `await` returns. The
     escalation should also ask the driver to add it to the C11 flake list.
   - The push for CR1–CR2 produces a fresh CI run anyway. Judge that run under the driver's ruling.

### Non-blocking notes

- **Comment carried over from the base.** `PipelineRunServiceTreeWalkSpec.scala:93-95` holds a broken 3-line
  "HEL-861 (evaluation-1 item 2)" comment. Its second half sits above `composeTruncationNotice` in
  `PipelineRunServiceSpec.scala:185-186`. This was already split this way in the base (base lines 1960-1962 vs 2211-2212)
  and was carried over verbatim. That is correct for a verbatim refactor. A later tidy could rejoin it.
- **Executor process.** The executor generated the split files with scripts instead of per-file Edit calls. I judged the
  output only, and my independent line-multiset check (item 1) found it verbatim.
- **Weights magnitude.** The three wrong weights move LPT by less than 1 s each. CR1 is about the C5 record being true,
  not about shard balance.
- **Gate defect (process).** The weights-refresh evidence was committed after the evaluator's PASS (evaluation-2
  reviewed a4e6ce220), so no gate checked it before this one.
