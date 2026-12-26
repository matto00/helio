## Standing Constraints

- [C1] One rule decides whether text can be stored: `StorableJson`. No second list of characters anywhere, webhook code included.
- [C2] Red first: the red run is saved whole by the runner and committed under `red-run/` before any fix; mutations prove each guard can fail.
- [C3] A refusal names the row and the column and never quotes the value; no log line quotes it either.

## 1. Red

- [x] 1.1 Enumerate every writer of `dataset_rows` and `dataset_schema` from the code; list them in `stores.md` with the check that covers each (CSV import included: confirm whether it writes a dataset at all)
- [x] 1.2 Write failing specs through the real routes: U+FFFF in a cell (create, append, replace, row edit, form submit), in a name, in a default; `1e500` in a cell; `1e150` as a default; confirm the cause is spray's end-of-input marker
- [x] 1.2b In every request spec send U+FFFF BOTH raw and as its escape; also the multipart form's `values` part, raw and as broken JSON (today a 500 that logs the text)
- [x] 1.3 (source data escaped for REST, and raw in SQL and CSV text) Write failing specs for a pipeline: U+FFFF from a source into `node_snapshots` and payload history, then read; into an existing and a new dataset
- [x] 1.4 Record what `1e99999999999` in a request body answers today; save the red run in `red-run/`

## 2. Backend

- [x] 2.1 Add `domain/model/StorableJson` (D1); make `WebhookPayloadReader` and `WebhookPayloads` use it
- [x] 2.2 `StoredJson`: `MaxNumberChars`, `parse` with the U+FFFF escape, private settings; move every stored-JSON parse under `infrastructure/persistence` and the outside readers of D5 to it; the source guard spec; the derived list of stored copies in `stores.md`
- [x] 2.3 `DatasetRowValidator`: storability first in `validateValue`, on default-filled cells, and the field-name check (D2, D3); update `validateValue`'s comment
- [x] 2.4 Call the name check at create, refresh and schema change; keep `FormSchemaConsistency` from printing a refused value
- [x] 2.5 `newDatasetSourceAction` returns `Either`, checks names and storability only, before inference (D4)
- [x] 2.6 `DatasetSchemaMigration.plan` rejects a kept field holding an unstorable cell (D6)
- [x] 2.6b The request escape at the dataset and form-submit routes only, and the multipart `values` parse as a `400` that logs nothing (D9)
- [x] 2.7 Update `.claude/skills/helio-api-contract/SKILL.md` for the dataset row, schema and create routes

## 3. Tests

- [x] 3.1 Property test through real Postgres: for generated and boundary cells (every BMP code unit, small numbers around 400 characters, large ones around the largest double, `0e500`, `0e-500`, `1e2000000000`, `1e-2000000000`, each also inside an object cell), accepted means it reads back equal, and extreme exponents are refused fast and without large allocation
- [x] 3.2 Every write path of 1.1: refused with the exact message, row and column named, no value quoted, stored rows and schema unchanged; raw and escaped U+FFFF get the same answer; a REST source create with raw U+FFFF, a body with 1,001 of them, and a backslash before one still get today's `400`; a refresh with no body works as before
- [x] 3.3 A row stored directly in Postgres with U+FFFF: list, preview, run, append, edit, delete, schema change, drop column; a stored U+FFFF default: refused fill, repaired by a schema change
- [x] 3.3b A first new-target run with a mixed number/string column and one with an object cell still create the dataset; undo of a dataset create with default `1e150`; a dashboard with a form initial value and option of `1e150`; an assistant transcript whose tool result quotes a U+FFFF cell and an authoring conversation whose first message holds a U+FFFF column name, each saved, read and continued
- [x] 3.4 Mutations: remove each check in turn, record which spec fails, in `red-run/`
- [x] 3.5 Probe the other stores (D8) and D7 live; complete `stores.md`
- [x] 3.6 Live check on the lane's servers: the row grid and a form show the refusal text; a stored U+FFFF row opens and can be fixed
