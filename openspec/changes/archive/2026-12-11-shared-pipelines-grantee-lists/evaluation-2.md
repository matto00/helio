## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `2338d9f10ffb79fe9710d6434dfe366efd4268ef`; base `9d832e1b7` resolved live by `resolve-review-base.sh`.
Cycle-2 delta since the cycle-1 PASS (`0658e5a85`): merge `65cc292a4` of main (CI/e2e sharding only:
`.github/workflows/ci.yml`, `MISTAKES.md`, `e2e/README.md`, `e2e/shard-weights.tsv`, `playwright.config.ts`,
`scripts/e2e-shard/reports.mjs`, `openspec/specs/e2e-ci-sharding/spec.md` plus an archived change; no backend or
frontend source) and `2338d9f10` (folded-in tasks 5.1-5.4). All results below are from my own fresh runs.

### Phase 1: Spec Review — PASS
Issues: none.
- 5.1 (pill cannot drift): route A taken. `DashboardChipRow.css.test.ts` now compares `.pipeline-list-table__shared-badge`
  against `.dashboard-list__shared-badge`. Only `display` and `vertical-align` are added to the layout-exempt list (with
  the existing `flex-shrink` and `margin`). The visual declarations (padding, radius, background, colour, font family,
  size, weight, letter-spacing, transform) are compared.
- 5.2: the `PipelineSharedListSeamSpec` doc comment names `pipelineService.sharedList.test.ts`.
- 5.3a-d: `SharedPipelineSeeds.pipeline` mints a separate root id, and `rootOf` reads it back. The seam `ids` map has
  `{{ROOT_OWN}}`, `{{ROOT_VIEWER}}` and `{{ROOT_EDITOR}}`; the fixture carries them. The client test asserts each
  `roots[0].id` equals its root placeholder and differs from the item `id`.
- 5.4: the service `fetchPipelines()` is removed (and its now-unused `Pipeline` type import). The 52 removed lines are all
  `fetchPipelines` keys in mocks of `services/pipelineService`: 50 inside `jest.mock(".../services/pipelineService")`
  blocks, plus the two `pipelineServiceMock()` factories that feed those mocks. The `fetchPipelines` thunk in
  `pipelinesSlice.ts` and its mocks are untouched.
- Constraints C1-C4 still honoured; the cycle-2 diff adds no source, policy or list-route change.

### Phase 2: Code Review — PASS
Issues: none.
- Spot-reproduced both recorded reds in a throwaway detached worktree at HEAD (node_modules hardlink-copied; worktree
  removed afterwards, delivery worktree never modified):
  - 5.1: `PipelineListTable.css` `font-size: var(--text-micro)` changed to `var(--text-sm)`. The parity test fails on
    exactly that declaration.
  - 5.3d: production `normalizePipelineSummary` given `roots: wire.roots.map((r) => ({ ...r, id: wire.id }))`.
    `pipelineService.sharedList.test.ts` fails with `{{ROOT_*}}` expected and `{{PIPELINE_*}}` received.
  - Together: 2 failed, 9 passed. Unmutated, both files are green inside the full jest run.
- Seam fixture: `PipelineSharedListSeamSpec` run with `HEL2077_WRITE_FIXTURE` explicitly unset passes, and
  `git status` stays clean afterwards. The committed fixture equals what the real route writes with distinct root ids.
- Gates:
  - `npm run lint` and `format:check` pass.
  - `npm run typecheck`, `check:schemas`, `check:openspec` and `check:e2e-types` pass.
  - `npm --prefix frontend run build` succeeds.
- `npm test`: root 130 suites / 1339 tests, frontend 1174 suites / 11970 tests, all passed.
- Backend: `SharedPipelineSeeds` is used only by the three `PipelineSharedList*` specs, and the merge touched no backend
  code. I ran `testOnly com.helio.api.routes.pipelines.PipelineShared* com.helio.api.routes.folders.*` (with
  `timeout 590`): 5 suites, 50 tests, 0 failed, 0 aborted.
- File length: no file grown past ~400 lines.

### Phase 3: UI Review — PASS
- The cycle-2 UI change is test-only (the CSS rule is unchanged), so I did not repeat the manual browser review.
  Cycle 1 covered the marker, actions, keyboard Move to, breadcrumb, phone sheet, both themes and all four breakpoints.
- Because main was merged (`playwright.config.ts` and the sharding scripts changed), I re-ran the e2e on lane servers
  (7509/10416, lane `DATABASE_URL`, 2 workers): `e2e/hel2077-shared-pipeline-lists.spec.ts` +
  `e2e/hel2035-resource-folders.spec.ts`, 17/17 passed. Teardown deleted all 22 recorded throwaway users. I stopped the
  servers afterwards.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
None.
