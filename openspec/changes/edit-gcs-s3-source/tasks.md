## Standing Constraints

- [C1] Never read, search or print a secrets file (any `.env`, `.env.<name>`, `scripts/concertino/.concertino.env`, `.claude/settings.local.json`; only `*.example` is exempt) and never dump an environment. A refused call parks the step; it is not retried in another shape.
- [C2] Red before green: the failing run is saved whole by a redirect to a `.txt` in `.concertino/scratch/HEL-2316/` of the main checkout, copied into this change as evidence with Write, and committed before the fix. Every guard test is shown failing on a deliberate fault.
- [C3] Heavy checks run once per code version through `/home/matt/Development/helio/.concertino/scratch/driver/gate-run.sh`; call `check` first and reuse a REUSE result.
- [C4] At most 2 test workers, `nice -n 19`, one sbt at a time started with exactly `nice -n 19 sbt -J-Xmx6g`, `HELIO_TEST_JVM_XMX=2g`, Bash timeout 600000. Stop only processes you started, by exact PID.
- [C5] Local only: no push, no PR, no CI run, no flag change, no migration, no live bucket. No file is created or grown past 400 lines.
- [C6] The stored key never reaches another host or bucket, and an edit makes no more bucket requests than create.
- [C7] Test rules in CONTRIBUTING.md bind: cheapest test, extend an existing one first, no new browser test without telling the orchestrator why.

## 1. Red

- [x] 1.1 Add failing service specs over the existing GCS and S3 stubs (one shared trait, both vendors) for the edits in `specs/source-config-edit`; save and commit the raw red run.

## 2. Backend

- [x] 2.1 Move the keyless config rules of `gcs` and `s3` create into `SourceConfigValidation`, called by create and edit; the create specs stay green unchanged.
- [x] 2.2 `CreateSourceEnvelope.build` takes `previous`; `SourceConfigEditService` takes both drivers and plans `gcs` and `s3` edits (design D1 to D7); 1.1 is green.
- [x] 2.3 Turn the "create-a-new-source 400" halves of the Gcs and S3 service specs into the fixed-field refusal; `BilledSourceConfigEditRoutesSpec` and the BigQuery, Snowflake and Twitch refusals stay green.
- [x] 2.4 Reword the four BigQuery and Snowflake texts (D11); `isLimitError` still knows each (unit check), and `SourceReadLimits.scala` is at most 400 lines.
- [x] 2.5 Write `messages.md`: every text the five kinds can answer that gives advice, with what the user can do; correct wording where it is impossible.

## 3. Contracts

- [x] 3.1 Update `patch-data-source-request.schema.json`, the API contract skill and the connectors README (D12); the schema checks pass.
- [x] 3.2 helio-mcp `update_data_source`: new keys, refusal note, description within the cap; its jest suite passes with cases for `objectKey`, `null`, `bucket` and `region`.

## 4. Frontend

- [x] 4.1 `editSourceSettings.ts` and its hook handle both kinds (touched keys, clearing the mode with the match, shaping by kind); unit tests per scenario.
- [x] 4.2 `EditSourceSettingsObject.tsx` for both kinds and its place in `EditSourceSettings` and `SourceDetailPanel` (D8); jest covers prefill, fixed settings with their reason, the path hint, the patch bodies, the confirmation, `fetchError` and the notice toast.
- [x] 4.3 Drop the page's preview and the editor's kept sample after a saved config edit (D9); jest covers all four kinds' path, an answer in flight, a refused edit and a rename.

## 5. Tests

- [x] 5.1 Requests of an edit equal those of a create (count and kind) for one file, prefix and newest, both vendors; a no-change patch makes none.
- [x] 5.2 The key stays with its bucket: fixed fields refused with any value, hostile `objectKey` values never leave the stored host and bucket, through a token; patch set, proposal and MCP cannot carry a bucket (name the existing test or add one). Each shown red on a deliberate fault.
- [x] 5.3 Schema, preview and run agree after a cap raise that finds a later column, and after a path change, both vendors.
- [x] 5.4 A pipeline whose step uses a vanished column: record what analyze and the run say, and assert it.
- [x] 5.5 Ownership and token at the route: stranger and grantee `404`, token `200`; audit names keys only.
- [x] 5.6 The affected specs, then one full backend suite in shards, the frontend and helio-mcp suites, lint, types and build, through `gate-run.sh`; run the existing `hel564` and `hel568` browser specs.
- [x] 5.7 Look at the form in the running app in both themes at 1280 and 390 px; save the screenshots in scratch.
