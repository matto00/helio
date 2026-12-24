## Standing Constraints

## 1. Red evidence (before any implementation code)

### Tests
- [x] 1.1 `cd frontend && nice -n 19 npm ci` in the worktree; create lane DB `helio_hel2235` and export its DATABASE_URL in the same command as every server, e2e or DB-touching run
- [x] 1.2 Jest red, new `frontend/src/features/sources/ui/EditSourceSettings.rowCapNotice.test.tsx`: REST endpoint edit, Sheets range edit, and unmounted-mid-save each put exactly one sticky verbatim warning toast in the store
- [x] 1.3 Jest guards in the same file (green on base, labelled GUARD): no notice pushes no toast; `fetchError` alone keeps the form open and pushes no toast
- [x] 1.4 e2e red, new `e2e/hel2235-edit-source-row-cap-notice.spec.ts`: REST and Sheets edits per design D3
- [x] 1.5 Backend guard in `SourceConfigEditReinferSpec` (green on base, labelled GUARD, mutation-checked) per design D3; no backend main-code change
- [x] 1.6 Save the runner-written output of both red runs under the change's `evidence/` as .txt/.json and commit it before implementation code

## 2. Frontend

### Frontend
- [x] 2.1 `EditSourceSettings.tsx`: push `rowCapNoticeToast(result.rowCapNotice)` when non-null on the no-`fetchError` branch, before `onClose()`; update the file header comment
- [x] 2.2 `rowCapNoticeToast.ts`: doc comment covers the edit answer too; no behaviour change

## 3. Verification

### Tests
- [x] 3.1 Jest green: the new file, then the full sources and toasts folders
- [x] 3.2 Mutations from design D3, each run recorded with the test it turns red, then reverted
- [x] 3.3 e2e green: the new spec plus the specs that drive Edit settings (hel1907, hel2010, hel2054, hel2227) and hel2225
- [x] 3.4 UI check against the running app: light and dark, desktop and 390px (wrapping, bottom-nav clearance), and the live-region announcement
- [x] 3.5 lint, typecheck, prettier and the commit hook pass; changed-files handoff lists every touched file
