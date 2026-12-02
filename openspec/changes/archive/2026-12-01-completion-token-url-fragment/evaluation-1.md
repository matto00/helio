## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: fdd99ebde8210e80582b970b3d250cb303c316e2 (base 3311f85c5de30b716abcfc5d2405e4c3b4f3bf53, resolved live).

### Phase 1: Spec Review — PASS
- AC1 (no token in any path/query sent to any server): helio-mcp `helioApi.ts:505` mints `/connectors/complete#token=${encodeURIComponent(token)}`. The page reads the fragment first (`ConnectorCompletionPage.tsx` `tokenFromLocation`). The e2e records every request on every host, the document request included, and asserts none carries the raw or encoded token in its URL. It has a positive control that the document request was recorded, and the spec comment correctly states that Playwright strips fragments from `request.url()`.
- AC2 (mint and client change together, with a seam test): the shared fixture `shared-test-fixtures/connectors/completion-url.json` (its token contains `+ / =`) is asserted against the real `createPendingConnector` (`helio-mcp/src/completionUrlSeam.test.ts`) and rendered through the real page (`ConnectorCompletionPage.test.tsx`), which checks that the lookup receives the exact fixture token.
- AC3 (already-issued links): the legacy `?token=` link is accepted and then stripped (design D2 gives the reasons). Covered by a unit test and an e2e test, which excuses only the legacy document request, matched by identity.
- Driver notes: the legacy behavior decision is recorded in D2. Browser-history exposure is covered in both directions: the tab entry is stripped via `replace`, and the global browser history is documented as a residual in Risks. HEL-1861 is out of scope and noted. No migration and no backend change.
- Spec delta: the MODIFIED requirement removes the page-URL exemption and the ADDED requirement matches the implementation. The base spec line 183 still names `?token=`; the archive sync replaces it.
- Tasks are all marked done and match the diff (one wording nit under suggestions). No scope creep: changes stay away from the sibling-lane areas (the HEL-547 region, completion rejection handlers, CI workflows). `CONSTRAINTS` is empty.

### Phase 2: Code Review — PASS
All gates re-run fresh by the evaluator in WORKTREE_PATH:
- `npm run lint`: exit 0. `npm run format:check`: exit 0. `npm run typecheck`: exit 0. `npm run check:schemas`: exit 0.
- Root jest (helio-mcp included): 92/92 suites, 985/985 tests. `completionUrlSeam.test.ts` and `connectorHandlers.test.ts` pass.
- Frontend jest: 960/960 suites, 11227/11227 tests.
- `npm --prefix frontend run build`: exit 0.

Red evidence re-verified independently rather than trusted from the `.txt` files. The evaluator ran `git checkout 3311f85c5 -- helio-mcp/src/helioApi.ts frontend/src/features/connectors/ui/ConnectorCompletionPage.tsx`, ran the new tests, then restored with `git checkout HEAD -- ...`. The tree was clean afterwards.
- Seam test: 2 of 2 failed on main's code.
- Page test: 5 of 11 failed on main's code, all 5 of them the new HEL-1925 cases.

The evaluator also ran two mutations independently and restored the file after each:
- (e) Token derived from the location on every render instead of `useState`: 9 failed. This includes the "still submits the token it read after the strip" case.
- (b) Strip disabled: 3 failed (the fixture strip, the legacy strip, and the submit-after-strip case).

Code quality:
- The implementation is small and clear. `navigate(..., {replace: true})` keeps the router in sync (D3). The token is held in memory only, with no storage writes.
- No `any`. The `as unknown as HelioHttpClient` stub is test-only and limited to `post`.
- No dead code or TODOs. Existing helpers are reused. No DESIGN.md mechanical violations: the only UI change is copy inside the existing `auth-card__subtitle`.

### Phase 3: UI Review — PASS
- Servers were started with `start-servers.sh` on the lane DB `helio_hel1925` with `ANTHROPIC_API_KEY` empty, then stopped with `stop-servers.sh`.
- Happy path: `e2e/hel1010-completion-token-transport.spec.ts` (fragment and legacy tests) and `e2e/hel1923-completion-stale-session.spec.ts` ran with `--project=dev` and 2 workers: 4/4 passed. Both completion flows complete, and the address bar ends at `/connectors/complete` with no search and no hash.
- Unhappy path (Playwright MCP on port 7357 only, no dialogs open):
  - A bogus fragment token shows the "invalid or has expired" alert, and the URL is stripped to `/connectors/complete`.
  - A reload after the strip shows "This link is missing its completion token. Open the original link again."
- Console: no JS errors. The only entries were the expected network 401 from `/api/auth/me` (unauthenticated) and 400s from the bogus-token lookup, which behaves the same as before this change.
- Breakpoints: at 1280 and 360 widths, `scrollWidth` equals `innerWidth` and the new subtitle wraps inside the card. The change is copy-only within an existing card, so no layout risk at 1440/1100/768.

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- Task 2.1 says a `helio-mcp/src/types.ts` comment was updated. No change was made, and none was needed: `types.ts:993-999` never named `?token=`. Consider rewording the task line so it does not claim an edit.
- `tokenFromLocation`: an empty fragment parameter (`#token=`) returns `""` from `URLSearchParams.get`, so `??` never reaches the legacy query fallback. This only matters for a hand-mangled URL; using `||` would make the fallback total. Optional.
- PR body: state the deploy order (frontend release before the owner's `deploy-mcp.sh`) and the HEL-1861 overlap, as design.md requires.
