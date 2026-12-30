## Standing Constraints

- [C1] Never read, search or print a secrets file (any `.env`, `.env.<name>`, `scripts/concertino/.concertino.env`, `.claude/settings.local.json`; only `*.example` is exempt) and never dump an environment. A refused call parks the step; it is not retried in another shape.
- [C2] Red before green: the failing run is saved whole by a redirect to a `.txt` in `.concertino/scratch/HEL-2321/` of the main checkout, copied into this change's `evidence/`, and committed before the fix. Every guard test is shown failing on a deliberate fault.
- [C3] Heavy checks run once per code version through `/home/matt/Development/helio/.concertino/scratch/driver/gate-run.sh`; call `check` first and reuse a REUSE result.
- [C4] At most 2 test workers, `nice -n 19`, one sbt at a time started with exactly `nice -n 19 sbt -J-Xmx6g`, `HELIO_TEST_JVM_XMX=2g`, Bash timeout 600000. Stop only processes you started, by exact PID.
- [C5] Local only: no push, no PR, no CI run, no flag change, no migration, no live account. No file is created or grown past 400 lines.
- [C6] An edit sends no billable request, and the stored key never signs in to another account, project, user, role or warehouse. The OAuth scope is not widened.
- [C7] Test rules in CONTRIBUTING.md bind: cheapest test, extend an existing one first, no new browser test without telling the orchestrator why.

## 1. Red

- [x] 1.1 Add failing service specs over the existing BigQuery and Snowflake stubs for the edits in `specs/source-config-edit`; save and commit the raw red run.

## 2. Backend

- [x] 2.1 Move the keyless rules of both creates into `SourceConfigValidation` and make the shared edit body take its keys (D1, D3), create's order of checks kept; the create, infer and test specs stay green unchanged.
- [x] 2.2 BigQuery driver: describe a query by dry run and a table by `tables.get`, never a real query; a reply without columns is an error text (D4). The driver spec asserts the requests.
- [x] 2.3 `SourceConfigEditService` plans both kinds in one method that knows the caller and the changed keys (D1 to D6): BigQuery re-infers through the envelope with the description, Snowflake sends nothing; 1.1 is green.
- [x] 2.4 Turn the "cannot be edited" halves of the BigQuery and Snowflake specs and `BilledSourceConfigEditRoutesSpec` into the new contract (D7).
- [x] 2.5 Texts (D10): reword the texts of both kinds, add the "too many columns" entry, keep `isLimitError` true for each (unit check); write `messages.md`, the frontend texts included.

## 3. Contracts

- [x] 3.1 Update `patch-data-source-request.schema.json`, the API contract skill, the connectors README and `docs/snowflake-sources.md` with the steps to read old columns again (D6a, D11); the schema checks pass.
- [x] 3.2 helio-mcp `update_data_source`: new keys, refusal note, description within the cap, README; its jest suite covers the two new scenarios.

## 4. Frontend

- [x] 4.1 `editWarehouseSettings.ts` with the patch, shaping and re-read rules of both kinds, used by `editSourceSettings.ts` and its hook; unit tests per scenario.
- [x] 4.2 `EditSourceSettingsWarehouse.tsx` and its place in `EditSourceSettings` (D6, D9); jest covers prefill, fixed settings, patch bodies, confirmation texts, refresh after a confirmed Snowflake edit, a failed column read of each kind and its repeat, "Back to editing" keeping what was typed, and the three stale-columns scenarios with the form reopened (D6a).
- [x] 4.3 Jest per billed kind: a saved edit drops the page's preview and the loaded sample, an answer in flight is dropped, and the editor offers to load without a request (D7).

## 5. Tests

- [x] 5.1 The key stays put: every fixed field refused with any value and beside an editable key; every table name of the spec scenario refused through the route; patch set and proposal can't carry these keys (name the existing test or add one).
- [x] 5.2 The read-only checks through the edit route for both kinds: write statements, stacked statements, `CALL`, and a dry run that reports another statement type.
- [x] 5.3 Schema and the next run agree after an edited query and an edited table; a run reads the new row cap; an edited BigQuery query runs with `maximumBytesBilled` 1073741824; a step whose column is gone is named by analyze.
- [x] 5.4 One table-driven route test of who may edit: session `200`, full token `200`, pipeline-limited token refused, stranger and grantee `404`, flag off `403` (D2); the audit names keys only.
- [x] 5.9 Stale columns end fresh or say why not (D6a), on the server: a Snowflake edit over the API then the refresh route; a failed dry run, then the same query again and another query; a dry run without columns.
- [x] 5.5 An edit saved while a read is held open: that read finishes with the old query, the next uses the new one (D8).
- [x] 5.6 Each new guard shown red on a deliberate fault (a real query on edit, a `LIMIT 0` on a Snowflake edit, a fixed key made editable, a skipped sample drop, a skipped read-only check).
- [x] 5.7 The affected specs, the frontend and helio-mcp suites, lint, types and build, through `gate-run.sh`. The one full backend suite runs on the final code after the merge from main, not here.
- [x] 5.8 Look at both forms in the running app in both themes at 1280 and 390 px; save the screenshots in scratch.

## 6. Re-read columns (owner decision 2)

- [x] 6.1 Merge main, reinstall packages, recreate the lane database; the affected suites pass.
- [x] 6.2 Red: jest cases for the scenarios of "The edit form of a billed source can read its columns again", a second source list whose config differs, a source without columns and a slow BigQuery save included, and backend cases for the two "no columns" texts; save and commit the raw red run.
- [x] 6.3 The button, its confirmation, the per-source running state shared with a confirmed save and "Refresh source", untouched controls following the new list, and the closed-form guard (D6a); 6.2 is green.
- [x] 6.4 Texts and contracts: `NoColumnsMessage` for a query and a table, helio-mcp description and its test, API contract skill, `docs/snowflake-sources.md`, `messages.md`.
- [x] 6.5 Deliberate faults shown red: a refresh on the first press, a second refresh from a reopened form and from "Refresh source", untouched controls not following the new list, an unguarded `onClose`.
- [x] 6.6 Affected suites, lint, types, build and checks through the gate scripts; look at the button and its confirmation in both themes at 1280 and 390 px.
