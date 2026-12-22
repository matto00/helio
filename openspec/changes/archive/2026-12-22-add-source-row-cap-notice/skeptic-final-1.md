## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `6f005e40df7c8355d6908c6b389c306a83c9fd56` against the live review base
`99190745510dfe4d04d56f3414c6b989b0a6096c` (resolve-review-base.sh, exit 0; equals origin/main HEAD 991907455, so the branch
is current). The spawn-cwd guard returned READY.

### What I verified (with evidence)

**The backend premise, read from source rather than taken from the reports**
- `CreateSourceEnvelope.scala:78-93`: `rowCapNotice` is set only on the `Right(schema)` branch, where `fetchError = None`. The
  `Left(err)` branch sets `fetchError` and no notice. So the server never sends both, which is what the Sheets form's
  branching relies on.
- BigQuery create goes through the same envelope (`SourceBigQueryOps.scala:46`, `CreateSourceEnvelope.build`). REST and
  Sheets go through `POST /api/sources` (Sheets creates via `createRestSource`).
- `schemas/sources/create-source-response.schema.json` declares `rowCapNotice: {type: string}` (optional).

**Each acceptance criterion traced to code**
1. *Notice shown verbatim after create, on all three forms.* `rowCapNoticeToast.ts` returns
   `{variant: "warning", message: notice, duration: 0}`, using the server text unchanged. Call sites:
   - REST: `useAddSourceModalHandlers.ts` `pushRowCapNotice(rowCapNotice)` after `finishCreate`.
   - Sheets: `GoogleSheetsSourceForm.tsx`, on both the form-left (`!mounted.current`) branch and the mounted success branch.
   - BigQuery: the thunk returns `fulfillWithValue(result.source, {rowCapNotice})` (`sourcesSlice.ts:131-145`), and the
     handler reads `action.meta.rowCapNotice`.
   I also checked this end to end with no request faked (see the UI section).
2. *No notice in the response means no change.* The helper returns null for undefined or an empty string. The jest
   "no rowCapNotice" cases assert exactly one success toast for REST, Sheets and BigQuery. I checked the BigQuery rejected
   path by hand: before, `.unwrap()` threw the `rejectWithValue` string. Now `throw action.payload || …` throws the same
   string, and the same catch formats it. The behaviour is equivalent, because the thunk always calls `rejectWithValue`.
   The success toast for BigQuery still comes from `toastListeners.ts:129`, because the payload is still `DataSource`.
3. *Types.* `rowCapNotice?: string` is added to `CreateSourceResponse` (dataSourceServiceCreate.ts) and to
   `CreateBigQueryResponse` (dataSourceServiceBigQuery.ts). Nothing else changes.
4. *Existing primitive.* The existing Toast `warning` intent with `duration: 0` (`toastsSlice.ts:59-66` treats 0 as never
   auto-dismissing). No new component.
5. *Red first.* `git show --stat f20d423dc` shows the red commit holds only the two new jest files, the e2e spec and the
   red evidence (`jest-red.*`, `e2e-red.*`). It has no implementation file, and the implementation lands in the next
   commit, 437b37305. The evaluator reproduced the red jest run at f20d423dc (4 failed, 5 passed). That matches the
   committed `jest-red.json`, so I did not repeat it.
6. *Running app, both themes, desktop and phone.* Checked by me, below.

**Gates re-run fresh by me** (raw output in the main checkout's `.concertino/scratch/HEL-2225/`)
- jest, `--testPathPatterns='rowCapNotice|AddSourceModal|GoogleSheetsSourceForm|sourcesSlice|toastListeners'`: 12 suites
  and 131 tests passed, exit 0 (`skeptic-final-jest.txt`).
- `npm run typecheck`: exit 0 (`skeptic-final-tsc.txt`).
- eslint `--max-warnings=0` on all 8 changed frontend files: exit 0.
- The e2e spec `e2e/hel2225-add-source-row-cap-notice.spec.ts` ran against the lane servers (DEV_PORT 7657,
  DATABASE_URL = lane DB helio_hel2225, DB_USER set) with 1 worker: 7 passed, exit 0 (`skeptic-final-e2e.txt`). The
  cleanup deleted the 7 throwaway users from the lane DB. A follow-up psql query against helio_hel2225 found none of my
  run's users left, which confirms that db.cjs was pointed at the lane DB.
- File lengths: useAddSourceModalHandlers.ts 365, sourcesSlice.ts 350, GoogleSheetsSourceForm.tsx 332, and the new files
  are 11, 130, 184 and 195. All are under 400.

**UI: the real backend in the running app, with nothing faked** (start-servers.sh with the lane DATABASE_URL in the same
command, and `assert-phase.sh servers` returned PASS)
- I created a REST connector to a public unpaginated API with 5,000 rows, then made the source through the Add source
  modal (connector, `/photos`, Preview schema, Create source). The real backend's `rowCapNotice` showed verbatim as a
  warning toast below the "created" success toast: "This source held 5000 rows when its schema was inferred, more than
  the 1000-row run cap. Pipeline runs over this source will be truncated to 1000 rows."
- Desktop 1100, dark:
  `/home/matt/Development/helio/.concertino/runs/HEL-2225/evidence/.concertino/scratch/HEL-2225/skeptic-final-rest-desktop-light.png`.
  The file name is wrong: the theme was dark, the system default, when I took it.
- Desktop 1100, light:
  `/home/matt/Development/helio/.concertino/runs/HEL-2225/evidence/.concertino/scratch/HEL-2225/skeptic-final-rest-desktop-lighttheme.png`
- Phone 390x844, dark:
  `/home/matt/Development/helio/.concertino/runs/HEL-2225/evidence/.concertino/scratch/HEL-2225/skeptic-final-rest-phone-dark.png`
- Visual judgment: the toast is the stock Toast primitive. It has the warning intent's amber left rule and triangle icon,
  the same width, padding and dismiss control as the success toast stacked above it, and the same type ramp. Light and
  dark look alike apart from their intent tokens. Nothing is hardcoded or invented. The ~150-character notice wraps
  cleanly to 4 lines on desktop and phone.
- Sticky behaviour: after the success toast auto-dismissed, the notice stayed and was the only toast left. It is also
  announced through the `status` live region.
- Phone geometry, measured with the DOM: the toast's bottom is at y 747 and the Primary bottom nav's top is at y 776, so
  it clears the nav. The toast spans x 73 to 305 inside a 390 viewport, and the document is 390 wide, so there is no
  horizontal overflow.
- The console showed 0 errors and 0 warnings.
- Phone in light theme: I did not capture it myself. The evaluator's `eval1-phone-light-real.png` covers it, and the e2e
  layout test "phone, light" passed in my re-run. The primitive is the same one I checked in light at desktop.

**Scope**
- `ConnectorSelectField` and `EditSourceSettings` are not touched. The Sheets diff is one import and three lines inside
  the create `try`, away from PR #1554's `useFeature` lines.

**Cleanup**
- I deleted my 3 REST sources and my connector by exact id (each 204): sources 83eb21cf-…, cb6c1961-…, ede0f18a-…, and
  connector 43b48eaf-d332-44d4-9a5d-e58f84df2ea5.
- I stopped the servers with stop-servers.sh (`STOPPED ports=7657,10564`, then confirmed the ports were free).
- The lane DB is left in place.
- My throwaway user `skeptic2225-1797948371826@example.test` remains in the lane DB, which is dropped at Delivery.

### Verdict: CONFIRM

### Non-blocking notes
- The e2e spec's BigQuery comment (`e2e/hel2225-add-source-row-cap-notice.spec.ts:148`) says BigQuery "cannot be created
  without reaching Google". The evaluator measured that a real row can be created; the real create still calls Google's
  token endpoint. The rewording the evaluator suggested is fine to fold in, but it is not required.
- The fake NOTICE wording used in jest and e2e ("This source holds 2,500 rows, but a run reads at most 1,000…") differs
  from the server's actual sentence. Verbatim display is proven either way, and the real sentence was shown in the
  running app above.
- The evaluator's throwaway user `hel2225-eval-1797948036277@example.test` is still in the lane DB. That is harmless,
  because the lane DB is dropped at Delivery.
- Follow-up triage (already planned): `EditSourceSettings` re-reads the config and can also receive `rowCapNotice` (the
  schema says PATCH answers with the same envelope), and it still drops the notice. I would rank it MINOR or Medium.
