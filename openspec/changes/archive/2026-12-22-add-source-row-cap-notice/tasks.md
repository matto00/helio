## Standing Constraints

## 1. Red evidence (binding red-first rule: before any implementation code)

### Tests
- [x] 1.1 `cd frontend && nice -n 19 npm ci` in the worktree; create lane DB `helio_hel2225` and export its DATABASE_URL for every server/e2e/jest-DB run
- [x] 1.2 Jest red: REST create (AddSourceModal) with a mocked `rowCapNotice` shows the notice verbatim as a sticky warning toast
- [x] 1.3 Jest red: Google Sheets create (mounted branch) with a mocked `rowCapNotice` shows the notice; plus the unmounted-mid-create branch
- [x] 1.4 Jest red: BigQuery create with a mocked `rowCapNotice` shows the notice
- [x] 1.5 Jest: absent-notice cases for all three forms push only the success toast, and a Sheets fetchError-only response pushes no notice (these pass on base; record that)
- [x] 1.6 e2e red: one spec drives the REST, Sheets and BigQuery forms with a faked create answer over 1,000 rows (per-form fakes as design D5: no `fetchError`, real source via `route.fetch()` where the backend can create); asserts the notice text is visible
- [x] 1.7 Save the raw runner output of the jest and e2e red runs (runner-written JSON or plain redirect) as .txt/.json under the change's `evidence/`, then commit it before any implementation code

## 2. Frontend

### Frontend
- [x] 2.1 Add `rowCapNotice?: string` to `CreateSourceResponse` (dataSourceServiceCreate.ts) and `CreateBigQueryResponse` (dataSourceServiceBigQuery.ts)
- [x] 2.2 Add the pure helper `rowCapNoticeToast(notice)` in `frontend/src/features/sources/utils/` returning a `warning`, `duration: 0` ToastInput with the verbatim text, or null
- [x] 2.3 REST: `handleCreate` in useAddSourceModalHandlers.ts pushes the helper's toast when non-null, alongside `finishCreate`
- [x] 2.4 Sheets: GoogleSheetsSourceForm.tsx pushes it on the success branch and the unmounted branch only (stay inside the create `try`; do not touch #1554's useFeature lines)
- [x] 2.5 BigQuery: the `createBigQuerySource` thunk carries the notice in fulfilled `meta` (design D3); `handleBigQuerySave` reads it and pushes the toast; the stored DataSource never carries it
- [x] 2.6 Keep every touched file under 400 lines (split in this PR if one would cross it)

## 3. Verification

### Tests
- [x] 3.1 Jest green: the red tests from 1.2-1.5 pass; the full sources and toasts jest folders pass
- [x] 3.2 Mutations: remove each call site's push, and swap the verbatim message for a constant; each mutation turns a test red (record the runs)
- [x] 3.3 e2e green: the new spec passes, plus every spec selected by grepping spec bodies and e2e/support for the touched components/test ids (AddSourceModal, GoogleSheetsSourceForm, BigQuery form, toasts)
- [x] 3.4 UI check against the running app: the toast in light and dark, at desktop and phone (390px: wrapping, no bottom-nav collision); the dialog and page on this lane's dev port only
- [x] 3.5 lint, typecheck, prettier and the commit hook pass; files-modified.md lists every touched file
