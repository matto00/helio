## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at `8df6157373df95fc73d27b2be2c6d0ee8d440e57` plus the uncommitted change folder. `prior-reports.sh`: `READY count=0`.
`openspec validate --strict`: valid.

### What I verified (with evidence)

Claims that hold:

- **D1, BigQuery keys.** `BigQueryConnectorDriver.validateConfig` refuses a config that has both modes or neither; `TablePattern` is
  `[A-Za-z0-9_\-$ ]{1,1024}`, and `BigQueryReader.tableBase` encodes each part. So a patched `table` cannot leave the dataset.
- **D1, Snowflake keys.** `SnowflakeStatements` sends the stored `role`. `security-access-control-overview.md` lines 446-458 say that a statement is
  authorized by the primary and active secondary roles. The guard refuses anything that does not start with `SELECT`, `WITH` or `(`.
- **D2.** `findByIdOwned` comes before the flag. `confineScopedToken` answers `403` for a pipeline-limited token outside `hooks`. A saved SQL
  `query` is token-editable today (`SqlKeys`; only turning TLS verification off is session-only). Built and tested as ruled (task 5.4).
- **D4.** Discovery document: `jobs.query` and `tables.get` list `cloud-platform.read-only`; `jobs.insert` does not. `QueryResponse.schema` is
  "Present only when the query completes successfully"; `JobStatistics2.schema` names dry runs. `bq-dry.txt` line 967: a dry run is not charged.
  `inferSchemaFor` does run the real query, so avoiding it is right. The statement type and 1 GiB checks sit in `dryRun` and stay.
- **D5.** `EXPLAIN` needs no running warehouse and its output has no column types (`sf-explain.txt`). 60-second minimum: `sf-wh.txt` line 28.
- **D7.** `sourceSampleDropped` and the preview's `drop` run on every saved edit, whatever the kind; late answers are dropped by request id or token.
- **D10.** `FileSourceMessages.queryWording` has no "too many columns" entry, as the plan says. The frontend has no such text of its own.
- **Spec deltas.** Compared with the baseline: every MODIFIED requirement keeps its other text and scenarios. A patch set still cannot carry `config`.
- All of the ticket's "Done when" items and the driver's rulings 1 to 6 map to tasks.

Problem found:

- **No way in the app to re-read stale columns.** `refreshSource` has one caller in the frontend, `EmptySchemaAffordance.tsx:52`, and
  `SourceDetailPanel` shows that only while `inferredSchema` is empty. See change request 1.

### Stated selection criterion

"**Goals:** the same edit path; no billed read caused by an edit alone; no change to the address, identity or bill a stored key is tied to."

### Verdict: REFUTE

### Change Requests

1. **Plan how a user gets the new columns once the edit form is closed.** The plan makes "old columns, new query" a normal state, and the app then
   offers nothing to leave it:
   - *Snowflake edited by an agent or the API* (D5): always in this state. The tool and the contract will say "until a refresh", but a source that
     has columns shows no refresh in the app, and helio-mcp has none by ruling. The agent would send the user to a control that does not exist.
   - *Snowflake edited in the app, refresh failed* (D6): the repeat works only while the form is open. D6 itself calls a starting warehouse the
     likely cause, so a first failure is ordinary. After "Close" the form reopens untouched, and an untouched save sends nothing. The only way out is
     to type in the query and undo it, which nothing tells the user.
   - *BigQuery dry run without a schema, or a busy or failed one* (D4): saving the same query again sends nothing ("An edit that changes no stored
     value SHALL send nothing"). The plan says that a reply without a schema may turn out to be how live BigQuery always answers. Then every
     query edit in the app ends here, and `fetchError` names no next step.

   Decide it in design.md, with a scenario and a task. One small way that keeps D9: a "Re-read columns" action in `EditSourceSettingsWarehouse`,
   for a source with nothing touched, that asks for confirmation with the kind's cost and calls the existing refresh once. For BigQuery that refresh
   runs the query and is billed, so its sentence must differ from the edit's "nothing on BigQuery". Then let the BigQuery "no columns" text, the
   tool description, the contract skill and `docs/snowflake-sources.md` name that action. Another answer is fine if a user can find it in the app.
   If the driver rules it out of scope, record the ruling in ticket.md, and word those texts so that they do not point at a missing control.

2. **`specs/source-config-edit`, "A config edit is validated exactly like create", contradicts the new requirement.** It still says without a source
   kind that `database` (in the fixed list) "SHALL be a `400` naming it"; the added requirement makes `database` editable on Snowflake. This change
   already modifies that requirement, so limit the list to `rest_api` and `sql` and point to the per-kind requirements for the others. D1's
   per-kind key sets are right; only the text is wrong.

### Non-blocking notes

- D3: Snowflake's create checks "privateKey is required" between `draftConfig` and `validateConfig`. Merging those two changes which error comes
  first when both are wrong. Keep the order or accept it knowingly; "specs stay green unchanged" may not notice.
- D10 and task 2.5: `SourceReadLimitClassificationSpec` asserts today's "saved ... can't be changed" wording by regex. Replace the assertion with the
  new wording; do not loosen it.
- D8 covers runs only. A refresh still in progress when a query is edited can finish later and store the old query's columns. That is true for every
  kind today; Snowflake's 15 s reads make it easier to hit. One line under Risks is enough.
- `BigQuerySourceConfigPayload` answers a blank `query` in a patch with "Provide either a query, or a dataset and a table ...", which does not fit an
  edit where the mode is fixed. "query is required" would be clearer.
