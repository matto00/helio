## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `a73c09df6adc59b20adeb2e533d5d930c42bab0f` against the live base `a7a4c4c5db8233c2c3d0b123c5c6ecf3a57c2fe6` (from `resolve-review-base.sh <worktree> main origin`, exit 0).
The diff is 127 files outside `red-evidence/`. It is backend, openspec and one SKILL.md line only: no file under `frontend/`, `schemas/` or `e2e/` changed.
The branch does NOT contain `origin/main` (`git merge-base --is-ancestor origin/main HEAD` is false). The brief requires a merge from main before the final gate.

### Gates (my own runs, at HEAD a73c09df6)

- Hook checks (TMPDIR in the scratchpad): `check:repo-integrity`, `check:schemas`, `check:spec-structure`, `check:openspec`, `check:openspec:selftest`, `check:scala-quality` (clean, soft warnings only), `check:test-temp-dir-hygiene` and `check:no-credential-leak` all exit 0. Prettier `--check` on the changed md and yaml files is clean.
- Backend suite in 9 non-overlapping shards, each `timeout 580 nice -n 19 sbt -J-Xmx3g "testOnly ..."` with `HELIO_TEST_JVM_XMX=2g SBT_OPTS=-J-Xmx3g` and the lane DB URL. Every shard exited 0, the hel1468 guard reported `failed=0 aborted=0` each time, and there were no flakes and no reruns:
  - A, domain: 4,943 tests.
  - B, infrastructure plus services agents..insights: 2,430.
  - C, services.pipelines: 988.
  - D, the other services packages plus the 3 root specs: 1,859.
  - E, api.routes.pipelines: 1,194.
  - F, api.routes proposals, assistant and patchsets plus the 7 routes-root specs: 408.
  - G, api.routes sources, dashboards and panels: 906.
  - H, the other 14 route packages: 503.
  - I, the api root, http, protocols, eval, logging, spark, testkit and testsupport: 1,090.
  - Total: 14,321 tests, 0 failed. Canceled tests are the env-gated heap and measurement harnesses.
  - Raw output: `.concertino/scratch/HEL-2215/eval1-shard-{A..I}.txt` in the main checkout.
- The executor's `shards.sh` globs DO cover every backend test package. I listed every `package` line under `backend/src/test`, and the only root-package files outside the listed folders are package objects. But sbt's `*` crosses dots, so `com.helio.services.*Spec`, `com.helio.api.routes.*Spec` and `com.helio.api.*Spec` re-run whole subtrees: svc2, api2 and api3 duplicate other shards. That is why api2 and api3 took 913 s and 1,026 s, over the 600 s tool bound. It is a coverage superset, not a gap. My shards above have no overlap and each finished in 158-370 s.
- The executor's full-suite run was at stage 6 (before D9 round 2). D9 round 2 changed `JsonValueScan`, which every default-limit read and every upload count passes through, but it was followed by only 4 package shards. My run above is the full suite at the D9 round-2 HEAD.

### Phase 1: Spec Review — FAIL

Must-check items (owner ruling 3d0003, checked by name):
- **CR1 / D3e: sibling converse units never wait.** PASS.
  - `SchemaSiblings` (`SchemaUnit.scala:14-20`) gives only the request's first open unit a wait. Every other unit uses `Duration.Zero` (`SchemaUnit.scala:109-116`).
  - `AssistantToolExecutor` holds one registry per executor (`:107`). The executor is built per converse request (`AssistantService.scala:68`), and the three tool sites call `scopedIn(user, siblings)` (`:314/:338/:371`).
  - `SchemaUnitsConverseSiblingsSpec` passes in shard A. Its mutation red is `red-evidence/stage6-converse-siblings-mutation.txt`: the sibling waited 10,003 ms.
  - Caveat (non-blocking, below): the spec drives `SchemaUnits` directly, not `AssistantToolExecutor`.
- **CR2: run-claim reds only on proposal, combined and assistant pipeline/combined apply.** PARTIAL.
  - Patch-set and assistant patch apply have no run-claim red. Correct: they start no run.
  - Present, each with a recorded mutation red:
    - proposal apply: `SchemaUnitRunClaimRouteSpec`, `stage6-runclaim-mutation-proposal.txt`;
    - combined apply: `SchemaUnitCombinedRunClaimSpec`, `stage6-combined-mutation-phase-and-runclaim.txt`;
    - assistant PIPELINE apply: `SchemaUnitAssistantRunClaimSpec`, `stage6-assistant-runclaim-mutation.txt`.
  - Missing: the **assistant combined apply** run-claim red. That spec has only pipeline cases. CR2 below.
- **CR3: random per-response splice marker asserted once, a token-shaped string spec, the nested combined array and both envelope arrays.** PASS.
  - The marker is `helio-schema-` + a fresh UUID for each list (`SchemaShells.scala:124`).
  - The tree once-check is `SchemaShell.checked` (`:23-29`). The printed-text once-check is `SchemaJsonStream.scala:150-157`.
  - `SchemaJsonStreamSpec` has these cases:
    - "random per response";
    - "a marker-shaped source name byte-identical, in the strict and the chunked shapes";
    - "a fixed-marker builder with a colliding name";
    - combined apply's nested `pipeline.sources[]`;
    - create and config edit with BOTH `source.inferredSchema` and `inferredSchema.fields`.
  - Mutation reds: `stage5-mutation-fixed-marker*.txt`, 6 failed tests each.
  - Route-level SHA: `stage6-4.2-sha-{before,after}.evidence.txt`. 12 of 12 masked SHA-256 are identical (I diffed them), including ordinary combined-apply and Sleeper create and config edit.
- **The corrected D3a citations.** PASS. I printed every cited line at the base `a7a4c4c5d`, and each is the call the table names:
  - rows 1-16: SourcePreviewRoutes:72/:114, SourceRoutes:72, SourceConfigEditRoutes:33, PipelineProposalRoutes:41/:50, CombinedProposalRoutes:42/:51, PipelineRoutes:41/:55/:103, PatchSetRoutes:42 apply / :51 preview, RefinementService:143, FirstRunDashboardService:141, AssistantProposalOutcomeService:115/:141/:145/:170, AssistantToolExecutor:308/:332/:365;
  - the nested rows: PatchSetApplyForward:87 and ProposalCreateOps:22.
- **An unparseable stored schema still fails a run.** PASS.
  - `DataSourceReadOps.findByIdForRunInternal` checks a SQL shape flag that matches `schemaFieldJsonFormat.read`. On false it falls back to the full `rowToDomain` read, which throws as today. `PipelineRunSupport.scala:133` uses it.
  - `RunRootReadAndBaselineSpec` (`:225-239`) runs the 4 shapes and asserts the same exception class and message as `findByIdInternal`. `Try(...).failed.get` throws if nothing fails, so a no-fallback variant fails it by construction.
  - No mutation output for "fallback removed" is recorded (non-blocking).
- **The D8 unknown-type WARN restored without a parse.** PASS.
  - `StoredSchemaTypeWarnings.offenders` returns only the offending name and raw type, and logs through `PipelineAnalyzeService.warnUnrecognizedType`, the format's own line.
  - The log-capture spec asserts `after shouldBe today` (6 lines for the mixed case).
  - Red: `stage6-d8warn-red.runner.txt`.
  - I checked `canonicalizeLegacy`/`fromString` (`model.scala:145-189`) against the SQL CASE: identical and case-sensitive on both sides.
- **The PR notes state the PipelineCreateWrites double parse plainly.** FAIL.
  - Task 5.5 is still unchecked.
  - `files-modified.md` says the file "still parses each root schema twice inside every apply (uncharged)" and lists "~389.8 MiB peak" as a leftover. It never says the required consequence, "so a real Sleeper apply can still peak above the pool".
  - It cites the base lines `:103/:171`. At HEAD they are `PipelineCreateWrites.scala:104/:174`. CR4.

Ticket done-when:
- **The ticket's cases are refused or wait, and the backend stays up.** MET.
  - The 4.3 real-path harness (`RestRequestIssuer.issuePage`, production read limits, one shared pool, `-Xmx1536m`, 256 MiB other live data, 12 CPUs, Java 21.0.13) gave these results after D9 round 2:

    | Case | Completed | Refused | Out of memory |
    | -- | -- | -- | -- |
    | flat3 | 0 | 3 | 0 |
    | flat4 | 0 | 4 | 0 |
    | nested100k16 | 4 | 12 | 0 |
    | nested197k4 | 1 | 3 | 0 |
    | dj25000x28w16 | 16 | 0 | 0 |
    | dj26000x28w16 | 16 | 0 | 0 |
    | dj27000x28w16 | 0 | 16 | 0 |

  - Base `a7a4c4c5d`, same rig: flat3 1 OOM, flat4 2 OOM, nested197k4 2 OOM, nested100k16 JVM exit.
  - Before the fix (stage 1): every case OOM.
  - Source: `red-evidence/d9r2-after-realpath-*`, `stage6-task43-realpath-base-*`, `stage1-heap-before-*`.
- **One shared budget until release.** MET. `SchemaUnit` charges `SourceRowsPool.shared`. Strict responses are held until the last chunk through `watchTermination`, under a 60 s deadline and an 80 s backstop. `SchemaHoldSpec`: steady reader, non-reader dropped, `Source.single` variant separated, disconnect, backstop, the 5th unit refused, chunked apply.
- **Refusals never quote a field name (4.1).** MET.
  - `SchemaRefusalNoFieldNameSpec` covers the column cap, too-wide and busy. It has a capture sanity test that sees the marker at DEBUG and in a throwable.
  - `SchemaHoldMarkerLogSpec` covers Pekko's deadline-abort ERROR line.
  - Raw output: `stage6-4.1-*`.
- **Ordinary wide replies unchanged (4.2 SHA).** MET for infer, refresh, create, config edit, proposal apply and combined apply. Ordinary and Sleeper bodies are byte-identical (12 of 12).
  - The Sleeper apply rows compare two identical 422 refusals, not a successful apply (see CR5).

Other Phase 1 issues:
- **D3 says the up-front wait is "counted from the request's start", and the code does not do that.**
  - `SchemaUnits.open` never passes `requestStartNanos`/`requestTimeout`, so every unit counts from its own construction (`SchemaUnit.scala:66-67`, `SchemaUnits.scala:12-13`).
  - Row 13 (`RefinementService.scala:146`) opens its unit after the model call, on a route with Pekko's 20 s default timeout. Its wait can still be a full 10 s, which runs past the request timeout into Pekko's generic timeout response. That is exactly what D3 exists to prevent.
  - Task 3.5 is ticked, but its "a unit opened late in a request refused busy before the request timeout" spec does not exist. I searched every `Schema*` spec. CR1.
- **Task 3.5 is ticked, but several listed specs are absent:**
  - the assistant combined apply run-claim red (above);
  - "a SQL refresh taking no schema claim" (spec delta scenario "A SQL refresh while the pool is momentarily full");
  - "a client too slow for the deadline on a create (source saved, connection dropped)". `SchemaHoldSpec` drops a non-reader on a synthetic infer route only.
  - CR2.
- **The spec delta scenario "A Sleeper-sized apply ... the apply succeeds" (`specs/source-read-limits/spec.md:158-162`) does not describe what the code does.**
  - A Sleeper-sized root's dry run, create and save are admitted (unit peak 324 of 352 MiB). The run is then refused 422 by the pre-existing 2,000,000-character row limit, and nothing is created (`SchemaUnitSleeperApplyRouteSpec`). The 4.2 Sleeper apply SHA rows are that 422.
  - The executor disclosed it in its findings, but the artifact still claims success. CR5.
- **Stale and inconsistent PR notes and SKILL.md after D9 round 2.** CR3.
- No regressions: the full suite is green, and SQL-only requests never open a unit.
- Scope: nothing outside the ticket and the owner's rulings.
- Constraints C1-C4 are honoured:
  - C1: no OOM at 1,536 MiB, and Sleeper passes.
  - C2: fits at 1.10x or more (`SchemaChargeEstimateSpec` green).
  - C3: zero-wait later acquisitions, apart from CR1's timing defect.
  - C4: the Sleeper apply stage sums fit 352 at unit level (`SchemaUnitSpec` "let a Sleeper-sized apply pass").

### Phase 2: Code Review — FAIL

The gates are green (above). Code-level findings:
- **Skipped hooks (CON-185).** Every commit used `git commit -n` under CON-313: the rendered `scripts/concertino/**/*.cjs` eslint failures. This is disclosed in `files-modified.md` with the hook steps run by hand. My own hook-check run above is clean. No undisclosed bypass.
- **File length.** Every file this PR creates or grows is at or under 400 lines, tests included:
  - `PipelineRunService` 398 -> 400;
  - `DataSourceRoutes` 394 -> 397;
  - `AssistantToolExecutor` 387 -> 393;
  - `SourceReadLimits` 378 -> 385;
  - `ApiRoutesTree` 386 -> 388;
  - `RestApiConnectorDriver` 400 -> 391;
  - the largest new file is `SchemaHoldSpec` at 320.
- **CONTRIBUTING mechanical rules.** `check:scala-quality` is clean. No inline FQNs, no new `Any` or `asInstanceOf` escape hatches in main code.
- **D9 round 2 (the HEL-1961 read-limit change).**
  - Correctness:
    - The distinct-keys-per-depth scan is one pass, with no shared state and nothing allocated beyond its arrays.
    - Each key is FNV-1a hashed with its depth into a 2^23-bit set. New bits are counted per depth, and the largest per-depth count is scaled by global linear counting. Measured -0.1% (699,518 of 700,000), inside the 1.10x margin.
    - It can only over-state, never under-state, what `detectColumns` builds: it merges same-depth keys across different parents, counts MAP-classified children, and treats escaped spellings as distinct. Those are the safe direction. `looksLikeMap` does build a per-distinct-key `JHashMap` for a MAP path, so even that over-count is real live data.
    - The cross-product shape (n parents times m shared children) is bounded by per-level `entries` maps, and its n·m leaves are already priced by the values and keys terms.
  - Ordinary replies: `measurements.md` lists every measured ordinary shape and Sleeper unchanged to the digit. `DefaultReadHeapSpec`, `DefaultReadPoolsSpec` and `ParseEstimateFitSpec` (with its widest-object-only mutation red) are green in my shard A. I found no realistic reply that is newly refused. Only a body with about 900,000 distinct short keys per 8 MiB crosses 384 MiB, and those were already refused by the 750,000-column cap.
  - Cost per read: YES, a fixed 1 MiB `Array[Long](131072)` is allocated and zeroed on EVERY scan, plus an FNV step per string byte.
    - Because `scan` and `count` now delegate to `scanWide`, the opt-in read's value count (`RestRequestIssuer.scala:176`) and file-upload JSON counting (`ObjectFormatParser.scala:49`) pay it too, though they never use the width.
    - Bounded by the threads scanning at once, so it is not a defect. Non-blocking suggestion below.
- **D7/D8 SQL.**
  - The baseline copy matches `schemaFieldJsonFormat` read and write, including legacy synonyms, the non-canonical fallback to `string`, the optional boolean `nullable`, element order, and no write on a bad shape. `recoverWith` is kept for database errors.
  - The run root read adds two small queries (shape flag and offenders) before the projection read. Acceptable.
  - `withoutSchema` is a hand-listed 10-column tuple: a future `data_sources` column would be silently missing from D7/D8 reads (non-blocking).
- **SchemaUnit and SchemaHold.**
  - `close` is idempotent; the slot and sibling count are released once; a rejection, a failure or a pass-through closes at once.
  - `UnitSchemaCharge.around` gives back `peak - held`, which is non-negative because `buildBytes` is at least `heldBytes` by construction (286/8/1 MiB against 117/8/1 MiB).
  - No route response is buffered (`git grep toStrict` in `api/`: requests only).
  - The functional defect is CR1, the wait not counted from the request's start.
- **Executor's findings, judged:**
  - **Rows 13, 14 and 16 are not route-asserted.** Accepted. Row 14 has no REST inference in practice. Row 16 has no injectable `SchemaUnits` in `AssistantService`. But row 13 carries the late-open defect (CR1), which a route-level or service-level spec would have caught.
  - **The patch-set phase-release red is not achievable at route level.** Accepted: there is no second build in its write stage. It is kept as a guard, and the proposal phase-release mutation red is recorded.
  - **Services still default to `SchemaUnits.production`.** Acceptable for production, since it is the same shared pool. It is why rows 13, 14 and 16 cannot be injected in specs (non-blocking).
  - **The run-claim specs share `SourceRowsPool.shared`.** Suites run sequentially per forked JVM (`Test / testForkedParallel := false`), so this does not race. But `withFree` computes the held part from `inUse` at entry, so a hold leaked by an earlier suite (a unit's 80 s backstop) could flip the busy case. Fragile, non-blocking.
  - **A refused charge answers 2xx with `fetchError`.** This is the designed D5 behaviour for create and config edit (HEL-2212 wording), and the SKILL.md line documents it. Not a defect.
- **C12 deviations.**
  - **Stage-4 mutation-only red.** Acceptable. Each wiring spec has a recorded mutation red (`stage4-newspec1-mutation-*`, `stage6-rows-mutation-ignore-injected-pool.txt`, 13 of 13 rows red), and stage 4's units had compile reds.
  - **4.2a/4.2b on embedded Postgres instead of the lane DB.** Immaterial. Both run the same Flyway schema and repository code, and neither enforces RLS: both run as a superuser (MISTAKES/RLS parity gap, pre-existing). The D8 statement's user-context path is therefore unverified under real RLS in both cases, exactly as for every other repository spec.

### Phase 3: UI Review — N/A

- No file under `frontend/**`, `schemas/**` or `openspec/specs/**` changed.
- The trigger path `backend/src/main/scala/routes/ApiRoutes.scala` is not in the diff. The changed `backend/src/main/scala/com/helio/api/ApiRoutes.scala` only threads the `SchemaUnits` factory (`:210`, `:258`).
- Every response body on the touched routes is byte-identical (the 4.2 SHA evidence, 12 of 12), so there is no UI-observable change beyond the new 503/422/`fetchError` refusals the existing error paths already render.

### Overall: FAIL

### Change Requests

1. **Count the up-front wait from the request's start (D3, task 3.5).**
   - Today `SchemaUnits.open` (`SchemaUnits.scala:12-13`) builds every `SchemaUnit` with its default `requestStartNanos = System.nanoTime()` and `requestTimeout = 20.seconds`.
   - Fix: capture the request's start where the request enters, and pass it through `SchemaUnits.scoped`/`scopedIn`/`open`.
     - It must at least reach `RefinementService.scala:146`, row 13, whose unit opens after the model call on the 20 s default-timeout route.
     - Use the route's own timeout for the converse tool calls (270 s) if it differs.
   - Add the task 3.5 spec "a unit opened late in a request is refused busy before the request timeout". Example: a unit whose request started 15 s ago, on a full pool, answers busy within the remaining 4 s rather than waiting 10 s. It must fail against today's code.
2. **Add the task 3.5 specs that are ticked but missing, or untick them and name them in the PR:**
   - (a) a run-claim red for the assistant COMBINED apply in `SchemaUnitAssistantRunClaimSpec`: a `propose_combined` proposal, the same `withFree` set-up, and a mutation red recorded;
   - (b) "a SQL refresh taking no schema claim" (spec scenario at `specs/source-read-limits/spec.md:88-90`): `POST /api/sources/:id/refresh` on a SQL source opens no unit and claims as before;
   - (c) "a client too slow for the deadline on a create": the source row exists after the connection is dropped, and the pool is back to full.
   - Tasks 3.5 and 5.2 must not be ticked while (a)-(c) are absent.
3. **Make the PR notes and SKILL.md match the final D9 formula.**
   - In `files-modified.md`, the entries "PR NOTES (HEL-1961 read limits change, exact)" and "PR NOTES (stage 6)" still give `new = old + 240 B x keys of the widest single object`.
   - `.claude/skills/helio-api-contract/SKILL.md` (the new "Bounded schema reads" line) says the same, and also lists a streamed "source list" shape that does not exist. The streamed shapes are infer, refresh, create, config edit and the two apply bodies.
   - Fix: replace the formula with `82 B x values + 82 B x keys + 4.25 B x body + 240 B x max(keys of the widest single object, distinct keys at the widest nesting depth)`. Add the round-2 newly refused case: a 100,000 x 9 disjoint 8 MiB body is refused too dense, 387.9 MiB, where before the column cap refused it.
   - Leave exactly one PR-notes version, so the PR body cannot pick up the round-1 text.
4. **Task 5.5: state the create-time double parse plainly in the PR notes.**
   - Add the sentence: "pipeline create inside every apply still parses each root schema twice, uncharged (`PipelineCreateWrites.scala:104` and `:174` at HEAD; `:103/:171` at the base), so a real Sleeper apply can still peak above the 352 MB pool through that path (~389.8 MiB measured)".
   - Name the other leftovers as follow-up candidates for the driver, then tick 5.5.
5. **Make the Sleeper-sized apply scenario match the evidence (`specs/source-read-limits/spec.md:158-162`, tasks 4.2 and 5.6(a)).**
   - Either amend the scenario: the dry-run, create and save charges are admitted on an empty real-size pool (peak at or under 352 MiB), and the run is refused 422 by the pre-existing 2,000,000-character row limit with nothing created.
   - Or add evidence of a successful Sleeper apply through a root selector that yields rows.
   - Say in the PR that 4.2's Sleeper apply SHA rows compare that 422 refusal, not a completed apply.

### Non-blocking Suggestions

- `JsonValueScan.scanWide` allocates a fixed 1 MiB bit set on every call, and `scan`/`count` now pay it too. Two options:
  - size the set to the body (a body of N bytes holds at most about N/4 keys), with the 2^23-bit cap;
  - keep `count` on a no-width pass for `RestRequestIssuer.scala:176` and `ObjectFormatParser.scala:49`.
- Drive `SchemaUnitsConverseSiblingsSpec` (or one extra case) through `AssistantToolExecutor` with an injected `SchemaUnits`, so a per-call `new SchemaSiblings` in the executor fails a test. Today only the `SchemaUnits` layer is mutation-tested.
- Record a mutation run for the D8 fallback removal (`findByIdForRunInternal`'s `Some(false)` branch going to the projection read), for the red-first record.
- `DataSourceRepository.withoutSchema`: add a spec that fails when `DataSourceTable` gains a column the projection does not carry.
- Use an injected pool (`EnginePreReadOps.rowsPoolOverride`, as task 3.5 describes) for the run-claim specs instead of holding down `SourceRowsPool.shared`.
- Use non-overlapping shard globs (the executor's svc2, api2 and api3 re-run whole subtrees), so every shard fits the 600 s tool bound.
- Real-path headroom: the dj25000 and dj26000 runs completed 16 of 16 with a peak used heap of 1,529-1,531 of 1,536 MiB. That is observed used heap, garbage included, not the live set, and there was no OOM. Worth one line in the PR so nobody reads it as slack.
- Merge `origin/main` before the final gate (brief requirement; the branch is behind).
