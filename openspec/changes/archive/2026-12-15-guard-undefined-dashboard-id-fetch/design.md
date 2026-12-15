## Context

**The bug was NOT reproduced and its cause is unknown.** The owner waived AC1 and AC3 on 2026-12-15 (see ticket.md). This
change ensures only that such a request can no longer leave the client through the guarded call sites.

Matrix tried, with a request recorder and an XHR/fetch stack trap, all clean (desktop 1280 and phone 390 unless noted):
cold load and reload of a dashboard; cold Home and a card click; cold `/dashboards`; tab and chip switching with
back/forward; dashboard to `/pipelines` and back; ask drawer (desktop) and ask sheet (phone), including ask, navigate,
back; panel-creation modal; tab close (desktop); phone switch dialog; a zero-dashboard account creating its first
dashboard; deleting the last open dashboard (desktop); a server-deleted dashboard id; first-run CSV and template; Home
key-number and recently-changed links; `/patch-sets/review`; the anonymous share viewer.
**Untested:** assistant proposal apply (needs a model key), a share viewer with an expired or invalid token, and the
ask-plus-navigation timing of HEL-2053's check (never recorded). Logs: `.concertino/runs/HEL-2135/evidence/probe*.txt`.

**Unproven lead:** `dashboardsSlice` copies `action.payload.id` / `action.payload.dashboard.id` into
`selectedDashboardId` unchecked (about lines 347, 373, 380, 384). A response without an id would select `undefined`, and
`useAppShellLifecycle` checks only `=== null` before fetching. Nothing shows this is what happened in HEL-2053's check.

Raw `/api/dashboards/${id}` sites (tests excluded; the executor re-greps after every merge from main): `panelService`,
`panelStatusService`, `outputHistoryService`, `insightService`, `provenanceService`, `askService` (panel route only),
`publicDashboardService` (6), `shareTokenService` (3), `dashboardFolderService`, `dashboardService` (7).

## Goals / Non-Goals

**Goals:** refuse a missing id before the network at every site; handled UI on refusal; a lasting static check.

**Non-Goals:** explaining the original sighting; HEL-2144; an e2e (no path is known to drive).

## Decisions

### D1. `dashboardApiPath(dashboardId, ...segments)`

In `features/dashboards/services/dashboardApiPath.ts`, with `isRealDashboardId`. Throws `MissingDashboardIdError` for
`undefined`, `null`, `""`, `"undefined"`, `"null"`; otherwise returns the same path as today. The service functions are
async, so the throw is a rejection and existing error handling applies. An axios interceptor was rejected: it hides the
caller and cannot be linted.

### D2. `fetchPanels` condition, reported

`condition` returns false for a missing id and logs one `console.error` naming it. No `pending`/`rejected` fires, so the
panels already held are untouched.

### D3. A missing id never becomes the selection or a list row

D2 alone is unsafe. With `selectedDashboardId === undefined`, `usePanelListZoom` throws a TypeError on render (desktop, zoom
not changed since mount; seen in the red run). Where that branch is not reached (a phone, or after a local zoom change)
`derivePanelListGates` gives a skeleton that never ends from `idle`, and a blank area from `succeeded` with another
dashboard's items held. So every `dashboardsSlice` write of `selectedDashboardId` (nine) normalises a missing id to
`null`, the state the shell already handles (no fetch, "No dashboard open"). Widening each `=== null` check was rejected:
there are dozens of readers. The normaliser lives in `dashboardsSliceHelpers.ts`.

A response with no id must not enter the dashboard list either. `DashboardListRow` compares
`actionError?.dashboardId === dashboard.id`, which is `undefined === undefined` for such a row, then reads a property of
`null`; the rail is outside every ErrorBoundary, so the whole app unmounts (evaluation-1, reproduced 4 of 4). So
`upsertDashboardById` ignores a dashboard with no real id, and the dashboard thunks log the refusal. The
combined-proposal and first-run paths upsert without those thunks and log nothing, but they end in a handled state. An earlier version of this design
wrongly accepted the row as merely unusable.

### D4. Refusals elsewhere

For each other guarded service the executor checks that a rejection ends in that caller's existing error state, not a
permanent loading state, and lists caller and outcome in this file. A caller that would load forever is fixed here.

Checked 2026-12-15 (the builder throws inside an async service function, so every caller sees an ordinary rejection):

| Caller | Outcome on a refused id | Loads forever? |
| --- | --- | --- |
| `fetchPanels` thunk | `condition` returns false: no action, state untouched, one `console.error` (D2) | no |
| `panelStatusStore.read` -> `fetchDashboardPanelStatus` | rejection handler clears `inFlight`, keeps the last snapshot, next tick retries (and is refused again) | no |
| `useOutputHistory` / `outputHistoryCache.loadHistory` -> `fetchPublicOutputHistory` | a rejected load is evicted from the cache; the hook shows its existing error/empty state | no |
| `PanelCardBody` status refresh -> `fetchPublicOutputHistory` (via `refreshHistory`) | rejection handled by the cache; nothing replaced | no |
| `useInsight` -> `fetchPublicPanelInsight` | rejection sets `error` and ends `loading` | no |
| `CitationChip` / `ProvenanceTrigger` -> `fetchPublicProvenance` | `provenanceCache` evicts the rejected load; the popover shows its `error` state | no |
| `askService.askPanel` | rejection reaches the ask UI's existing failure path | no |
| `publicDashboardService` (panel list, form schema, rows, output meta, filter capabilities, distinct values) | callers are thunks/hooks with existing rejected states | no |
| `shareTokensSlice` (list/create/revoke) | `createAsyncThunk` rejects; the dialog's existing error state | no |
| `dashboardFoldersSlice.moveDashboardToFolder`, `dashboardsSlice` rename/appearance/delete/layout/duplicate/export thunks, `useStoredLayoutRepair` | thunk rejected; `useStoredLayoutRepair` logs a `console.warn` | no |
| `useShelfContent` (home shelf) -> `fetchPanels` service | `.catch(() => null)`: the shelf shows its existing "failed" state | no |
| `PatchSetReviewPage` DEV-only demo -> `fetchPanels` service | the demo loader rejects; DEV-only, reaches the page's existing error state | no |

No caller needed a fix. The list/rail callers were the exception found by evaluation: an id-less response used to add a row (D3).

### D5. Lint selector

Add to the EXISTING `no-restricted-syntax` array (a new block replaces it) a selector for a TemplateLiteral whose first
quasi is `/api/dashboards/` followed by an expression, with NO `httpClient` exemption. The builder takes one reasoned
`eslint-disable-next-line`. `askService.ts`'s disable region is narrowed to its `/api/outputs` line. Add must-report and
must-not-report cases to `check-api-url-guard.mjs`. The new must-report cases use an `httpClient` or `apiUrl()` argument
(a `fetch` case is already reported by the old selector). A new selftest mutation removes only this selector and compares
the FULL set of failing case names with the new cases; `redOn`'s one-substring check cannot prove that.
Existing mutation (f) keeps only selectors containing `:has(> TemplateElement`, so it must be changed to keep the new
selector too, and the new selector must not contain that text or mutation (g) would remove it.

Known gaps, not reported: a prefixed template passed to `httpClient` (`${base}/api/dashboards/${id}`), an interpolated
earlier segment (`/api/${kind}/${id}`), no slash before the expression (`/api/dashboards${suffix}`), a path built with
`join` from pieces with no `/api` prefix, and code in an `eslint-disable` region. Ordinary string concatenation is already reported by the old selectors.

## Gate-Chain Implications Checklist

`.husky/pre-commit` already runs `scripts/check-api-url-guard.mjs` and `scripts/check-api-url-guard.selftest.mjs`; only
their contents change.

- **What does it execute?** The check loads ESLint's Node API through `createRequire` on the repo root's `package.json` (the nearest `node_modules` at or above that root) and lints in-memory snippets against the real `eslint.config.cjs`, or a fixture config given as argv[2]. It spawns nothing. The selftest spawns the check with `node`, once on the real config and once per mutation fixture. This change adds snippets and one mutation.
- **What environment does it inherit, and from where?** Git's hook environment (`GIT_DIR` and `GIT_INDEX_FILE` in a linked worktree) plus the caller's `PATH` and `TMPDIR`. Neither script reads git variables or any `.env` file; paths come from `import.meta.url`. Only the selftest uses `TMPDIR`, through `os.tmpdir()`.
- **Does it write anything outside its own sandbox?** The check writes only to stdout and stderr. The selftest writes fixture configs to a `mkdtempSync` directory under `os.tmpdir()` and removes it in a `finally`. Nothing is written to the repo, the index or `.git`.
- **Does it behave differently from a linked worktree than from a main checkout?** Partly. The scripts and `eslint.config.cjs` always come from the checkout that holds them, and no git command runs. ESLint and its plugins come from the nearest `node_modules`: a worktree nested in the main checkout with no root install of its own uses the main checkout's copy, so a version difference there could change the result.
- **What happens on its first run?** The same as on every later run, as there is no state. It needs `eslint` to be resolvable. In CI or a standalone clone without `npm ci`, the load fails loudly with a non-zero exit. In a worktree nested in the main checkout it silently uses the main checkout's copy.

## Risks / Trade-offs

- [The original cause survives] -> stated here and in the PR; a refusal now logs a console error naming the id.
- [HEL-2043 adds call sites] -> merge main before the final gate and re-run the lint guard.

## Planner Notes

- D3 was added after the owner's ruling, to meet its "never loading forever" condition. Frontend only, no dependency.
