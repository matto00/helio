## Standing Constraints

- [C1] (retired 2026-12-13 by the owner's dedupe-dev-double answer) The request-count spec is @prod-build and its
  red/green runs are production-build runs
- [C2] The request-count spec is an untagged (dev-project) e2e spec: red on current code at 2 requests per form, green
  at 1 per form after the fix; the production build is re-measured once after the fix and must stay at 1 per form

## 1. Probe (no implementation code yet)

- [x] 1.1 `cd frontend && nice -n 19 npm ci` in the worktree; create the lane DB `helio_hel2113` and use it everywhere
- [x] 1.2 Fixture: a dashboard with 2 form panels (one a counter form) bound to 2 distinct dataset sources, plus a
      non-owner editor grantee. On a production build and on the dev build, count `/api/data-sources/:id/schema` and
      `/api/panels/:id/form-schema` per load, as the owner and as the editor
- [x] 1.3 Locate any second request's caller with temporary uncommitted instrumentation; write `probe.md` with the
      paired dev/prod counts and the D2 arm it selects
- [x] 1.4 Probe selected arm 0; escalation answered `dedupe-dev-double` (see design.md "Resolution of the probe")

## 2. Red

- [x] 2.0 Merge `origin/main` into the branch first (HEL-2049 changed `e2e/support/db.cjs`: DATABASE_URL and DB_USER
      must be exported, no .env fallback; HEL-2117 added an ESLint guard against root-relative `/api` URLs and an
      `apiUrl()` builder)
- [x] 2.1 Add the untagged request-count e2e spec (owner variant asserts 1 `/schema` per panel and 0 `/form-schema`;
      editor variant asserts 1 `/form-schema` per panel and 0 `/api/data-sources/*`; per-test users) and jest tests
      (design D4): two `FormPanelView`s under `React.StrictMode` with counted service mocks; the lifetime case (unmount
      all while pending, flush microtasks, remount, expect a new request); Retry after a rejection issues a new request
- [x] 2.2 Run them red on current code (dev build); commit the red output as `.txt` evidence before any implementation
      (red-evidence.txt; the pre-commit hook runs the full jest suite and refuses a commit that carries the red
      tests, so the tests themselves are committed with the fix, after this evidence commit)

## 3. Fix

- [x] 3.1 Implement D2 arm 2: `frontend/src/features/panels/ui/form/formSchemaRequests.ts` with
      `acquire(key, start) -> { promise, release }`, ONE in-flight promise per key (`dataset:<sourceId>` owner path,
      `form:<panelId>` non-owner path), reference-counted; the entry is deleted on settle, or when its count is 0 and
      still 0 after a `queueMicrotask`; a deleted entry is never revived. `FormPanelView`'s effect acquires and its
      cleanup releases exactly once, keeping its own `cancelled` flag per mount. No URL building in the module
- [x] 3.2 Keep D3 refetch triggers: source/panel/ownership change, Retry, new dashboard load; a failed request is never
      reused, so Retry after a failure (e.g. deleted source) always issues a new request
- [x] 3.3 Keep every touched file under ~400 lines

## 4. Green and verify

- [x] 4.1 Count spec and jest tests green; mutations: bypassing the dedupe turns the counts red, removing the
      zero-reference release turns the lifetime case red; re-measure the production build once (1 per form, owner and
      editor) and record it in the change dir
- [x] 4.2 Existing form panel jest test files (incl. `FormPanelView.test.tsx`, owner, non-owner, counter,
      deleted-source error + retry) run as whole files with NO edits and stay green (else a reset hook in
      `src/test/jest.setup.ts`, never an edit to an existing test); full frontend jest, lint, typecheck, format
- [x] 4.3 Run the existing form e2e specs touched by the change, including `hel1819-form-live-region-gap`, as full files
- [x] 4.4 Stop every server and process started, by exact PID / stop-servers.sh
