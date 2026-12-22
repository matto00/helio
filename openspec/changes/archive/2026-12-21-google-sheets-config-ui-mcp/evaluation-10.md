## Evaluation Report — Cycle 10 (evaluation-10.md)

Reviewed head `e4d96ff264ebd37dcd3967943b22735d0e711810` (PR #1550). The review base (`resolve-review-base.sh`) is
`d8260a947`. There are three commits:

- `d945c21d5`: the squash.
- `ceb0a621b`: the archive.
- `e4d96ff26`: the fix for CodeQL alert 33.

Evidence (persisted): `/home/matt/Development/helio/.concertino/runs/HEL-514/evidence/.concertino/scratch/HEL-514/eval10/c10-eval-e2e.txt`

### Phase 1: Spec Review — PASS

1. **The squash keeps the tree I reviewed.** `git diff 85ad8ed16 d945c21d5` (85ad8ed16 is cycle 9's reviewed head plus the
   cycle 9 report) touches only two files, both under `openspec/changes/google-sheets-config-ui-mcp/`:
   `files-modified.md` and `skeptic-final-3.md`.
2. **The archive commit `ceb0a621b` touches only `openspec/`.** It moves the change to
   `archive/2026-12-21-google-sheets-config-ui-mcp/` and updates the specs. `openspec validate --specs --strict` passes:
   621 passed, 0 failed.
3. **The fix `e4d96ff26`** (`googleSheetsReturnState.ts`) adds `BRAND_ID = /^[a-z][a-z0-9_]{0,63}$/`. The id is checked in
   two places:
   - `saveValuesRecord` saves nothing for an id of any other shape.
   - `parse` reads a values record whose `brandId` has any other shape as "nothing saved".

   The `createdSource` record is unchanged.

### Phase 2: Code Review — PASS

**Is the stored record free of anything sensitive?** Yes.

- `write` is called from only two places.
- The values record is `{userId, returnPath, brandId, values, savedAt, nested?}`. Its `values` field is exactly
  `{name, connectorId, spreadsheet, tab, range}` (`parseValues`, `:100-112`).
- The created record is `{userId, returnPath, createdSource: {id, name}, savedAt}`.
- No token, credential, grant field or `fetchError` text is stored.
- `brand.id` is a public registry id. The record expires after 15 minutes and lives only in `sessionStorage`, which is
  scoped to the tab and origin.
- The alert came from the name of the test fixture `acmeOAuth`, whose id is `"acme_sheets"`. It was a false positive, and
  the new check also makes sure only a registry-shaped id can reach storage.

**Does the check break any real brand id?** No. I tested every id against the regex, and all match:

- The ids the backend registry ships: `rest_api`, `csv`, `dataset`, `sql`, `text`, `pdf`, `image`, `bigquery`,
  `google_sheets`.
- The frontend `FALLBACK_CONNECTOR_BRANDS`.
- The test fixture id `acme_sheets`, used in three test files.

The only caller is `GoogleSheetsSourceForm.tsx:119`, which passes `brand.id`.

**Is anything about the return flow lost?** No.

- The values and created-source paths are unchanged for every real id.
- The restored brand still comes from the record.
- The two new unit tests cover an id that is refused on save and one that is refused on read.

Gates I ran myself on this head:

| Gate | Result |
| --- | --- |
| `npm --prefix frontend run typecheck` | exit 0 |
| `npm run format:check` | exit 0 |
| eslint `--max-warnings 0` on 69 changed files | exit 0 |
| Frontend jest (`features/(sources\|connectors)\|App.googleSheetsReturn`) | 96 suites, 889 tests, 0 failed |
| Playwright, 2 workers: the three `hel514-google-sheets-*` specs and `hel2181-add-source-brand-tiles`, lane servers up, redirect variable unset | 19 passed, 0 failed. The return round trip passed on desktop and phone. |

The commit discloses `-n` and gives the CON-313 reason.

### Phase 3: UI Review — PASS

No visible change. The return-flow e2e above passes on both viewports.

### Overall: PASS

### Change Requests

None.

### Non-blocking Suggestions

- **The id shape is now a contract the frontend relies on, but nothing on the backend enforces it.** No rule in
  `ConnectorBrandRegistry` / `ConnectorBrandRegistrySpec` keeps brand ids to this shape. A future brand with a hyphen or
  capital letters would silently lose its restored values after Google. A one-line registry spec assertion would close
  this, for example that every id matches `^[a-z][a-z0-9_]{0,63}$`.
- `saveValuesRecord` returns early for a refused id, so it leaves any earlier record in place. This does not matter today,
  because no real id is refused.
