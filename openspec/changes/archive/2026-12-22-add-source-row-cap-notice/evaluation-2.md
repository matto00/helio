## Evaluation Report — Cycle 2 (evaluation-2.md)

This is a re-evaluation of the merged head f8710c47fc2825051ff77ac024f63e92775cf8be. It merges origin/main into the branch,
after the squash (658b9d61d) and the archive (a79c95d76). The live review base is 3d3f9808d9a46c7340e734802a09893fb7fbb794
(resolve-review-base.sh). This report builds on evaluation-1.md (PASS at 437b37305) and re-checks only what the merge could
have changed.

### Phase 1: Spec Review — PASS
Issues: none.

- I compared the branch's own changed lines under `frontend/` and `e2e/`, as `git diff <base>...HEAD`, before and after
  the merge: 991907455...437b37305 against 3d3f9808d...f8710c47f. They are **identical**. The squash and the merge
  introduced no executor change.
- The change dir is archived at `openspec/changes/archive/2026-12-22-add-source-row-cap-notice/`. Its spec delta and tasks
  are as reviewed in cycle 1.

### Phase 2: Code Review — PASS
Issues: none.

- **Merged `GoogleSheetsSourceForm.tsx` is correct.** Compared with the file reviewed at 437b37305, the only difference
  is the removed `retryOnFailure` line in the `ConnectorSelectField` props (old line 254), which comes from HEL-2213
  (12e626cd4). The branch's own diff against the new base is the same 7 lines as in cycle 1: the import, the
  destructured `rowCapNotice`, the helper call, and the two pushes on the form-left and success branches. All of them are
  inside the create `try`. Typecheck passes, so the prop removal agrees with the merged ConnectorSelectField.
- These gates were run fresh on f8710c47f. Raw output is under `.concertino/scratch/HEL-2225/eval2/`.
  - `npm run typecheck`: exit 0
  - `npm run check:e2e-types`: exit 0. The spec's imports from the changed `e2e/support/hel514Sheets.ts` (HEL-2233)
    still resolve.
  - `npm run format:check`: exit 0
  - eslint `--max-warnings=0` on every changed .ts/.tsx file: exit 0
  - jest for `features/sources` and `features/toasts` (3 workers): 83 suites and 796 tests passed. That includes
    HEL-2213's new connector-failure suites.
- The merge brought in one `package.json` change: HEL-2210 added a `selftest:` script. It changes no dependency.

### Phase 3: UI Review — PASS
Issues: none.

- I started fresh servers with start-servers.sh on lane DB `helio_hel2225`. DATABASE_URL and DB_USER were exported in the
  same command. The backend and vite PIDs were new, not reused.
- e2e against the lane DB, with DEV_PORT 7657 and 2 workers: `hel2225-add-source-row-cap-notice`,
  `hel514-google-sheets-connector-list`, `hel514-google-sheets-form`, `hel514-google-sheets-return` and
  `hel527-bigquery-source`. **29 passed**, 0 failed, 0 flaky, 0 skipped. All 7 hel2225 tests passed: REST, Sheets,
  BigQuery, and the 4 theme × viewport layout cases.
- The visual check from cycle 1 still holds: the branch's UI code is unchanged and the Toast was not touched by the merge.
- The servers were stopped with stop-servers.sh and the ports are free. The lane DB was left in place.

### Overall: PASS

### Change Requests
(none)

### Non-blocking Suggestions
- Same as evaluation-1.md: reword the BigQuery comment at `e2e/hel2225-add-source-row-cap-notice.spec.ts:148` to say that
  a real create calls Google's token endpoint during inference. The create itself does not fail without Google: I
  measured a 201 with a real row and a `fetchError` in cycle 1.
