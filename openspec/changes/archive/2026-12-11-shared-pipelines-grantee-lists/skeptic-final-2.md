## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD `2338d9f10ffb79fe9710d6434dfe366efd4268ef`. I resolved the base live with `resolve-review-base.sh` (`9d832e1b78c4778400920566f6b2b88469d37f66`) and diffed `BASE...HEAD`.
Scope: shared pipelines only. Sources are out of scope (HEL-2092, C1), and HEL-2094..2097 are separate tickets.

### What I verified (with evidence)

- **Access is decided per request, on the caller's own context.**
  - `PipelineRepository.listVisibleSummaries` step 1 runs under `ctx.withUserContext`. It left-joins only the caller's own named `editor`/`viewer` grant (`granteeId === uid`, so a public grant with a NULL grantee never matches) and keeps a row only when `ownerId === uid` or that grant exists.
  - Step 2 runs on the system pool for exactly the ids step 1 returned, and an empty set skips it.
  - `GET /api/pipelines` without `include` still calls the untouched `listSummaries` (C2). Any other `include` value returns 400.
- **RLS harness, run fresh by me.** Command: `timeout 590 nice -n 19 sbt -J-Xmx3g "testOnly com.helio.api.routes.pipelines.PipelineShared* com.helio.api.routes.folders.*"`, with `HEL2077_WRITE_FIXTURE` unset. Result: 5 suites, 50 tests, 0 failed. Embedded Postgres started, so the tests really ran.
  - The role check asserts `rolsuper=false` and `rolbypassrls=false`.
  - Covered: owner, viewer, editor, revoked grantee, stranger C, a public-only grant, the self-grant dedupe, the tag filter, the 400, and the default list staying owner-only.
  - Folder privacy: the owner's folder id and name appear in neither the grantee's folder list nor their pipeline list.
  - A revoked grantee loses both the list row and their filing, and the owner's assignment is unchanged.
  - When a grantee files a pipeline, the pipeline's name, owner_id, updated_at and tag are byte-equal before and after, and the owner's filing is unchanged.
  - The BYPASSRLS spec covers the predicate-only guard (C4).
- **No field beyond the single-pipeline read.** The list item is built from the same `summaryQuery` + `rootsByPipelineId` + `rowToSummary` + `toSummaryResponse` as `findSummaryByIdShared`. The only addition is `accessRole`.
- **Schema and seam.**
  - `pipeline-summary.schema.json` adds the `accessRole` enum under `additionalProperties: false`. `npm run check:schemas` passes.
  - The seam spec passed in my run with the write flag unset. `git status` shows no fixture change, so the committed fixture equals what the real route writes.
- **Fold-ins.**
  - 5.1: `DashboardChipRow.css.test.ts` compares `.pipeline-list-table__shared-badge` with `.dashboard-list__shared-badge` (in `DashboardList.rows.css`, reached through `readCssWithImports`). Only `display` and `vertical-align` were added to the layout-exempt list. Every visual declaration is compared, so a `font-size` mutation goes red, as `red-run-5.1-pill-parity.txt` records.
  - 5.2: the doc comment names `pipelineService.sharedList.test.ts`.
  - 5.3: `SharedPipelineSeeds.pipeline` mints a separate root id, `rootOf` reads it back, and the fixture carries `{{ROOT_EDITOR}}`, `{{ROOT_VIEWER}}` and `{{ROOT_OWN}}`. The client test asserts `roots[0].id` against those placeholders and `!== id`. A production `normalizePipelineSummary` id swap therefore yields `{{PIPELINE_*}}` and fails, as `red-run-5.3d-root-ids.txt` records and the evaluator reproduced. I confirmed the logic by reading the code; I did not re-mutate.
  - 5.4: `fetchPipelines()` is gone from `pipelineService.ts`, with no remaining reference in `services/`. Typecheck is green and the thunk is untouched.
- **Readers that should see owned pipelines only.** I grepped every reader of `state.pipelines`.
  - The palette, recents, the output picker and onboarding use `selectOwnedPipelines`.
  - `usePipelineOwnership` compares `ownerId`, which is the real owner on a shared item, so it correctly returns false.
  - The picker subtitles shared items "Shared".
- **Gates on HEAD (fresh).**
  - Targeted jest: 20 suites, 170 tests passed.
  - `features/pipelines/` jest: 318 suites, 3614 tests passed.
  - `npm run typecheck` and `npm run lint` are clean.
  - `e2e/hel2077-shared-pipeline-lists.spec.ts` on lane servers 7509/10416 with the lane `DATABASE_URL` and 2 workers: 5/5 passed, and the 10 throwaway users were deleted.
- **UI judgment against DESIGN.md.** I looked at the screenshots captured by my own e2e run against the running app.
  - At 1280, light and dark: the "SHARED" pill in the table and the side list uses the dashboard badge tokens (`--app-accent-dim` / `--app-accent-text`, mono micro uppercase, `--app-radius-sm`) and sits `--space-2` after the name.
  - Share and Delete are absent on the shared row, and Move to opens the standard picker in dark.
  - At 390, the badge wraps under the name, consistent with the table's phone layout.
  - The dark phone sheet shows the "Shared" subtitle the same way the dashboard sheet does.
  - Light and dark are at parity. The side-list badge CSS loads eagerly because `ResourceContextList.tsx` imports `DashboardList.css`.
  - Persisted evidence:
    - `/home/matt/Development/helio/.concertino/runs/HEL-2077/evidence/e2e-evidence/HEL-2077/overview-light-1280.png`
    - `/home/matt/Development/helio/.concertino/runs/HEL-2077/evidence/e2e-evidence/HEL-2077/overview-dark-1280.png`
    - `/home/matt/Development/helio/.concertino/runs/HEL-2077/evidence/e2e-evidence/HEL-2077/move-to-dark-1280.png`
    - `/home/matt/Development/helio/.concertino/runs/HEL-2077/evidence/e2e-evidence/HEL-2077/overview-light-390.png`
    - `/home/matt/Development/helio/.concertino/runs/HEL-2077/evidence/e2e-evidence/HEL-2077/phone-sheet-dark-390.png`
- No claim here rests on mtime ordering. I stopped the servers with `stop-servers.sh`.

### Verdict: CONFIRM

### Non-blocking notes
- `ResourceContextList` reuses `.dashboard-list__shared-badge` across features, while `PipelineListTable` keeps its own copy, now guarded by the parity test. A single shared pill class would be cleaner later.
- The default (owner-only) list now carries `accessRole: "owner"` on every item, including for helio-mcp callers. The field is additive and allowed by the schema.
