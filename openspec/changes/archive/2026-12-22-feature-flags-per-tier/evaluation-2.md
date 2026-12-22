## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `84d6dc70cee53906aded196bdb6925893be04858` (one new commit on top of cycle 1's `db00f8956`) against the live-resolved base
`81bce1272faa2d648ce0387bcb8d55b66ef457e1`. Cycle 1's report is `evaluation-1.md`.

### Gate evidence (my own fresh runs, outputs in `.concertino/scratch/HEL-2216/eval2/`)

| Gate | Result |
| --- | --- |
| `check:schemas`, `check:schemas:selftest` | pass (cycle 1 failure fixed: `UserFeatures` in the `SKIP` set, `case-classes.mjs:61-62`) |
| `check:scala-quality`, `format:check`, `typecheck`, `check:repo-integrity`, `check:openspec`, `check:spec-structure`, `check:no-credential-leak` | pass |
| eslint `--max-warnings=0` on every changed `.ts/.tsx/.cjs/.js/.mjs` in the branch | clean (root `npm run lint` still fails only in the rendered `scripts/concertino/**/*.cjs`, CON-313) |
| frontend jest `featureFlags` + `sheetsClientGate` (the only frontend source change is a moved comment) | 3 suites, 20 tests pass |
| Backend `nice -n 19 sbt -J-Xmx3g testOnly` over every package this cycle touches or depends on: `api.routes.{googlesheets,auth,sources}`, `domain.features`, `app`, `services.{googlesheets,features,sources}` (includes the new `FeatureFlagSheetsRunSpec`) | 1284 succeeded, 0 failed (`sbt-shardA.txt`) |
| Mutation evidence `evidence/guard-mutation-run-spec.txt` (gate dropped in `GoogleSheetsTokenWiring.build`) | read: exactly the two "refused" cases fail, the two controls pass, as claimed |

Not re-run, with reasons: the full backend suite (cycle 1 ran all 14,237 tests green; this cycle's main-code change is a lambda moved into
`FeatureGate.tierLookup` plus two call sites, compiled and exercised by the shard above), and e2e (no frontend behaviour or route change this cycle;
the e2e flag path was green in cycle 1).

### Cycle 1 change requests

1. check:schemas: fixed; design.md D7 corrected. PASS.
2. Inline FQN `FeatureFlagSheetsRoutesSpec.scala:181`: fixed, `java.nio.file.{Files, Paths}` imported. PASS.
3. Scheduled-run and grantee cases: added as `FeatureFlagSheetsRunSpec` (217 lines), built through `GoogleSheetsTokenWiring.build`, with a recorded
   mutation. Passing, BUT it surfaces a spec divergence: see Phase 1.
4. `useFeature.ts` doc comments: fixed. PASS.
5. Hook disclosure: the commit message lists every other hook step run by hand and states the cycle-1 `check:schemas` miss. My own run of the
   checks above agrees. PASS.
Non-blocking items taken: one `FeatureGate.tierLookup` used by `Main.scala:237` and `ApiRoutesCoreWiring.scala:255` (C2 now literal); test
renamed; how-to names the `BRAND_FORMS` `feature` key.

### Phase 1: Spec Review — FAIL

**The run does not fail with the turned-off message.** `specs/google-sheets-feature-flag/spec.md:35-43` ("Sheets reads refused by the owner's
tier, data kept") says every read, including a scheduled run, "SHALL fail with the message 'Google Sheets is turned off for this account. The
source and its data are kept.'", and the scenario "Scheduled run while off" says "THEN the run fails with the turned-off message". The driver
brief's owner-facing wording is the same: "refused routes and runs with a clear message, data kept". Actual behaviour, confirmed in code and in my
run log:

- `PipelineRunSupport.executionFailureError` (`services/pipelines/PipelineRunSupport.scala:38-47`) turns any failure that is not a
  `StepExecutionException`/`SourceReadLimitException` into `UnprocessableEntity("Pipeline execution failed")`, and
  `PipelineRunTerminalWrites` (`:105-109`) writes the same generic text into the persisted `errorLog`, the SSE error event and
  `RunStatusResponse.error`. So the caller, the run history and a scheduled run all show "Pipeline execution failed", never the reason.
- `logExecutionFailure` logs the refusal at ERROR with a stack trace (`sbt-shardA.txt`, two `ERROR ... Pipeline execution failed for pipeline ...`
  lines from `feature-flag-sheets-run-spec`), although it is an expected refusal, not a fault.
- The guard `FeatureFlagSheetsRunSpec.refusedRun` asserts only `a[ServiceError.UnprocessableEntity]`, and its doc comment records the generic
  message as accepted behaviour.

**Which must change: the code (and with it the guard), not the spec.** The spec matches the ticket and the owner's own words ("a clear message,
data kept"); a user whose scheduled pipeline stops working after the flag goes off would otherwise see only "Pipeline execution failed" in run
history, with no hint that it is a product switch and that their data is safe. The codebase already has the exact pattern for this: HEL-1964's
curated source-read refusals (`SourceReadLimits.isLimitError` -> `SourceReadLimitException`) are fixed, credential-free strings that the run
reports as is and logs at WARN without a stack. The turned-off message is the same kind of string (a constant, `GatedGoogleSheetsTokenSource.OffMessage`).
Weakening the spec to "the run fails" would contradict the brief, so that option is not open to the lane.

The other Phase 1 items from cycle 1 still hold: every ticket Done-when item, D1–D12, C1, C2 (now literal), the brief's seam/MCP/how-to/deploy
items. Task 1.2 is now delivered except for this message.

### Phase 2: Code Review — PASS

The cycle 2 diff is small and clean: `FeatureGate.tierLookup` (`FeatureGate.scala:41-44`, parasitic EC on a map of a repo future: fine), the two
call sites, the SKIP entry with a reason in the file's style, the import fix, comment moves, docs. No new file past ~400 lines
(`FeatureFlagSheetsRunSpec.scala` 217). No migration. The only problem found is the behaviour gap above, which is a spec divergence, not a code-quality
finding.

### Phase 3: UI Review — PASS (carried)

No UI-affecting change this cycle (`useFeature.ts` moved a comment only; `docs/`, `scripts/check-schema-drift` and backend wiring are not UI). Cycle 1's
UI review stands. Note for the fix: the run's error text is UI-visible in run history; the fix in Change Request 1 changes that text for the off
case only.

### Overall: FAIL

### Change Requests

1. **Make a pipeline run (manual or scheduled) over a Sheets source whose owner has the flag off report the turned-off message**, in the 422
   returned to the caller and in the persisted run `errorLog`/status error, and log it at WARN without a stack, following the HEL-1964 curated-refusal
   path rather than adding an ad-hoc branch. One way: move the constant to the domain layer (for example next to `GoogleSheetsApi` or in
   `domain/features`) so `domain.engine` can see it, and recognise it where the engine decides that a connector error is a curated refusal
   (the `SourceReadLimits.isLimitError` / `SourceReadLimitException` path, or a sibling predicate if classing it as a "limit" would mis-map its
   status in `SourceReadRefusal.fromThrowable`; it must stay a 422-class failure, not the 503 "busy" mapping). `GatedGoogleSheetsTokenSource.OffMessage`
   then refers to the moved constant.
2. **Tighten the guard** in `FeatureFlagSheetsRunSpec`: both refused cases assert the 422 message equals (or contains) "Google Sheets is turned off
   for this account. The source and its data are kept.", and the "fail when the connector owner has the flag off" case also reads the run's
   persisted error (the `pipeline_runs` row or the run-status read) and asserts the same text. Update `refusedRun`'s doc comment. Record red (the
   tightened guard failing on the current code) and green, as for the other tests.
3. If the fix touches `PipelineRunSupport`, `PipelineRunTerminalWrites` or `SourceReadLimits`, keep each under ~400 lines, and run the
   `com.helio.services.pipelines.*`, `com.helio.api.routes.pipelines.*` and `com.helio.domain.engine.*` packages (HEL-1964's curated-refusal specs live
   there) in addition to the packages already run.

### Non-blocking Suggestions

- `evaluation-1.md` is still uncommitted in the change dir; the orchestrator or executor should commit both evaluation reports with the next commit
  (the evaluator does not commit).
