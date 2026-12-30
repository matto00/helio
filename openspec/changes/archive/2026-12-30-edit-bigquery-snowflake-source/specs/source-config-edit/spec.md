## ADDED Requirements

### Requirement: The owner can patch a BigQuery or Snowflake source's config
`PATCH /api/data-sources/:id` with `config` SHALL accept `query` and `rowCap` on a `bigquery` source that reads a query, `table`
and `rowCap` on a `bigquery` source that reads a table, and `query`, `database`, `schema` and `rowCap` on a `snowflake` source.
An absent key SHALL keep its stored value; `null` SHALL clear `rowCap`, `database` and `schema` and SHALL be a `400` on `query`
and `table`. The merged config SHALL be validated by the rules create applies, the read-only query checks included. While the
source's flag (`bigquerySource`, `snowflakeSource`) is off for the caller, every config edit SHALL be `403 FEATURE_OFF`; an unknown
id, a stranger and a grantee SHALL still get the same `404`. An access token with full access MAY make the same edits as a
signed-in session; a token limited to pipelines SHALL be refused.

#### Scenario: Changing the row cap
- **WHEN** the owner of a `bigquery` or `snowflake` source patches `config: {rowCap: 50}` and a pipeline reading it then runs
- **THEN** the answer is `200` with the stored columns, nothing is sent to the warehouse by the edit, and the run reads 50 rows

#### Scenario: An edited query is run
- **WHEN** the owner patches `query` and a pipeline reading the source then runs
- **THEN** the run sends the new query with the stored key, project or account, role and warehouse, and on BigQuery with the
  same 1 GiB cap

#### Scenario: A query that writes is refused
- **WHEN** a session or an access token patches `query` to `DELETE FROM t`, to two statements, or on Snowflake to a `CALL`
- **THEN** the answer is `400` with the message create gives, the stored query is unchanged and nothing is sent to the warehouse

#### Scenario: The flag is off
- **WHEN** a caller with the source's flag off patches its config
- **THEN** the answer is `403 FEATURE_OFF`, nothing is written and nothing is sent to the warehouse

#### Scenario: Edited while a run reads it
- **WHEN** the query is edited while a run is reading the source
- **THEN** that read finishes with the old query, and the next run uses the new one

### Requirement: A stored warehouse key stays where it was entered
A config edit SHALL NOT change where the stored key of a `bigquery` or `snowflake` source signs in, as whom, or who pays. Naming
`projectId`, `location`, `dataset` or `serviceAccountKey` on a `bigquery` source, or `account`, `user`, `warehouse`, `role` or
`privateKey` on a `snowflake` source, with any value, alone or beside an editable key, SHALL be a `400` that names the field and
says to create a new source, and SHALL write nothing. A `bigquery` source SHALL NOT change between reading a table and reading a
query. No other request (a rename, a patch set, a proposal, a helio-mcp tool) SHALL be able to change these on a saved source.

#### Scenario: Another project or account is refused
- **WHEN** the owner patches `projectId` on a `bigquery` source, or `account`, `role` or `warehouse` on a `snowflake` source
- **THEN** the answer is `400` naming the field, the stored config and key are unchanged, and nothing is sent

#### Scenario: A table source stays in its dataset
- **WHEN** the owner of a source that reads a table patches `dataset` or `query`, or `table` to `other.t`, `p.other.t`, `p:other.t`,
  a name in backticks, `../other/tables/t` or `events_*`
- **THEN** the answer is `400` and nothing is written

### Requirement: An edit of a billed source causes no billed read
An edit that names `query` or `table` of a `bigquery` source, with a new value or the stored one, SHALL find the columns again without running a query or
reading rows: by a dry run, whose statement-type and 1 GiB checks SHALL apply, or by the table's description. On success the schema
SHALL be replaced. When that fails, or the reply holds no columns, the edit SHALL stay saved, the previous columns SHALL be kept and
the answer SHALL carry `fetchError`. A config edit of a `snowflake` source SHALL send nothing to Snowflake: the previous columns stay
until the source is refreshed. An edit that names only `rowCap` SHALL send nothing.

#### Scenario: A BigQuery query gains a column
- **WHEN** the owner patches `query` to one that selects another column
- **THEN** the answer carries the new columns, and the only request with the query was a dry run

#### Scenario: BigQuery refuses the new query
- **WHEN** the dry run fails, reports another statement type than `SELECT`, estimates more than 1 GiB, or returns no columns
- **THEN** the answer is `200` with `fetchError`, the new query is stored and the previous columns are kept

#### Scenario: A Snowflake query is edited over the API
- **WHEN** an access token patches `query` on a `snowflake` source
- **THEN** the answer is `200` with the previous columns and no `fetchError`, Snowflake receives no request, and
  `POST /api/sources/:id/refresh` afterwards reads the new columns

### Requirement: The source page edits BigQuery and Snowflake settings
The source detail panel SHALL offer "Edit settings" to the owner of a `bigquery` or `snowflake` source: the editable settings above,
prefilled. The fixed settings and the key's identity SHALL be shown but not editable, with the reason and the advice to create a new
source, and the form SHALL say that another query reads whatever the stored key can read. Exactly the keys whose
controls the user changed SHALL be sent. A change of
anything but the row cap SHALL first ask for confirmation, saying how many pipelines read the source and what finding the columns
costs: nothing on BigQuery; on Snowflake it can start the warehouse. After the user confirms a Snowflake edit, the app SHALL save it and
then refresh the source once. When the columns of either kind can't be read the form SHALL stay open, say that the edit was saved, and let the user save
and confirm again. Every confirmed save SHALL look for the columns again,
also when the confirmed values equal the stored ones, so that an error's advice to try again can be followed by saving again. When BigQuery answers a query's dry run without columns, the text
SHALL say that saving again does not help and SHALL name "Re-read columns" and that it is billed; for a table without columns it SHALL say
to choose another table.

#### Scenario: Changing only the row cap
- **WHEN** the owner changes the row cap of either kind to 200 and saves
- **THEN** the PATCH body is `{config: {rowCap: 200}}`, no confirmation is asked and no refresh is sent

#### Scenario: A confirmed Snowflake query
- **WHEN** the owner changes the query of a Snowflake source and presses "Save and re-read"
- **THEN** one PATCH and then one refresh are sent, and the page shows the new columns

#### Scenario: Old columns of a Snowflake source are read again
- **WHEN** a Snowflake source has the columns of an earlier query (edited over the API, or its refresh failed and the form was closed), and
  the owner opens Edit settings, changes the query and changes it back, saves and confirms
- **THEN** the source is refreshed once and the page shows the new query's columns

#### Scenario: A failed BigQuery column read is repeated
- **WHEN** a dry run was refused as busy after an edit, and the owner saves and confirms again, in the open form or in one opened again
  after changing the query and changing it back
- **THEN** the query is dry-run once more, and when that succeeds the page shows its columns

#### Scenario: BigQuery answers without columns
- **WHEN** the dry run after a saved query edit succeeds but holds no columns
- **THEN** the form says that the edit was saved, that the old columns stay, that saving again does not help and that "Re-read columns" may

#### Scenario: The user turns back
- **WHEN** the owner presses "Back to editing" at the confirmation
- **THEN** nothing is sent and every typed value is still in the form

### Requirement: The edit form of a billed source can read its columns again
The edit form of a `bigquery` or `snowflake` source SHALL offer "Re-read columns". Pressing it SHALL send nothing: it SHALL ask for
confirmation and state the cost first, which is on Snowflake that it can start the warehouse, on a BigQuery source that reads a query that it
runs the query and is billed for at most 1 GiB, and on one that reads a table that no query runs. Confirming SHALL refresh the source once
with its saved settings; with unsaved changes in the form the confirmation SHALL say so and the changes SHALL be kept. Afterwards the page
SHALL show the new columns, the form SHALL say that they were read (or that none were found) and every untouched control SHALL show the
stored setting; or it SHALL say why the source could not be read, and, when the source has columns, that the old columns stay. A form opened again
after a confirmed save ended with a `5xx` SHALL show the server's text; without any answer it SHALL say that it is not known whether the settings
were saved. While a column read of such a source that the app started is running
(by this button, by a confirmed save, or by "Refresh source" on a source without columns), the app SHALL NOT start another for it, also
after the form is closed and opened again, and the form opened again SHALL say how that read ended.
A re-read SHALL NOT drop the loaded sample or the preview. The forms of other kinds SHALL NOT offer it.

#### Scenario: The cost comes first
- **WHEN** the owner presses "Re-read columns" on a source of either kind
- **THEN** the cost is shown, and no request is sent until the owner confirms

#### Scenario: Turning back
- **WHEN** the owner presses "Back to editing" at that confirmation
- **THEN** nothing is sent and every typed value is still in the form

#### Scenario: New columns after an agent's edit
- **WHEN** an agent edits the query of a Snowflake source while the owner has its form open, and the owner re-reads the columns
- **THEN** one refresh and no PATCH are sent, the page shows the new query's columns, and the form shows the agent's query

#### Scenario: The read fails
- **WHEN** the refresh fails
- **THEN** the form says that the old columns stay and gives the server's reason, and the owner can press the button again

#### Scenario: Already running
- **WHEN** a column read is running, the form is closed and opened again, and the owner presses "Re-read columns" or "Save settings"
- **THEN** both are disabled until the read ends, and one refresh was sent in all

#### Scenario: A source without columns
- **WHEN** a Snowflake source has no columns and the owner starts either "Refresh source" or "Re-read columns"
- **THEN** the other one is disabled until that read ends

#### Scenario: Another form is open when the read ends
- **WHEN** the owner confirms a Snowflake save, selects another source and opens its form before the read ends
- **THEN** the other source's form stays open

## MODIFIED Requirements

### Requirement: A config edit is validated exactly like create

The merged config (stored values overlaid with the patch) SHALL be validated by the same rules source create applies,
including pagination, rate-limit, row-cap and body-limit ranges, the body-on-GET rule and, for SQL, the read-only query
guard. A failure SHALL be a `400` whose message names the field, SHALL write nothing, and SHALL NOT clamp any value.
On a `rest_api` or `sql` source a key that exists but is fixed after create (`connectorId`, `url`, `auth`, `dialect`, `host`, `port`,
`database`, `user`, `password`) SHALL be a `400` naming it (the other kinds state their own fixed keys); any other unknown key SHALL be a `400` naming it. `config` on a source type other
than `rest_api`, `sql`, `gcs`, `s3`, `bigquery`, `snowflake` or `webhook` SHALL be a `400`. On a `webhook` source the accepted `config` keys are
`syncMode`, `rowKey` (`null` removes it) and `skipRepeatedDeliveries` (see `incremental-source-sync` and `incremental-append-dedupe`): a `config` with none of them is a `400`; one with any is a
`403 FEATURE_OFF` while `webhookSource` is off for the caller; otherwise any other key beside them, or an invalid value, is a `400`. `null` on `endpoint`, `method` or `query` SHALL be a `400` naming the field.
For a source on a Google Sheets connector the merged `parameters` SHALL also be validated as create validates them
(only when the patch names `parameters` or a derived field), and the googleSheets flag SHALL be checked after the rules above and before that parameter validation: while it
is off for the caller every config edit of such a source that passes the rules above is a `403 FEATURE_OFF` that writes
nothing and derives nothing.

#### Scenario: Out-of-range row cap is refused

- **WHEN** the owner patches a REST source with `config: {rowCap: 25001}`
- **THEN** the response is `400` naming `rowCap` and its range, and the stored config is unchanged

#### Scenario: Wrong type is refused

- **WHEN** the owner patches a REST source with `config: {maxResponseBytes: "big"}`
- **THEN** the response is `400` naming `maxResponseBytes`

#### Scenario: A create-only field is refused

- **WHEN** the owner patches a REST source with `config: {connectorId: "other"}`, or a SQL source with
  `config: {host: "db.example"}`
- **THEN** the response is `400` naming that field as not changeable after create, and nothing is written

#### Scenario: A write query is refused

- **WHEN** the owner patches a SQL source with `config: {query: "DELETE FROM t"}`
- **THEN** the response is `400` with the same message create gives, and the stored query is unchanged

#### Scenario: A wrongly typed structured field is a 400, not a 500

- **WHEN** the owner patches a REST source with `config: {headers: 5}`
- **THEN** the response is `400` naming `headers`, and nothing is written

#### Scenario: An empty config is refused

- **WHEN** the owner patches a REST source with `config: {}`
- **THEN** the response is `400`, and nothing is written

#### Scenario: A webhook source's sync mode is editable and nothing else is

- **WHEN** the owner, with `webhookSource` on, patches a webhook source with `config: {syncMode: "incremental"}`, then with
  `config: {rowKey: {columns: ["id"], keep: "last"}}`, then with `config: {rootSelector: "a"}`
- **THEN** the first two are `200` and stored, the mode kept by the second, and the third is `400` and writes nothing

#### Scenario: A stored limit over a lowered ceiling blocks a config edit but not a rename

- **WHEN** a source's stored `rowCap` is above the current ceiling and the owner patches `config: {endpoint: "/v2"}`
- **THEN** the response is `400` naming `rowCap`; a PATCH with only `name` on the same source still succeeds

### Requirement: A data-shaping edit re-infers the schema

When a patch changes the value of `endpoint`, `method`, `queryParams`, `headers`, `body`, `bodyContentType`,
`rootSelector` or `parameters` (REST) or `query` (SQL), the server SHALL save the edit and then re-infer the source's
schema with the new config. On success the stored inferred schema SHALL be replaced. On a fetch failure the edit SHALL
stay saved, the previous inferred schema SHALL be kept, and the response SHALL carry `fetchError`. An edit of a REST or SQL
source that changes only `pagination`, `rateLimit`, `rowCap`, `maxResponseBytes` or `tlsMode` SHALL NOT fetch from the source
(every edit of a `gcs` or `s3` source re-reads it, and an edit of a `bigquery` or `snowflake` source never causes a billed read, see below). A response to
a PATCH with `config` SHALL have the create response shape `{source, inferredSchema?, fetchError?, rowCapNotice?}`, whose
column list is in `inferredSchema.fields` with `source.inferredSchema` `[]` when `inferredSchema` is present, and in
`source.inferredSchema` when it is not; a
PATCH without `config` SHALL return the data source as before. For a source on a Google Sheets connector the edit SHALL
also count as data-shaping (re-infer, and name the changed request fields in the audit) whenever the derived request it
stores differs from the stored request, even when the patch's own values equal the stored ones.

#### Scenario: Endpoint change re-infers

- **WHEN** the owner changes a REST source's `endpoint` and the new endpoint returns rows with a new column
- **THEN** the response carries `inferredSchema` with that column and `source.inferredSchema` `[]`, and the listed
  source's schema includes it

#### Scenario: Failed fetch keeps the edit and the old schema

- **WHEN** the owner changes a REST source's `endpoint` to one that returns `500`
- **THEN** the response is `200` with `fetchError`, the new endpoint is stored, and the previous schema is kept

#### Scenario: Re-inference re-detects column types

- **WHEN** a REST source was created with the numeric column `amount` overridden to type `string`, and the owner changes
  the endpoint to one that still returns numeric `amount`
- **THEN** the re-inferred schema types `amount` as detected from the new data (numeric), not `string`

#### Scenario: Tuning-only edit does not fetch

- **WHEN** the owner patches only `rowCap` of a REST or SQL source
- **THEN** no request is made to the source, the response has neither `inferredSchema` nor `fetchError`, and
  `source.inferredSchema` carries the source's current columns

#### Scenario: A TLS mode edit does not fetch

- **WHEN** the owner patches only a SQL source's `tlsMode`
- **THEN** no connection is made to the database and the response has neither `inferredSchema` nor `fetchError`

#### Scenario: Repairing a Sheets source whose request disagrees

- **WHEN** a Sheets source's stored endpoint disagrees with its stored `parameters`, and the owner patches
  `parameters` with the same stored value
- **THEN** the stored endpoint becomes the derived one, the schema is re-inferred, and the audit names `endpoint`

### Requirement: Pipelines say what an edit broke
After an edit of a `gcs`, `s3`, `bigquery` or `snowflake` source a pipeline that reads it SHALL use the new settings on its next run. Nothing of the
pipeline SHALL be deleted by the edit. When a column a step uses is no longer among the source's columns, the pipeline's analysis or its
run SHALL name the step or the column.

#### Scenario: A used column is gone
- **WHEN** a pipeline step uses the column `amount` and the owner points the source at a file without it
- **THEN** the pipeline keeps its steps, and its analysis or its next run names what is missing
