## Skeptic Report — final gate (round 4, skeptic-final-4.md)

Reviewed HEAD a20ae8849b69af2ac7731d47ad52a6b2738d918c on feature/google-sheets-config-ui-mcp/hel-514. Base resolved live with
resolve-review-base.sh: d8260a94772ba6ca4579c0c0edfe515b79185792 (origin/main, HEL-2211), which is the parent of d945c21d5.
Scope is the three steps since the round-3 CONFIRM of 85ad8ed16. The round-3 rulings still hold: Sheets ships off, and the
REST failed-list is unchanged.

### What I verified (with evidence)

**1. The squash kept the tree (d945c21d5 against 85ad8ed16).**
- `git diff --name-only 85ad8ed16 d945c21d5` lists only `openspec/changes/google-sheets-config-ui-mcp/files-modified.md` and
  `.../skeptic-final-3.md`. No code, schema or canonical-spec path differs, so the squash has the reviewed tree.
- `d945c21d5^` is d8260a947, the live base, so the branch is one squashed commit on current main.

**2. The archive commit (ceb0a621b) touches planning files and canonical specs only.**
- `git diff --name-only d945c21d5 ceb0a621b | grep -v '^openspec/'` gives no output. Every path outside the renames is one of
  the following: D `files-modified.md` (a process artifact), M connector-brands, M google-sheets-oauth-grant,
  A google-sheets-source-ui, and M mcp-data-source-tools.
- Delta fidelity was checked mechanically. A script (scratchpad cmp.py) split each archived delta and each canonical spec
  into `### Requirement:` blocks and compared them after normalising whitespace. All 11 delta requirements are EQUAL in the
  canonical spec. They are 4 in connector-brands (2 MODIFIED, 2 ADDED), 1 MODIFIED in the oauth grant, 5 ADDED in
  source-ui and 1 ADDED in mcp tools. None is MISSING or DIFF.
- Purposes are real prose and contain no `TBD`. The `git grep TBD` over the four spec dirs returns nothing. The new
  google-sheets-source-ui Purpose is the delta's own Purpose, carried over. The other three keep their existing Purposes.
- `openspec validate <spec> --type spec` reports all four specs as valid.

**3. The CodeQL alert 33 fix (e4d96ff26), on its merits.**
- Diff: a `BRAND_ID = /^[a-z][a-z0-9_]{0,63}$/` guard in `googleSheetsReturnState.ts`. `saveValuesRecord` returns without
  writing when the id does not match. `parse` treats a non-matching stored `brandId` as nothing saved. The test file gets 2
  new tests.
- Nothing sensitive is stored. The record holds `{userId, returnPath, brandId, values{name, connectorId, spreadsheet, tab,
  range}, savedAt}`. That is what the user typed, plus a registry id, with no token or credential. This is unchanged from
  round 3, and the module header says the same. The alert was a name heuristic: the fixture `acmeOAuth` flowed into
  `brand.id`. Restricting the stored id to the registry's documented shape is a real invariant, not a suppression. The
  contract (`schemas/sources/connector-brand-response.schema.json` `id`) says "Stable snake_case brand id" and the
  connector-brands spec says ids are snake_case. The regex is exactly that shape.
- No real brand id is refused. The backend `ConnectorBrandRegistry.all` and the frontend `FALLBACK_CONNECTOR_BRANDS` ids
  are rest_api, csv, dataset, sql, text, pdf, image, bigquery and google_sheets. All of them match. The form test fixture
  brand id is `acme_sheets`, which also matches (the camelCase name `acmeOAuth` is only the variable name).
- A refused save degrades safely. If the save is skipped, the return lands with "nothing saved", which is a handled path
  (spec scenario "Landing with nothing saved").
- The red evidence is real. `evidence/red-c13-return-brand-id.txt` shows both new tests failing before the guard: the
  stored record with `"Acme <Sheets> with spaces"`, and the record with brand "a b" read back.
- CodeQL state was confirmed live with `gh api`. Alert 33's instance on `refs/pull/1550/head` is `fixed`. The latest CodeQL
  analyses on the PR ref are at e4d96ff26, and `alerts?ref=refs/pull/1550/head&state=open` returns 0. The PR head is
  a20ae8849, and `git diff --name-only e4d96ff26 a20ae8849` shows only `evaluation-10.md`, so the scanned code is the
  head's code.
- The return flow still works. I re-ran jest myself with 3 workers:
  - `features/sources/googleSheets|features/connectors|ConnectorSelectField`: 27 suites, 270 tests passed.
  - `App.googleSheetsReturn|addSourceReopen|useOAuthReturn`: 4 suites, 31 tests passed. These include the App-level round
    trip and the `google_sheets` record in useOAuthReturn.test.
  - ESLint `--max-warnings=0` and Prettier `--check` are clean on both changed files.

**4. UI.** No visual change since the round-3 CONFIRM. The only code change after 85ad8ed16 is a storage guard with no
rendering effect, and the tree equality above confirms this. So the browser/design pass from skeptic-final-3.md stands,
and I did not start servers.

### Verdict: CONFIRM

### Non-blocking notes
- Canonical `google-sheets-source-ui` puts the scenario "A create that ends after the user left the form" under the
  requirement "No masked credential for a credential-less connector", where it does not belong. It sits there in the delta
  too, so archiving it faithfully is correct. A later spec tidy could move it under "Google Sheets source form".
- `BRAND_ID` copies the registry's snake_case shape in the frontend. If a future brand id ever left that shape, the
  Sheets return would quietly save nothing rather than fail loudly. The registry invariant test (`violations`) could
  enforce snake_case ids so the two cannot drift. This is polish, not a defect today.
