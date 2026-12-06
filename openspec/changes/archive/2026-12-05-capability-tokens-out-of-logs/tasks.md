## Standing Constraints

- [C1] Red first (driver C12): write tasks 4.1-4.4 (with the 1.5 seam fixture, so they fail on assertions, not a missing file), run them, and commit the red output as `.txt` BEFORE any task in
  groups 1-3; then implement and show them green. Mutation runs are recorded the same way.
- [C2] Never touch `services/auth/AuthService.scala`, `api/routes/auth/AuthRoutes.scala`, `services/ServiceError.scala`,
  `api/routes/ServiceResponse.scala` or the auth error schema/fixtures (HEL-499). Park and report if needed.
- [C4] Existing tests change only where the wire contract changes (D5a list); no other test or fixture is edited to get green.
- [C3] Only test values as tokens; never a real share/connector/OAuth token in code, scratch, logs or evidence.

## 1. Backend

### Backend

- [x] 1.1 Add the never-throwing log-safe URI renderer (D1) in `api/http`; verify by its unit spec (no query, one param, repeated params, encoded values, `token=%zz`, bare `&`, no `=`: whole query masked)
- [x] 1.2 Use it in `TopLevelErrorHandlers.topLevelExceptionHandler`; verify 4.1 turns green and the 500 body/CORS are unchanged
- [x] 1.3 Add the share-token directive (D2: `X-Share-Token` first, empty = absent, else `?token=`); verify by its route spec
- [x] 1.4 Replace all 9 `"token".optional` sites in `PublicDashboardRoutes.scala` with the directive; verify 4.2 green
- [x] 1.5 Add `shared-test-fixtures/share-token-header/header.json` (D3) and read the header name from it in backend tests

## 2. Frontend

### Frontend

- [x] 2.1 Add the share-token header helper (D3) and use it in every `publicDashboardService.ts` sender; verify jest
- [x] 2.2 Use it in `insightService.ts`, `outputHistoryService.ts`, `provenanceService.ts`; grep shows no `params` `token` left in `frontend/src`
- [x] 2.3 Update comments naming `?token=` API calls (`usePublicPanelData.ts`, `outputHistoryService.ts`, `publicDashboardService.ts`); verify by grep

## 3. Docs

### Docs

- [x] 3.1 Update the CLAUDE.md form-schema and public insight lines that name `?token=` to header-first with query fallback; verify by grep
- [x] 3.2 Spec deltas for `metric-history-delta-ui` and `insight-render-store` are in `specs/` (D6); verify `openspec validate`

## 4. Tests

### Tests

- [x] 4.1 New guard spec (D4) over the real `ApiRoutes` tree: share token (query + header), OAuth code/state, completion tokens, forced exceptions; red on main, committed as `.txt`
- [x] 4.2 Route spec: header authorizes, header beats query both ways (on a private dashboard), empty header falls back, CORS preflight allows `x-share-token`; red first
- [x] 4.3 Jest per sender: header set from the seam fixture, no `token` in `params`; red first
- [x] 4.4 Playwright spec: viewer at `?token=<test value>` sends the header on every `/api/` call and no `/api/` URL contains `token=`; red first
- [x] 4.4a Rewrite the 6 existing jest files asserting `params: { token }` (D5a list, incl. `dashboardService.shared.test.ts`) to the header shape as an intended contract change; list them in the PR
- [x] 4.5 Mutations recorded and committed: revert 1.2 → 4.1 red; one sender back to `params` → 4.3 red; swap precedence → 4.2 red
- [x] 4.6 Run touched full spec files plus existing public-dashboard, share-token, completion and OAuth specs; all green
- [x] 4.7 Write PR residuals note (page URL `?token=` in host logs and history; Cloud Run request logs for query-fallback callers; server-level request-line logging outside the guard)
