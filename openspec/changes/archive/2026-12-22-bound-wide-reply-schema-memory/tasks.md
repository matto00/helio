## Standing Constraints

- [C1] Stop and report, never pick new numbers, if: Sleeper's estimate exceeds the 352 MB rows pool or its column count exceeds 750,000 (1.2); the run/preview path runs out of memory at the ticket's concurrency (1.3); or the ticket's cases still run out of memory at -Xmx1536m with the fixed code (4.3).
- [C4] Also stop and report (1.2) if the worst per-request held sum (one copy of each root a proposal apply holds once its dry-run phase is released, D3b) exceeds the 352 MB pool for a Sleeper-sized root.
- [C2] The schema estimate is fit to the measured PEAK live set (start of fieldsOver until the response bytes exist), for the worst caller shape (infer, refresh, create, config edit, propose), at >= 1.10 x every measurement; never to a retained size.
- [C3] Within one HTTP request only the first rows-pool acquisition (the up-front claim) may wait; every later acquisition, REST charge or SQL unit claim, is non-waiting.

Owner rulings (`workflow-state.md` RESOLVED_ESCALATIONS*): C4's per-request sum counts the held schema charges PLUS the
in-request run's rows; the stop rules count only the paths this change covers (D8 was the last widening): any further
uncounted stage is recorded for the follow-up (tell the orchestrator), not fixed here.

## 1. Red first and measurements (before any implementation code)

- [x] 1.1 Red: a heap harness (outside the default test run, like HEL-2205's `Conc*.scala`) that runs the ticket's three cases
  through today's REST inference path, including the response JSON and its UTF-8 bytes, at the ticket's concurrency (flat
  930,000 fields 8 MiB × 3 and × 4; nested 100,000 fields × 16; nested 197,000 fields × 4) under `-Xmx1536m` with 256 MB of other
  live data held. State the heap, CPU count and Java version. Save the runner's raw output verbatim as `.txt` under the change
  dir and commit it before implementation code (C12 of the brief). Also a red unit spec for each requirement scenario (cap
  refusal at the column sites and the boundary, parent-only names, pool charge, one unit per request, the dry run's SQL root not
  waiting, release on every outcome including a client that does not read, create/config-edit `fetchError`, no field name in
  the refusal or in captured logs), run red and committed.
- [x] 1.2 Measure the PEAK live set (C2) per D2 (the three charge kinds: held, save, dry-run) for: flat 4-character fields; nested under a parent; long CJK nested names
  (HEL-2205's 4,000-character key over 4,250 fields); long CJK top-level names; and the real Sleeper dictionary
  (`.concertino/scratch/HEL-2215/sleeper-players-nfl.json` in the main checkout) — for each caller shape (infer, refresh,
  create, config edit, propose, apply). Fit each charge `A × columns + B × columnNameChars + C`. Measure the Sleeper apply as one
  stage with the real code (dry-run phase, write, in-request run with its real rows, streamed response) against the planning
  figure (worst 256.2 MiB, 281.8 × 1.10). Record in `measurements.md`. Stop points C1 and C4.
- [x] 1.3 Check the run/preview path (rows kept by the engine, already charged via `restRowBytes`) at the ticket's concurrency on
  the same heap. Stop point C1.

## 2. Per-reply column cap (D1)

- [x] 2.1 New limits object (D6) with `MaxReplyColumns = 750000`, `TooManyColumnsMessage`, `TooWideMessage`, `SchemaClaimBytes`
  and the D2 estimator; wire both messages into `SourceReadLimits.isLimitError`. `SourceReadLimits.scala` stays ≤ 400 lines.
- [x] 2.2 Count columns at `classify`'s column sites (the `hashes.add` points), not `addDistinct`; sum `columnNameChars` with
  top-level names included; refuse past the cap before `fieldsOver`; return the counts with the map paths, no second walk.

## 3. Charge the rows pool and stream (D3, D3d, D4, D5, D7, D8)

- [x] 3.1 REST inference methods take the request's hold and charge the estimate without waiting after counting; busy and
  too-wide refusals per D3. REST methods take the unit as a required parameter; the trait override opens a driver-owned unit only for non-REST callers (D3). Keep
  `RestApiConnectorDriver.scala` ≤ 400 lines.
- [x] 3.2 (compiler output: red-evidence/stage4-wiring-compile-round1.txt and round3.txt, test fallout stage4-wiring-testcompile-round1.txt. Compiler terminals match D3a rows 1-11, 14, 15, 16 and the nested PatchSetApplyForward/PatchSetPipelineResolvers sites, plus createSql. Rows 12, 13 (PatchSetRoutes, RefinementService) and AssistantToolExecutor's patch-set preview were edited in the same batch as their service signatures, so the compiler never listed them; they are covered by grep, and no direct REST inference caller remains outside the six entry points. No row is missing and none extra.) Add the REQUIRED `SchemaUnit` parameter to the six service entry points (D3a); let the compiler list every caller;
  save the compiler output verbatim and check it line by line against D3a's 16-row table (plus the nested rows); record any
  difference here. Also add it to `createSql`, `dryRunSqlSchema` and the analyze SQL branch (D3c), their SQL claim coming from
  the unit. Nested `PipelineService.create` calls reuse the enclosing request's unit.
- [x] 3.2a Phase sub-charges (D3b): the apply `prewrite` dry run, patch-set apply's `resolveChecked` and the assistant apply's
  `checkStale` release their charges when the phase ends, before the write charges.
- [x] 3.2b Chunked responses (D4c): the two apply routes stay `Chunked`; `sources[].inferredSchema` spliced in by the D4 writer
  from the written vector (no tree node for it); deadline and termination watch on the chunk stream; no `toStrict`.
- [x] 3.2c In-request run (D3d): a run started inside a request with an open unit takes the unit's zero-wait claim budget;
  runs started elsewhere unchanged.
- [x] 3.2d Save (D7): `upsertInferredSchema` reads the row back without `inferred_schema` and returns the written vector.
- [x] 3.2e Run reads (D8): `resolveAllRootDataSourcesInternal` reads roots without `inferred_schema` (re-check no run-path
  read of a root's `inferredSchema`); `baselineUpsert` becomes the one normalising SQL statement of D8 (canonical list from
  `DataFieldType.CanonicalWireValues`), in the same user/privileged context as today's write.
- [x] 3.3 The `SchemaJsonStream` writer and the `schemaHold` route directive (D4): inside the path/method match, a lazy unit per
  request (opened at the first REST inference), up-front claim, `mapRouteResultFuture`; a response carrying a column list
  streamed in ~64 KiB chunks with the same status, content type and `Content-Length` (counting pass) and a 60 s completion
  deadline; close on stream termination, at once on rejection/failure, and by
  the backstop at request timeout + 60 s (80 s); idempotent. Per-user limit of 4 open units, a 5th refused busy at once (D4a).
- [x] 3.4 The dry run: one unit for every REST root; SQL roots in the same request claim with a zero-wait budget (C3).
- [x] 3.5 Specs: pool back to full after success, busy, too-wide, upstream failure, rejection, abandoned request, a client that
  does not read (dropped at the 60 s deadline; fails against a `Source.single` variant), a client too slow for the deadline on
  a create (source saved, connection dropped), a client disconnecting before the response, a route outliving the request
  timeout (backstop), a 5th open unit for one user refused busy while another user proceeds, a SQL refresh taking no schema claim,
  a REST-then-SQL multi-root request on one work-scoped and one response-held route (SQL root does not wait), a converse tool
  call released at its completion and by 80 s at the latest, a unit opened late in a request refused busy before the request
  timeout (`SchemaUnitsLateOpenSpec`, red against a unit that ignores the request's start: `red-evidence/d9r3-cr1-*`; the unit counts from a
  `RequestWindow` that `scoped`/`scopedIn`/`open` take, and `RefinementService` and the converse executor capture at their entry),
  and one spec per D3a route row asserting its own unit (not the driver fallback) is charged; the D3b/D3d specs, each with the SAME small injected pool in the schema unit AND the run engine
  (`EnginePreReadOps.rowsPoolOverride`), each with an inline REST root above half the pool, succeeding on an empty pool and
  leaving it full: (a) PHASE-RELEASE reds (fail against a hold-the-phase-to-the-end variant) on proposal apply, combined apply,
  patch-set apply and assistant patch apply (three inferences); (b) RUN-CLAIM reds (fail against a variant whose run claim
  waits while the unit holds capacity, C3) ONLY where a run starts in the request: proposal apply, combined apply, and the
  assistant pipeline / combined apply (`SchemaUnitAssistantRunClaimSpec`, pipeline and combined cases, both red with a waiting run claim:
  `red-evidence/d9r3-cr2a-*`; the SQL refresh taking no schema claim, `SchemaUnitSqlRefreshSpec`, `d9r3-cr2b-*`; a client too slow on a
  create, source saved and connection dropped, `SchemaHoldCreateSpec`, `d9r3-cr2c-*`; round-6 CR2; patch-set and assistant patch apply start no run, so a run red there
  cannot fail); an apply whose run does not fit is refused busy at once and rolled back; (c) concurrent converse tool calls
  (D3e): the second unit of one hop does not wait (red with the registry removed, and against a waiting-sibling variant);
  (d) the D4 splice marker: a token-shaped source name stays byte-identical, failing against a fixed-token or no-once-check
  variant; a chunked
  apply route kept `Chunked` and charged until its last chunk; a full pool refuses busy without building the column list; ordinary replies infer an identical schema and
  response; each caller charges the route-owned hold.

## 4. Proof

- [x] 4.1 Log capture: a refused inference with marker field names; the marker is in neither the response nor any captured log line.
- [x] 4.2 Before/after for an ordinary wide reply (a few thousand fields) and for Sleeper, through the real routes: identical
  schema, SHA-256-identical response bodies for infer, refresh, create and config edit (BOTH envelope arrays:
  `source.inferredSchema` and `inferredSchema`), proposal apply (`sources[].inferredSchema`) and combined apply (the nested
  `pipeline.sources[].inferredSchema`), timings stated.
  Include one Sleeper-sized apply through `POST /api/pipelines/apply-proposal` (dry run, create, run). What this proves (evaluation-1 CR5):
  the unit admits a Sleeper-sized root's dry run, create and save within the 352 MB pool; the run is then refused `422` by the
  pre-existing 2,000,000-character row limit (nothing is created), identically before and after this change, so the 4.2 SHA rows for
  the Sleeper apply compare two copies of that refusal, not a completed apply. The row limit is unchanged.
- [x] 4.2a Save (D7) on the lane DB with the real repository: create and edit (with overrides), normal and Sleeper — the
  response with the projection read-back is byte-identical to the full read-back. Any field only the read-back supplied: stop.
- [x] 4.2b Run reads (D8) on the lane DB with the real code, before/after: a run's outputs, rows and run record unchanged with
  the root read without the schema; the stored `last_source_schema` bytes identical and the drift comparison result equal,
  over probe 9's edge corpus (`probe9-SleeperApplyStage.scala.txt`) and Sleeper. A spec pins the SQL type mapping to
  `canonicalizeLegacy` and `CanonicalWireValues` (fails when either side gains a value). The four parse-failure shapes: the
  run still FAILS as today (D8 shape flag, fallback to the full read; spec, red with the fallback removed). Log capture: the
  unknown-type WARN lines are the same before and after; if they cannot be, the PR names it as the one known difference.
  Anything else not identical: stop.
- [x] 4.3 Concurrency proof: 1.1's cases against the fixed code under the same heap; every run completes, is refused or waits; no
  OutOfMemoryError. Raw output saved verbatim, committed. Stop point C1. Stop any harness or fixture server by exact PID.
- [x] 4.4 Backend gates: the touched specs plus the source-read, REST, SQL and row-cap specs (`RowCapRunSpec`, `RowCapReadPathsSpec`,
  `SourceRowsDeadlockSpec`, `DefaultReadHeapSpec`, `LargeReadHeapSpec`, the flattening specs) in shards under the Bash timeout,
  `nice -n 19 sbt -J-Xmx3g`. Update `.claude/skills/helio-api-contract/SKILL.md` for the new refusals on the infer, refresh,
  create, config-edit and analyze routes.

## 5. Round-6 change requests (owner ruling 3d0003: no 7th design review; checked explicitly)

The evaluator and the final skeptic each check these four by name, with the spec that proves each and its red:
- [x] 5.1 CR1 (D3e): sibling units in one converse request take their claim without waiting. (Proved: SchemaUnitsConverseSiblingsSpec; red-evidence/stage6-converse-siblings-mutation.txt.)
- [x] 5.2 CR2 (3.5 (b)): the run-claim reds are on proposal, combined, and assistant pipeline/combined apply only.
- [x] 5.3 CR3 (D4, D4c, 4.2): random per-response marker asserted once; token-shaped string spec; combined apply nested array
  and both create/edit envelope arrays in the byte specs.
- [x] 5.4 CR4 (D8): a run whose stored schema does not parse still fails, as today (shape flag + fallback); the unknown-type
  WARN restored without a parse, or named in the PR as the one known difference.
- [x] 5.6 Driver ruling fceb4d (`split-held-transient`, D2): specs that (a) a Sleeper-sized apply passes on an empty injected
  pool sized like the real one, and (b) the build transient is released when building ends, failing against a variant that
  holds it. The PR states the two-wide-roots busy cost and names every `git commit -n` (CON-313) with the hook steps run by hand.
- [x] 5.5 PR body states plainly: pipeline create inside every apply still parses each root schema twice, uncharged
  (`PipelineCreateWrites.scala:104` and `:174` at this branch's HEAD, both `dataSourceRepo.findByIdOwned`; `:103/:171` at the base), so a
  real Sleeper-sized apply can still peak above the 352 MB pool through that path (about 389.8 MiB measured, probe 8); it
  and the other leftovers are follow-up candidates the driver files. (Written in the single FINAL PR-notes block of `files-modified.md`.)
