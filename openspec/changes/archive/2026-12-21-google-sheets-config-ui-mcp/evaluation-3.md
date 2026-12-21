## Evaluation Report — Cycle 3 (evaluation-3.md)

Reviewed `281586a6700af88ebec99183a373a06231f4de9f` (merge of main with HEL-527 and HEL-578) against base
`c4752535723f43631d372a0e052f1965a4f422f5`, resolved live.

### Phase 1: Spec Review — PASS

Issues: none.

- Task 0.3 is done, so no task is open.
- The `connector-brands` delta matches the merged canonical spec. The two modified requirements keep HEL-527's `service_account` text and its
  eight generic brands, then add `google_sheets` and `oauthProvider`. The untouched requirement, "Accessible brand tiles", is correctly left out.

### Phase 2: Code Review — PASS

Issues: none.

**Conflicts.** I compared every file main changed since the old base with the merged tree. No file is missing. Only 18 of them differ from main, and
each difference is this ticket's own.

| Area | Result |
| --- | --- |
| Registry, fixture, fallback list, icons | BigQuery, then Google Sheets; both icons kept |
| `cd-backend.yml` | All of main's flags kept, including HEL-578's `--memory=3Gi`; `GOOGLE_SHEETS_REDIRECT_URI` is the only addition |
| `write.ts` | Both source tools registered |
| Credential allow-list | Twenty-three files; the spec passes |
| Brand tests | HEL-527's BigQuery form test and this ticket's Sheets tests both kept; counts are 9 |
| Brand response schema, api-contract | `service_account` and `oauthProvider` both present |
| File length | `AddSourceModal.tsx` is 389 lines, under the budget |

**BigQuery claims.**

- **Key on the source, not on a connector: true.** The key is one encrypted `connector_credentials` row named `bigquery:<sourceId>`, written with the
  source row. The BigQuery form posts to `/api/sources` and never uses a connector create site.
- **Left on the by-kind chain: true, and acceptable.** The modal's handler owns the BigQuery save and its error, while a `BRAND_FORMS` form owns its
  own. Moving it means changing that contract. The spec asks that the form follow the selected brand, and it does.
- **Route guard: works.** The spec passes, and the live backend answers `400` with "config.brand 'bigquery' is a 'bigquery' brand and cannot be used
  on a 'rest_api' connector".

**Backend shards.** The nine logs total 1239 suites and 13952 tests passed, 0 failed, 0 aborted, 16 canceled. The canceled names I listed are timing
and heap measurements that need an opt-in. The 1239 spec classes declared in the tree match the 1239 that ran, one for one. The logs were written
13 to 48 minutes before the merge commit, so they tested the uncommitted merge. I re-ran the specs around the merge points on the committed head.

Gates I ran on this head:

| Gate | Result |
| --- | --- |
| Root `npm run lint` | Exit 1: the same 24 errors, only in gitignored rendered `scripts/concertino/` files (CON-313) |
| `format:check`, frontend `typecheck`, frontend `build` | Pass |
| Root `npm test` | Pass: 1419 and 13649 tests |
| Backend: brand, connector, Sheets, BigQuery, credential-surface and object-format specs | Pass: 30 suites, 304 tests |
| `e2e/hel514-*`, `e2e/hel2181-*`, `e2e/hel527-*` | Pass: 14 of 14 |
| `openspec validate --strict` | Valid |

The merge commit was made with `-n` and says so, with the reason (CON-313).

### Phase 3: UI Review — PASS

Driven on port 5946 with my own Chromium, in both themes, at 1440x900 and 390x844.

- **Picker:** nine tiles in the expected order, with no sideways scroll.
- **BigQuery form:** opens with its own fields, no Sheets fields and no "Preview schema" footer. Switching to Sheets and back leaves nothing behind.
- **REST tile:** does not offer the Sheets connector.
- **Google Sheets round trip** (Google's page stubbed with the real answer shape): the form comes back filled, a failed read offers Reconnect, and a
  tile switch and back gives empty fields. One source existed at the end in all four combinations.
- **Phone add root:** returns to the same pipeline with the values and the "return to your pipeline" line, about 2.4 s after landing on the dev
  server. My older script waited 1.8 s and logged no dialog, so `states.txt` shows that; `addroot.txt` has the timed result.
- **Console:** no errors in the picker and round-trip flows. The pipeline page logs a 404 (no schedule) and a 502 (no sample for an unreadable
  source). A plain REST root gives the same two.

Not repeated from cycle 2, because the merge did not touch it: the real start answer with the grant configured, and the MCP handler run live.
Google's own consent page still has no test here.

Evidence, all under `/home/matt/Development/helio/.concertino/runs/HEL-514/evidence/.concertino/scratch/HEL-514/eval3/`:
`tiles.txt`, `states.txt`, `addroot.txt`, `errs.txt`, `e2e.txt`.

### Overall: PASS

### Non-blocking Suggestions

- `POST /api/connectors` with `kind: "bigquery"` answers `201` and stores a connector no BigQuery source can use. The kind check is main's, unchanged
  by this branch, so it belongs to HEL-527's area.
- The three suggestions in evaluation-2 still stand: clicking the selected tile again, the old redirect path in design.md Context, and the phone toast
  over the Disconnect and Close buttons.
