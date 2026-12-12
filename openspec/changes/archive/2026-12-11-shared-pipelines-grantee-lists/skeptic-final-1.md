## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `65cc292a44a387c987f8514c19e6ef8750127485`, which merges origin/main `9d832e1b7` into the executor's commits
7c0b0136b..0658e5a85. The base was resolved live by `resolve-review-base.sh` and is `9d832e1b78c4778400920566f6b2b88469d37f66`.
Scope: shared pipelines only. Sources are HEL-2092 (owner ruling, C1).

### What I verified (with evidence)

- **Merge delta.** `git diff 0658e5a85 HEAD` outside archived change dirs touches only `.github/workflows/ci.yml`,
  `MISTAKES.md`, `e2e/README.md`, `e2e/shard-weights.tsv`, `openspec/specs/e2e-ci-sharding/spec.md`,
  `playwright.config.ts` (comment only) and `scripts/e2e-shard/reports.mjs`. No backend or frontend source changed. The new
  e2e spec is not in `shard-weights.tsv`, and `partition.mjs:25` gives an unknown file the median weight, so it still
  gets a shard.
- **AC1, grantee sees shared pipelines marked, with Move to and drag.**
  - Server: `PipelineRoutes.scala` passes `include=shared` to `PipelineService.listForCaller`, which calls
    `PipelineRepository.listVisibleSummaries`. Any other `include` value is `400`.
  - Client: `getPipelines` sends `include: "shared"`. `PipelineListTable.tsx` derives `isShared` through the fail-closed
    `pipelineListRole`, shows the badge and "(Shared)", and hides Share and Delete.
  - `ResourceContextList.tsx` shows the badge and "(Shared)". `usePickerSelection.ts` gives shared items the subtitle
    "Shared".
  - Fresh e2e run on HEAD (`hel2077-shared-pipeline-lists` + `hel2035-resource-folders`, 2 workers, lane DB, ports
    7509/10416): **17 passed**, 22 throwaway users deleted.
- **AC2, filing affects only the grantee's own folders.**
  - `PipelineSharedListRlsRoutesSpec`, "leave the owner's filing and the pipeline row unchanged": the pipeline's
    name, owner_id, updated_at and tag are equal before and after, and the owner's assignment is still only `finance`.
  - The e2e asserts the same through the API: the owner's folders are `["Finance"]` and their assignment is unchanged.
- **AC3, access re-checked per request, revoke and stranger proven under RLS.**
  - Step 1 of `listVisibleSummaries` runs on `ctx.withUserContext`. It uses a left join on the caller's own named grant
    (`editor`/`viewer`) plus an explicit `owner_id = caller OR grant` predicate.
  - Step 2 runs on `withSystemContext` for exactly the step-1 id set; an empty set skips it.
  - The RLS spec asserts `rolsuper=false` and `rolbypassrls=false` for the app role. It covers owner, viewer, editor,
    revoked, stranger (C), public-only grant, self-grant dedupe, tag, `400`, owner-folder privacy and revoked filing.
  - The BYPASSRLS spec covers the predicate-only guard.
  - I re-ran `testOnly com.helio.api.routes.pipelines.PipelineShared* com.helio.api.routes.folders.*` with
    `nice -n 19 sbt -J-Xmx3g`: **5 suites, 50 tests, 0 failed**. Embedded Postgres started, so the tests actually ran;
    the cache hits were compilation only.
  - The evaluator's mutation logs (`eval1-mut-a.log`: 2 failed, BYPASSRLS spec only; `eval1-mut-b.log`: 5 failed, both
    specs) contain real ScalaTest FAILED lines that match the C4 claims.
- **No field beyond the single-pipeline read.** The list and `findSummaryByIdShared` both build the item with
  `summaryQuery` + `rootsByPipelineId` + `rowToSummary` + `toSummaryResponse`. The only added key is `accessRole`. The
  seam fixture shows nothing about other grantees.
- **AC4, schema and seam fixtures.**
  - `pipeline-summary.schema.json` adds the `accessRole` enum. `check:schemas` is green.
  - `PipelineSharedListSeamSpec` (in my 50-test run) compares `shared-list-response.json` with what the real route
    writes and validates each item against the schema.
  - On the client, `pipelineService.sharedList.test.ts:22` reads the same file.
- **Owned-only readers (C2).** I grepped every reader of `state.pipelines`. The seven non-list readers use
  `selectOwnedPipelines`. `usePipelineOwnership` looks up `ownerId` by id, so it stays correct for shared items.
  `App.tsx` and `usePipelineOwnPipeline` never read `items`. The default route and `listSummaries` are untouched.
- **Frontend gates on HEAD.**
  - 22 targeted jest suites (180 tests) passed. These include the new tests and the `DashboardChipRow.css` parity test.
  - `npm run typecheck` and `npm run lint` are clean.
- **UI judgment (DESIGN.md).** I read screenshots that my own e2e run captured from the running app.
  - At 1280 in both themes, the "SHARED" pill in the table and in the side list matches the dashboard list's shared
    pill: same `--app-accent-dim`/`--app-accent-text`, mono micro uppercase, `--app-radius-sm`. It sits inline after the
    name with `--space-2` spacing.
  - The grantee's own folder and Unfiled grouping look like the HEL-2035 owner view. Share and Delete are absent, and
    Move to opens the standard picker.
  - At 390 the name wraps with the badge below it, in the table's established phone layout.
  - The phone sheet lists the shared pipeline with the subtitle "Shared", like the dashboard sheet.
  - The side-list badge reuses `.dashboard-list__shared-badge`. Its CSS loads eagerly, because
    `ContextListBody.tsx:2` imports `DashboardList` statically.
  - Persisted screenshots:
    - `/home/matt/Development/helio/.concertino/runs/HEL-2077/evidence/e2e-evidence/HEL-2077/overview-dark-1280.png`
    - `/home/matt/Development/helio/.concertino/runs/HEL-2077/evidence/e2e-evidence/HEL-2077/overview-light-1280.png`
    - `/home/matt/Development/helio/.concertino/runs/HEL-2077/evidence/e2e-evidence/HEL-2077/move-to-light-1280.png`
    - `/home/matt/Development/helio/.concertino/runs/HEL-2077/evidence/e2e-evidence/HEL-2077/move-to-light-390.png`
    - `/home/matt/Development/helio/.concertino/runs/HEL-2077/evidence/e2e-evidence/HEL-2077/phone-sheet-light-390.png`
- No claim in this report depends on mtime ordering.

### Verdict: CONFIRM

### Non-blocking notes
- `PipelineListTable.css:123-138` adds a fourth copy of the shared pill. The HEL-1782 parity test does not cover it, so
  it should be added there, or the existing class reused as `ResourceContextList` does. Reusing
  `.dashboard-list__shared-badge` from `app/shell` is a cross-feature class coupling. A shared pill class would be
  cleaner.
- At 390 px, the Move to picker row renders at the left edge of the horizontally scrolled table, while its trigger is at
  the right edge (see `move-to-light-390.png`). This layout predates the change: HEL-2035's `FolderedTableBodies` is
  untouched here. It is worth its own polish ticket.
- `SharedPipelineSeeds` uses the pipeline id as the root id, so the seam fixture cannot catch a client that confuses a
  root id with a pipeline id.
- The `PipelineSharedListSeamSpec` doc names `pipelinesThunks.test.ts` as the client half, but the reader is
  `pipelineService.sharedList.test.ts`.
