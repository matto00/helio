## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed commit: `ce024b6b6e63e4b2a8fd650fda04a4335fa0cd78` (base `792eedfc374f16c0d4e0d53023f97d35e6a11de1`, resolved live).
Gates were run in `WORKTREE_PATH` (CLEAN_WORKTREE not set).

### Phase 1: Spec Review — PASS

- AC1 (styled summary: what it is, its name, the fields that matter, before → after): met on all four screens. Dashboard and
  combined panel rows show the title, a plain type, the named Output, applied extras (`panelSummaryRows`) and the layout as
  words. Pipeline steps and sources are `<dl>`s from `summaryFields`. A patch-set update lists `changedFieldPaths` rows,
  nested paths included ("Config › Chart type").
- AC2 (noise hidden): `isHiddenField` drops bookkeeping and unknown `*Id` keys at every depth; reference keys are named, never
  printed as ids. The Mapping row and all nine inert panel fields are gone (`INERT_PROPOSAL_PANEL_FIELDS`).
  - I re-verified the nine against `schemas/dashboards/dashboard-proposal.schema.json`.
  - I also checked the backend: `FirstRunDashboardService.scala:115-117` says "a proposal panel's `chartType` is not consumed by
    the dashboard apply".
  - The stale-conflict banner names its targets.
- AC3 (raw JSON behind Show details): one shared `ReviewDetails`, built as D6 specifies: `aria-expanded`/`aria-controls`, not
  mounted while collapsed, `redactSecrets` applied, 44px expander. The patch set has one toggle per edit, with Before/After.
- AC4 (all four kinds): yes, and each is covered by its own jest file and by the e2e matrix.
- AC5 (shared formatter): the additions live in `shared/resourceNames/` (`fields.ts`, new `summaryFields.ts`, `ids.ts`) and stay
  framework-free (the existing import-line test passes).
- tasks.md: all items are checked and match the diff. No scope creep. No backend, schema or API change.
- helio-mcp `@deprecated` JSDoc is on exactly the four schema-deprecated fields.
- `CONSTRAINTS: []` in workflow-state.md, so there is nothing further to honour.
- D2a/HEL-2154: `PipelineProposalReviewPage.tsx` only adds `useAppSelector(selectStoreNameIndex)`, with no dispatch.
  - Live check on my dev server: the `/pipeline-proposals/review` requests were `/api/auth/me`, `/api/dashboards?include=shared`
    and `/api/connectors`. The connectors fetch predates this change.
  - No Outputs or sources list request.
- Red evidence: commit `636f60685` (red-run-jest.txt + red-run-e2e.txt) precedes the implementation commit `ce024b6b6`.
  - Jest red was genuine: 9 suites failed to compile against missing modules or props (intended new API), plus 7 behavioural
    failures in the two page "names" suites.
  - E2E red failed on the missing "Show details" button in all 16 tests.
  - The red commit carries only the `.txt` files, not the tests; C12 asks only for the output, so this is acceptable.
- Mutations: mutations.txt records (a)-(j), each red. I re-ran two myself in a detached scratch worktree, since removed:
  - The design's literal (b), "pass EMPTY_NAME_INDEX" at the page level, differs from the executor's variant. It turned
    `CombinedProposalReviewPage.names.test.tsx` red (2 failed). The dashboard page still names through `outputsById`, as
    designed.
  - (i), `bindingIssue` without the `outputsLoaded` guard, gave 5 failed (ProposalReview loading/idle/failed and two page
    tests).

### Phase 2: Code Review — PASS

Gates, all fresh runs by me:

| Gate | Result |
| --- | --- |
| `npm run lint` | clean, zero warnings |
| `npm run format:check` | clean |
| `npm run typecheck` | clean |
| `npm test` (root 134 suites / 1,377 tests; frontend 1,230 suites / 12,475 tests, lane DB exported) | all passed |
| `npm --prefix frontend run build` | ok |
| helio-mcp `tsc --noEmit` | ok |

- File lengths: every created or grown file is under 400 lines. The largest are `PatchSetReviewPage.undoCache.test.tsx` (343)
  and `PatchSetReviewPage.tsx` (302, was 287).
- DESIGN.md mechanical rules:
  - `ReviewDetails.css` uses only `--space-*`, `--text-*` and `--app-*` tokens and adds no new colours.
  - It uses the 44px `::after` expander, pinned by `ReviewDetails.css.test.ts`, and a `:focus-visible` ring.
  - Removed `PatchSetReview.css` rules (`__op`, `__diff*`, `__json`) have zero remaining references.
- Type safety: no `any`. DRY: the review-local `changedFields`, `formatFieldValue` and `jsonBlock` helpers were deleted in favour
  of the shared module. No dead code and no TODOs.
- Tests are meaningful: mutation-backed, and the e2e runs against the real backend on the real handoff path.

### Phase 3: UI Review — PASS

Servers: `start-servers.sh` on 7474/10381 with the lane DB exported, then `assert-phase.sh servers` PASS, then
`stop-servers.sh` STOPPED.

- `e2e/hel2042-proposal-review-summary.spec.ts`, my run: 16/16 passed. It covers four kinds × {390, 1280} × {light, dark}
  through the real assistant handoff with real seeded ids. Each test asserts:
  - no seeded id, timestamp, "Mapping", mapping text, `{"` or "not found" in the dialog's visible text;
  - Show details opens with Enter and closes with Space, and the region contains the raw id;
  - page and dialog `scrollWidth <= clientWidth`;
  - the `::after` expander is 44px at 390px.
- Screenshots I inspected:
  - `/home/matt/Development/helio/.concertino/runs/HEL-2042/evidence/e2e-evidence/HEL-2042/combined-dark-390.png`: named
    source "Existing data source: HEL-2042 feed …", "Conditions: amount >= 100", Output "Orders table", no ids.
  - `/home/matt/Development/helio/.concertino/runs/HEL-2042/evidence/e2e-evidence/HEL-2042/dashboard-light-1280.png`: Output
    named, "Column 1, row 1 · 6 × 4", no Mapping row.
  - `/home/matt/Development/helio/.concertino/runs/HEL-2042/evidence/e2e-evidence/HEL-2042/patch-dark-390.png`: "Update panel ·
    Orders (HEL-2042 review)" with "Title: Orders → Orders (HEL-2042 review)".
  - Also persisted:
    `/home/matt/Development/helio/.concertino/runs/HEL-2042/evidence/e2e-evidence/HEL-2042/pipeline-light-390.png`.
- Live MCP check, browser verified on port 7474:
  - Pipeline review (dev demo fixture) shows readable rows ("Columns: label string; value number"), no JSON.
  - Show details focused and opened with Enter: `aria-expanded=true`, the region shows the JSON, page overflow 0.
  - The only console error in the session was the expected signed-out `401 /api/auth/me` on `/register`.
  - My MCP user was deleted from `helio_hel2042` with `buildUserDeleteSql` by exact id.
- hel666 (requested by the orchestrator): `e2e/hel666-single-assistant-entry.spec.ts` is quarantined in `playwright.config.ts`
  `testIgnore` (HEL-951, follow-up HEL-960). That is why the executor saw no test lines.
  - I ran it through a scratch config that lifts only that one ignore: 2 failed, both before any review screen renders.
  - Test 1: `getByRole('button', {name: 'Open assistant'})` not found.
  - Test 2: `getByLabel('Message')` not found at `/chat`. It also needs a live model call.
  - These are the recorded quarantine reasons, unrelated to this diff. The review screens are covered instead by the hel2042
    spec on the same handoff path.

### Overall: PASS

### Change Requests

None.

### Non-blocking Suggestions

- `helio-mcp/src/apiTypes/panels.ts:146`: the `sort` doc comment still reads "derived into config.timelineOptions.sort". The
  schema says it is legacy and never applied. Since this PR edits the same interface, it could be corrected to match (D8 scoped
  the markers to the four deprecated fields, so this is optional).
- `PatchSetEditRow` create rows: a nested object such as `after.config` carrying `fieldMapping` reads "Config: an object". That
  is the D1 fallback; `describeCreate` covers the main output case. A deeper reading could come later.
- E2E combined: it asserts `/existing data source/i`, which also matches the unnamed form. It does not prove the source name on
  the combined real path; the jest page test does. Asserting `feed.sourceName` for `kind === "combined"` would close that gap.
- Evaluator housekeeping: my first hel666 attempt let Playwright create `/home/matt/Development/helio/test-results/` in the main
  checkout (gitignored). I removed exactly those paths: two hel666 result folders and `.last-run.json`.
