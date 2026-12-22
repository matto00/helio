## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD 437b373059ba769346e0a3db8720a90e6813a801 against the live review base 99190745510dfe4d04d56f3414c6b989b0a6096c
(resolve-review-base.sh). Commits: f20d423dc (red evidence) and 437b37305 (implementation).

### Phase 1: Spec Review — PASS
Issues: none.

- AC1 (notice shown verbatim after create, all three forms): met. REST (`useAddSourceModalHandlers.ts:183`), Sheets mounted
  and form-left branches (`GoogleSheetsSourceForm.tsx:190,201`), BigQuery via fulfilled `meta` (`sourcesSlice.ts:130-145`,
  `useAddSourceModalHandlers.ts:244-251`). The REST path is also confirmed end to end against the real backend (Phase 3).
- AC2 (no notice, no change): the helper returns null for undefined or empty input. The jest absent-notice cases assert that
  only the one success toast is pushed, for all three forms, plus the Sheets fetchError-only case.
- AC3: `rowCapNotice?: string` is added to both `CreateSourceResponse` and `CreateBigQueryResponse`, and nothing else changes.
- AC4: uses the existing Toast primitive (`warning`, `duration: 0`). No new component is built.
- AC5: the red commit predates the implementation, and its own diff has no `frontend/src` implementation file. Only
  the two new test files and the e2e spec are in it (`git diff --stat 991907455 f20d423dc -- frontend/src` shows only the
  two test files). I re-ran the red jest tests at f20d423dc in a throwaway detached worktree: 4 failed, 5 passed. That
  matches `evidence/jest-red.json` (numFailedTests 4, numPassedTests 5). The e2e red (`evidence/e2e-red.txt`, raw runner
  output with ANSI codes) shows 3 failed, each at the notice assertion.
- AC6: checked by me against the running app (Phase 3).
- Scope: ConnectorSelectField is not touched. The GoogleSheetsSourceForm.tsx edits are one import plus lines inside the
  create `try`. `git merge-tree` of HEAD with PR #1554's head (feature/feature-flags-per-tier/HEL-2216) is clean, and the
  useFeature lines (#1554's +15/+75/+231/+314) are untouched. EditSourceSettings is not touched (out of scope).
- The tasks are all ticked and match the code. The spec delta matches the behavior. `CONSTRAINTS: []`.

### Phase 2: Code Review — PASS
Issues: none blocking.

Gates (fresh runs in WORKTREE_PATH, raw output under `.concertino/scratch/HEL-2225/eval1-hook/`):
- Every `.husky/pre-commit` step was run one at a time. All 35 `npm run` steps exit 0 except `lint`. Root `eslint .` has 34
  errors, all of them in the 9 rendered, untracked `scripts/concertino/**/*.cjs` files (`git ls-files scripts/concertino`
  = 0). No tracked file is among them. eslint `--max-warnings=0` on every changed .ts/.tsx file exits 0. CON-313 is
  confirmed.
- `npm test`: root 139 suites / 1420 tests passed. Frontend 1368 suites / 13711 tests passed.
- `npm --prefix frontend run build`: exit 0.
- Skipped hooks (CON-185): both commits say they used `git commit -n` and give the reason (CON-313, and the jest step
  that was meant to be red in the red commit). The disclosure is accurate.

Mutations: the evidence/mutation-1..5 files are raw jest output, and each one turns the targeted test red. I reproduced
two of them in a throwaway detached worktree:
- Dropping the BigQuery push gives 1 failed.
- Making the toast non-sticky (dropping `duration: 0`) gives 4 failed. This one is new and not in the executor's set.
- The unmutated control gives 9 passed.
The worktree was removed afterwards.

Code quality: the change is small and DRY, with one pure helper and call sites of one or two lines. Types follow the
schema. The `fulfilledMeta` thunk typing is clean, and the stored DataSource is asserted free of the advisory. File lengths
are useAddSourceModalHandlers.ts 365, sourcesSlice.ts 350, GoogleSheetsSourceForm.tsx 332, and the new files are 11, 130,
184 and 195. All are under 400. No dead code and no inline FQNs.

e2e selection: I ran my own body grep for specs that drive `Create source` (`git grep -l "Create source" -- e2e`). It adds
hel910 and hel968, which create "Manual" sources only and are not affected. The spacing suites open the BigQuery tile but
do not create. The executor's 7 selected spec files (30 tests, `evidence/e2e-selected-green.txt`) cover every affected flow.

### Phase 3: UI Review — PASS
Issues: none.

I started servers with start-servers.sh on lane DB helio_hel2225 (fresh PIDs, not reused) and used a throwaway user. The
MCP page was about:blank with no dialog open before I started.

This was the strongest proof I could run. I created a real REST connector to a public API (jsonplaceholder `/photos`,
5,000 unpaginated rows) and created the source through the Add source UI with no request faked. The real backend's
`rowCapNotice` ("This source held 5000 rows when its schema was inferred, more than the 1000-row run cap. Pipeline runs
over this source will be truncated to 1000 rows.") was shown verbatim as a warning toast. The success toast was shown
beside it.
- The success toast auto-dismissed and the warning toast stayed, which confirms it is sticky. It closes with the
  keyboard (Enter on "Dismiss notification").
- No console errors or warnings came up during the flows.
- Screenshots:
  - Desktop 1440, dark: `/home/matt/Development/helio/.concertino/runs/HEL-2225/evidence/.concertino/scratch/HEL-2225/eval1-desktop-light-real.png`.
    The file name is wrong: this screenshot is the dark theme.
  - Desktop 1440, light: `.../eval1-desktop-light-real-b.png`
  - Phone 390, light: `.../eval1-phone-light-real.png`
  - Phone 390, dark: `.../eval1-phone-dark-real.png`
- Phone 390: the toast spans x 26 to 366 and ends at y 760, above the bottom nav at y 776. At 768 the toast ends at
  y 803, above the nav at 832. At 1100 it sits in the bottom-right corner with no overflow. The warning intent tokens
  render correctly in both themes.
- I deleted the eval sources and connector by exact id (204). The throwaway eval user remains in the lane DB, which was
  left in place as instructed.

### Overall: PASS

### Change Requests
(none)

### Non-blocking Suggestions
- **BigQuery e2e is not the strongest proof available, and its stated reason is imprecise.**
  `e2e/hel2225-add-source-row-cap-notice.spec.ts:148` says "BigQuery cannot be created without reaching Google… no real
  row exists". I measured otherwise. A `POST /api/sources` with `type: bigquery` and a locally generated PKCS#8 RSA key
  returned **201 in 868 ms** with a real row and `fetchError: "BigQuery authentication failed…"`.
  `SourceBigQueryOps.createBigQuery` inserts the row before inference, and a failed inference is a 201 plus `fetchError`,
  not a failure. So the design D5 `route.fetch()` variant is possible. The cost is that the backend then calls Google's
  token endpoint during the test, which makes CI depend on external egress. The fully faked answer is therefore a
  defensible choice, and the BigQuery-specific `meta` plumbing is pinned by jest (mutation-2, reproduced). The comment
  should still give the accurate reason ("a real create calls Google's token endpoint during inference, which CI cannot
  rely on"), and the PR body should not repeat the inaccurate wording.
- The e2e and jest fake NOTICE wording ("This source holds 2,500 rows, but a run reads at most 1,000…") is not the server's
  wording (shown above). Using the server's actual sentence shape would keep the fake realistic. Verbatim display is still
  proven either way.
- `useAddSourceModalHandlers.ts:250`: a rejection with no payload now surfaces `action.error.message`. Before this change,
  `.unwrap()` threw a SerializedError object, which fell through to the fixed fallback text. In practice this is
  unreachable, because the thunk always calls `rejectWithValue`. It is noted only as a tiny behavior drift.
- The `as never` casts in the REST and Sheets jest mocks are no longer needed for `rowCapNotice` now that the field is
  typed. They are kept only because `fetchError` is omitted.
