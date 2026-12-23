## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `6d1aa6be66338d41544772a27d7b31c978bcb724` against the live base `4f50199c2b88e85197c31e4825711aa8fe3b555a`, which is origin/main (HEL-2227) as resolved by `resolve-review-base.sh`. The diff touches only `backend/**` and `openspec/changes/charge-create-root-schema-reads/**`. Every gate below is my own fresh run. Evidence is persisted under
`/home/matt/Development/helio/.concertino/runs/HEL-2238/evidence/.concertino/scratch/HEL-2238/eval1/` (called `EV/` below).

### Phase 1: Spec Review — PASS

- **AC (no uncharged full parse on the apply path, plus a heap proof at the HEL-2215 test heap): met.** My own runs at `-Xmx1536m`, 256 MiB of other live data and the production pool, using the synthetic 656,710 x 16-char stored root:
  - existing root + rename + Output, on main (red commit 377424b2c): **370.2 MiB** peak, ratio 2.40 against the 154.4 MiB claim (`EV/heap-main-existing.evidence.txt`).
  - the same scenario at HEAD: **83.8 MiB**, ratio 0.54, 201, `refusedByPool=false` (`EV/heap-existing.evidence.txt`).
  - inline REST root at HEAD: **258.5 MiB**, 422 on the row-width guard (the same outcome as main), `refusedByPool=false` (`EV/heap-inline.evidence.txt`).
  - These agree with the executor's 355.4 / 83.7 / 289.7 MiB to within run-to-run noise.
- **C1 holds.** The fixed path's peak x1.10 is 92 MiB, under its 154.4 MiB claim. The projected-read estimate x1.10 is 169.8 MiB, under 352 MiB. Neither Sleeper apply is refused on an empty pool. No HEL-2215 limit, pool size or heap value changed (`git diff` touches no `SourceReadLimits`, `SchemaReadLimits` or pool constant).
- **C4 holds.** My inline-root peak (258.5 MiB) is under main's 319.6 MiB, so no regression. `measurements.md` states the f127f1 ruling with its numbers and says plainly that the figures come from a synthetic row, not the real reply. `files-modified.md` "For the PR body" carries the same two statements for the PR.
- **Spec delta, scenario by scenario.** Each scenario's evidence is named; all of them are green in my shards.
  - Simple create; create with steps and no Outputs: `StoredRootReadCountsSpec` gives Counts(0,0) (main gave 2 full parses).
  - Create with Outputs over an existing root: Counts(0,1). `StoredRootClaimSpec` "granted" shows pool peak >= estimate and the pool back at 0.
  - Sleeper existing root on an empty pool: heap run, 201.
  - Pool full at create: `StoredRootClaimSpec` busy case, 503, nothing left behind, pool restored.
  - Proposal apply: Counts(0,2) (dry run plus create; resolve reads none).
  - Patch-set preview and apply: Counts(0,1) and (0,2). Both routes are also in the claim matrix.
  - Apply that created its own wide root: Counts(0,0) (passed through), with the inline heap run at scale.
  - Inline SQL root plus a wide existing root on a busy pool: `StoredRootHoldAndWaitSpec`.
  - Two roots over capacity: the too-wide case, 422, in all seven routes.
  - Unrecognised stored type: `StoredSchemaProjectedReadSpec`, equal to the whole parse, `no-such-type` read as `string`, through the shared `schemaFieldOf`.
  - Root not owned: `StoredSchemaProjectedReadSpec`, plus the existing route not-found specs, all green.
- **Tasks:** all ticked, and they match the code. The 1.5 leftover list (secondary schemas, `StepReferenceChecks:98`, `attachRoot`, `FirstRunDashboardService.build`, analyze-proposal, `schemaAtNode` via `PatchSetOutputResolvers:143`, and the HEL-2239/2240 sites) is in `files-modified.md`.
- **Constraints C1–C4:** honoured. No migration. No HEL-2227 or HEL-564 file is touched beyond a clean merge (`git show --cc 6d1aa6be6` has no combined hunks, so no hand-resolved conflict). The shared HEL-2215 helpers changed are named: `schemaFieldJsonFormat.read` is factored into `schemaFieldOf`, and `CreateSourceEnvelope` gains `Created`.
- **Scope:** inside the ticket and design. One extra change: secondary-schema projection is now skipped when there are no Outputs. It is in the design (D1, skeptic-design-5 note) and documented in `files-modified.md`.

Issues: none blocking.

### Phase 2: Code Review — PASS

**Gates (fresh, `nice -n 19 sbt -J-Xmx3g`, `HELIO_TEST_JVM_XMX=2g`, `SBT_OPTS=-J-Xmx3g`, lane DATABASE_URL exported):**

- **Full backend suite, 8 shards.** Each shard is an explicit FQCN list. Together they cover all 1,347 suite classes, checked by a `diff` of the union against the full class list.
  - Results: 778 + 483 + 1612 + 1224 + 990 + 2953 + 4492 + 2140 = **14,672 succeeded, 0 failed**.
  - api.* ran after the merge: shards A00, A01, B00, B01.
  - Logs: `EV/shard-{A00,A01,B00,B01,S00,S01,R00,R01}.txt`.
  - The 23 canceled tests are all env-gated measurement harnesses, `StoredRootHeapSpec` among them.
- **The executor's DataSourceRoutesRowsAppendSpec claim: verified, and it is not caused by this diff.**
  - Run as one package group (`testOnly com.helio.api.routes.sources.*`), "apply display name overrides to the committed DataType" fails with `None was not equal to Some("Identifier")` both at HEAD (`EV/pkg-sources-branch.txt`) and on origin/main 4f50199c2 in a detached scratch worktree (`EV/pkg-sources-main.txt`). Both runs: 321 passed, 1 failed.
  - The same spec passes in the full api shard B01.
  - So the failure depends on the order or grouping of suites and already exists on main.
- **Red files, re-run myself on 377424b2c:** 18 of 19 examples fail exactly as committed (`EV/red-rerun.txt`).
  - Counts: (2,0), (2,0), (2,0), (1,0), (4,0), (4,0), (2,0), (4,0), (3,0), matching `t11-counts-main.txt`, including the patch-set apply 4 and preview 3 that were counted on main.
  - All 9 claim examples fail, matching `t12-claims-main.txt`.
- **Mutations**, applied with `git apply` in a throwaway detached worktree at HEAD (since removed):
  - drop the claim: 16 red (`EV/mut-drop-claim.txt`)
  - drop the release: 20 red, pool left at 7,173,576 bytes (`EV/mut-drop-release.txt`)
  - drop the pass-through: 2 red, Counts(0,1) (`EV/mut-drop-passthrough.txt`)
  - restore a full parse in `checkRootsReadOnly`: 7 red, Counts(1,·) (`EV/mut-full-parse.txt`)
  - Every mutation turns a spec red.
- **Other checks:** `npm run check:scala-quality` is clean (soft warnings only). `npm run check:openspec` is clean. Prettier passes on the changed md files.
- **File length:** no file this diff creates or grows passes ~400 lines. The largest are `PipelineService.scala` (380 -> 382), `PipelineAnalyzeService.scala` (366 -> 373), `DataSourceRepository.scala` (345 -> 355), `SourceService.scala` (341 -> 349) and `PipelineApplyProposalSpecBase.scala` (280 -> 301). All new files are 154 lines or fewer.
- **Skipped hooks (CON-185):** all four non-merge commits used `-n` and say so and why in their messages (the eslint failure in the rendered CON-313 scripts), naming the hook steps that were run by hand. The merge commit was clean. My fresh gate run covers the content.

**Code:**

- **Ownership-only reads.** `findByIdOwnedWithoutSchema` runs in user context with an explicit `owner_id` predicate and the HEL-2215 `withoutSchema` projection, so it follows the ACL triad and the DbContext rules. It is used at all six D1 sites. The DataSource objects it returns flow only into `createAction` and `toSummaryResponse`, which read id and name; no `inferredSchema` is read in `persistence/pipelines`.
- **Projected read.** A forward-only cursor with fetch size 2000 inside `withUserContext`'s transaction, folded into a `VectorBuilder`, with the `Grew` guard and the shared `schemaFieldOf`. It is equal to the whole parse in the spec, including legacy, unknown and odd nullable values and a 5,000-entry order. The precount's shape check matches every way `schemaFieldJsonFormat` can fail.
- **`StoredRootSchemas`.** Distinct ids, one summed estimate, too-wide before any claim, one `RowsHold.claim` taken last, `transform`-based close on every outcome. On create the hold is released before the in-request run starts, so it never holds and waits against the run engine's claim.
- **Pass-through.** It sits beside the response, not in it; the `CreateSourceResponse` JSON is unchanged.

Issues: none blocking. Minor items are listed under Non-blocking Suggestions.

### Phase 3: UI Review — N/A

No changed file matches `frontend/**`, `backend/src/main/scala/routes/ApiRoutes.scala`, `schemas/**` or `openspec/specs/**`. The only openspec change is under `openspec/changes/`.

### Overall: PASS

### Change Requests

None.

### Non-blocking Suggestions

- `DataSourceRepository.scala:187`: the `SchemaParseCounters` scaladoc links `[[DataSourceReadOps.readSchemaProjected]]`, which does not exist. The method is `DataSourceStoredSchemaOps.readStoredSchemaProjectedOwned`. Fix the link; it is a one-line doc edit.
- `DataSourceRepository.scala:191-192`: the counters are public `@volatile var` hooks on a public object, so any code can reassign them in production. Design D4 called for package-private counters. Consider `private[helio]`, or document why they are public. (Specs in `api.routes.*` set them, which is probably why they are not package-private.)
- `StoredRootHoldAndWaitSpec.scala:49`: `try await(...) finally ()` has an empty `finally`. Drop the `try`/`finally`.
- `StoredRootClaimSpec`: the too-wide and busy examples check the status, cleanup and pool, but not "before any list is read". Asserting `projectedReadHook` stays at 0 in those examples (as `StoredRootReadCountsSpec` does) would pin that clause of the spec. Today the code guarantees it by structure (`readAll` runs only after a granted claim), and the drop-claim mutation catches the busy half.
- PR body (not opened yet): besides the C4 and synthetic-row statements and the badly-shaped-list behaviour change already drafted in `files-modified.md`, state the `-n` commits and their reason. Name the DataSourceRoutesRowsAppendSpec package-group failure as pre-existing on main 4f50199c2, with both `EV/pkg-sources-*` logs.
- Follow-up candidate (name only, not filed): DataSourceRoutesRowsAppendSpec "apply display name overrides to the committed DataType" fails whenever `com.helio.api.routes.sources.*` runs as one group, on main as well. It looks like order or shared-state dependence between suites. It is not caused by this diff.
