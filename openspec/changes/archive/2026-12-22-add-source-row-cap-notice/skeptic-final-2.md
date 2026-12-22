## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD `f8710c47fc2825051ff77ac024f63e92775cf8be` (the merge of origin/main into the branch) against the live review
base `3d3f9808d9a46c7340e734802a09893fb7fbb794`. I resolved the base with resolve-review-base.sh (origin/main, exit 0). The
spawn-cwd guard returned READY. Raw output of every gate I ran is in the main checkout's
`.concertino/scratch/HEL-2225/skeptic2/`.

### What I verified (with evidence)

**The merge did not disturb the branch's change**
- `git diff 3d3f9808d...HEAD` touches 9 non-openspec files. They are the e2e spec, 2 new jest files, `rowCapNoticeToast.ts`, the
  2 service types, `sourcesSlice.ts`, `useAddSourceModalHandlers.ts` and `GoogleSheetsSourceForm.tsx`.
- `GoogleSheetsSourceForm.tsx` differs from the base in only 3 hunks: the import, the destructured `rowCapNotice` and helper
  call, and the 2 pushes. HEL-2213's `retryOnFailure` removal is kept, so it does not show in the diff against the new base.
- `e2e/hel2225-add-source-row-cap-notice.spec.ts` imports `VIEWPORTS`, `createSheetsConnector`, `fillSheetsForm`,
  `openSheetsForm` and `stubGoogle` from the HEL-2233-changed `e2e/support/hel514Sheets.ts`. `npm run check:e2e-types`
  exits 0, and the spec runs green (see below).
- The lockfile is unchanged by the merge (`cmp` with HEAD's blob). `frontend/node_modules` was installed after it.

**The backend premise, read from source**
- `CreateSourceEnvelope.scala:72-94`: `rowCapNotice` is set only on `Right(schema)`, where `fetchError = None`. The server
  never sends both. So it is correct that the Sheets form's mounted `fetchError` branch pushes no notice.

**Acceptance criteria traced**
1. *Notice shown verbatim after create (Sheets, REST, BigQuery).* `rowCapNoticeToast.ts` returns
   `{variant:"warning", message: notice, duration: 0}`. REST: `useAddSourceModalHandlers.ts` `pushRowCapNotice(rowCapNotice)`
   after `finishCreate`. Sheets: `GoogleSheetsSourceForm.tsx` pushes it on both the form-left branch and the mounted
   success branch. BigQuery: `fulfillWithValue(result.source, {rowCapNotice})` in `sourcesSlice.ts`, read from
   `action.meta.rowCapNotice` in the handler. e2e covers all 3 in the running app (green below).
2. *No notice means no change.* The helper returns null for undefined or an empty string. The jest "no rowCapNotice" cases
   assert exactly 1 success toast for REST and BigQuery. The BigQuery rejected path still throws the `rejectWithValue`
   string into the same catch. The BigQuery success toast still comes from `toastListeners.ts:129`, because the payload is
   still `DataSource`.
3. *Types.* `rowCapNotice?: string` is added to `CreateSourceResponse` (dataSourceServiceCreate.ts) and to
   `CreateBigQueryResponse` (dataSourceServiceBigQuery.ts). Nothing else changes.
4. *Existing primitive.* It uses the existing Toast `warning` intent. No new component.
5. *Red first.* The red evidence (`evidence/jest-red.*`, `evidence/e2e-red.*`) and 5 mutation runs are committed in the
   change dir. The separate red commit was folded by the canonical squash. skeptic-final-1 verified its ordering at
   f20d423dc before the squash. The merge does not touch this, so I did not repeat it.
6. *Both themes, desktop and phone.* Checked by me against a running app (below).

**Gates re-run fresh by me on f8710c47f**
- `npm run typecheck` exit 0. eslint `--max-warnings=0` on all 8 changed frontend files exit 0. `npm run check:e2e-types`
  exit 0.
- jest (3 workers), `rowCapNotice|features/sources/googleSheets|features/toasts|AddSourceModal`: 19 suites, 231 tests,
  all passed. The 2 new HEL-2225 suites on their own: 2 suites, 9 tests passed.
- Servers came up through start-servers.sh on lane DB `helio_hel2225`, with DATABASE_URL and DB_USER exported in the same
  command. assert-phase servers: PASS.
- e2e, DEV_PORT 7657, 2 workers, lane DATABASE_URL: `hel2225-add-source-row-cap-notice`,
  `hel514-google-sheets-connector-list`, `hel514-google-sheets-form`, `hel514-google-sheets-return` and
  `hel527-bigquery-source`. **29 passed**, 0 failed. The run cleanup deleted 30 throwaway users.

**UI / design judgment (fresh screenshots from this run, HEL2225_SHOT=1, persisted)**
- `/home/matt/Development/helio/.concertino/runs/HEL-2225/evidence/e2e-evidence/HEL-2225/desktop-light.png` (sha256 a8c9e7bf…)
- `/home/matt/Development/helio/.concertino/runs/HEL-2225/evidence/e2e-evidence/HEL-2225/desktop-dark.png` (sha256 ace4a74f…)
- `/home/matt/Development/helio/.concertino/runs/HEL-2225/evidence/e2e-evidence/HEL-2225/phone-light.png` (sha256 4f2ae7de…)
- `/home/matt/Development/helio/.concertino/runs/HEL-2225/evidence/e2e-evidence/HEL-2225/phone-dark.png` (sha256 49001c12…)
- In every screenshot the warning toast stacks under the green "created" toast, in the same shared Toast. It has the warning
  triangle, an amber left rule, a dismiss control, and the full notice text wrapped. There is no truncation. Light and
  dark match. At phone width the toast sits inside the viewport and above the bottom nav, which the spec also asserts.
  The look matches the sibling success toast. I see no hardcoded or one-off styling, because the diff adds no CSS.
- The cramped sources table in phone-dark is pre-existing table layout, not this diff. The empty sources list in
  desktop-dark is a test artifact: the BigQuery create is fully faked, so no row exists for the refetch.

### Verdict: CONFIRM

### Non-blocking notes
- Same as evaluation-2: the BigQuery comment at `e2e/hel2225-add-source-row-cap-notice.spec.ts:148` could say that a real create
  calls Google's token endpoint during inference, not that the create cannot happen.
- The e2e NOTICE string is invented. It does not match the backend's real wording ("This source held N rows when its schema
  was inferred..."). That is acceptable, because the test proves verbatim rendering, not wording.
- My screenshot persists overwrote same-named copies from an earlier round at the same durable paths. The hashes above
  identify this round's images.
- `evaluation-2.md` is untracked in the worktree. The orchestrator commits it.
