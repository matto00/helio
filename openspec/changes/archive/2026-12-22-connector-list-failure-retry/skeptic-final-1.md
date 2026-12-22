## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: a737cea9dc2137ef23987de18943e708016211ca. Diff base (resolve-review-base.sh, live, exit 0):
8f571f2f19cf5dfc1eec15ca76f9208d272f84fc. Spawn-cwd guard: `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=bug/connector-list-failure-retry/HEL-2213`.

### What I verified (with evidence)

**Diff (read in full).** The production change is two files. `ConnectorSelectField.tsx` drops the `retryOnFailure` prop, its
JSDoc and the destructured name, and line 60 is now `const showFailure = status === "failed" || retrying;`. Branch order
is unchanged: failure (L127), then empty state (L134), then picker. `GoogleSheetsSourceForm.tsx` loses exactly the one
`retryOnFailure` line at the picker call site. There are no other source edits. `useOAuthReturn.ts`, `e2e/hel514-*` and
`e2e/support/hel514Sheets.ts` are untouched, so the overlap constraint holds.

**Callers.** `git grep ConnectorSelectField -- frontend/src` (non-test) returns exactly two call sites:
`RestApiForm.tsx:70` and `GoogleSheetsSourceForm.tsx:244`. `git grep retryOnFailure -- frontend/src e2e` returns nothing.

**Side-effect check (Design D4).** In `connectorsSlice.ts`, only `fetchConnectors.rejected` (L160) sets
`status = "failed"`. Create, update, rotate and delete never do. So the banner can only appear after a failed list
fetch. A failed connector create inside the picker cannot swap the picker for a banner.

**AC traces**
- AC1 (a failed load shows the failure, and Retry reloads without losing form contents). Code: `ConnectorSelectField.tsx:60,62-68`.
  Tests: `RestApiForm.failedList.test.tsx` covers failure, Retry with 2 fetches and the loaded option, and a second
  failed Retry that leaves Retry enabled. `AddSourceModal.restApi.connectorFailure.test.tsx` covers Source name, JSON
  path and the query param name/value surviving a Retry. In the live app I typed "Skeptic API", pressed Retry while the
  list still failed (banner stayed, Retry enabled and focused, name kept), then allowed the list and pressed Retry
  again. The picker appeared with focus, and Source name still held "Skeptic API". Endpoint path is disabled until a
  connector is chosen, which is existing behaviour. That is why the tests fill only the fields that are enabled.
- AC2 (the empty state appears only after a successful empty load). Tests: the `ConnectorSelectField.test.tsx` "empty
  state and no failure" test, the `RestApiForm.failedList.test.tsx` empty test, and the e2e empty-list test.
- AC3 (every form behaves the same). The live Google Sheets form in the same dialog shows a banner identical to the REST
  one (screenshots below). The existing Sheets connector tests still pass with the prop gone.
- AC4 (the opt-in is removed). Shown by the zero-hit grep above.

**Gates (run fresh by me in WORKTREE_PATH):**
- `cd frontend && nice -n 19 npm ci`: exit 0.
- `npx jest --maxWorkers=3 --testPathPatterns='ConnectorSelectField|RestApiForm|connectorFailure|GoogleSheetsSourceForm|AddSourceModal'`:
  exit 0. Output: "Test Suites: 14 passed, 14 total / Tests: 126 passed, 126 total". `--listTests` confirmed that the 14
  suites include all four changed or new test files and the three GoogleSheetsSourceForm suites.
- `eslint --max-warnings 0` on the 5 changed frontend files and the new e2e spec: exit 0 for both runs.
  `npm run typecheck`: exit 0.
- I did not re-run e2e. I relied on the evaluator's runner-written Playwright JSON
  (`/home/matt/Development/helio/.concertino/runs/HEL-2213/evidence/.concertino/scratch/HEL-2213/eval-e2e.json`). I read
  it: stats `expected 23, unexpected 0, flaky 0`. All five hel2213 tests are `expected`: four at :33 (desktop and phone,
  light and dark) and one at :71.

**Independent mutation (my own, different from the executor's).** In a scratch `git worktree add --detach` at HEAD, I
gated the failure on the brand: `showFailure = brand.oauthProvider !== undefined && (...)`. This keeps the Sheets form's
behaviour and breaks only the REST form, so it is exactly the "per-form opt-in" regression the ticket removes. Result:
exit 1, "Test Suites: 3 failed, 11 passed / Tests: 5 failed, 121 passed". The suites that failed are
ConnectorSelectField.test, AddSourceModal.restApi.connectorFailure.test and RestApiForm.failedList.test, and the Sheets
suites stayed green. So the new tests specifically pin "every form", not just Sheets. I removed the probe worktree
afterwards.
- Patch: `/home/matt/Development/helio/.concertino/runs/HEL-2213/evidence/.concertino/scratch/HEL-2213/skeptic-mut.patch`
- Output: `/home/matt/Development/helio/.concertino/runs/HEL-2213/evidence/.concertino/scratch/HEL-2213/skeptic-mut-jest.txt`

**Red evidence.** Commit 1a6283f28 contains tests and evidence only. `red-jest.txt` and `red-e2e-playwright-json.txt` are
runner-written. The evaluator read them, and my mutation independently reproduces the same red pattern on the REST paths.

**UI / design judgment.** Servers were started via start-servers.sh with the lane DATABASE_URL/DB_USER in the same
command. Result: `PASS servers`. The browser was confirmed on about:blank with no open dialog before use. I registered a
throwaway user and REST connector in the lane DB helio_hel2213. Failure was forced with a client-side XHR rewrite of
GET /api/connectors.
- Desktop 1280, dark, REST: the `InlineError` banner sits full-width in the Connector slot, between Source name and
  Endpoint path. It keeps the form's field rhythm. Retry is the shared secondary button, and the error tone comes from
  the shared component, with no hardcoded colour in the diff. It is visually identical to the Sheets form's banner (the
  HEL-514 pattern it reuses). After Retry succeeds, the regular Select and its helper note replace it with no layout
  jump beyond the height difference.
- Phone 390, light: the banner fits the 310 px field width. Text and Retry sit on one line, with no document overflow.
- No CSS changed. DESIGN.md's error-state pattern (the shared `InlineError`) is followed. There is no one-off markup.
- Screenshots (persisted):
  - `/home/matt/Development/helio/.concertino/runs/HEL-2213/evidence/.concertino/scratch/HEL-2213/skeptic-desktop-dark-failed.png`
  - `/home/matt/Development/helio/.concertino/runs/HEL-2213/evidence/.concertino/scratch/HEL-2213/skeptic-desktop-dark-sheets-failed.png`
  - `/home/matt/Development/helio/.concertino/runs/HEL-2213/evidence/.concertino/scratch/HEL-2213/skeptic-desktop-dark-retried.png`
  - `/home/matt/Development/helio/.concertino/runs/HEL-2213/evidence/.concertino/scratch/HEL-2213/skeptic-phone-light-failed.png`
- The evaluator's report adds desktop light and phone dark from its own run. My two theme/size combinations, plus its
  four, give full parity coverage. None of my claims rest on mtime ordering.

Servers were stopped with stop-servers.sh (`STOPPED ports=7645,10552`). The browser was returned to about:blank and the
theme localStorage was restored to dark.

### Verdict: CONFIRM

### Non-blocking notes
- Commits used `git commit -n` (CON-313, disclosed in both messages). My eslint/typecheck/jest runs above cover the
  hook's frontend steps. The PR body must say so, per the brief.
- The `REST_CONNECTOR` fixture is duplicated across two new test files. This was already noted by the evaluator. It is
  cosmetic.
- Design D4 (a later failed refetch replaces a picker that has a selection) is a pre-existing HEL-514 semantic, now
  extended to REST. It can only be reached via a failed `fetchConnectors`, which the slice refetches only from idle. It
  is acceptable as designed.
- Residue: one skeptic user (hel2213-skeptic-…@example.test) and its connector "Skeptic REST" are in the lane DB only.
  They are dropped with the DB at Delivery.
