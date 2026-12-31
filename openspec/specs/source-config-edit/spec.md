# source-config-edit Specification

## Purpose
Lets the owner of an existing REST, SQL, Cloud Storage or S3 data source change its read settings and request fields in place (and of a webhook source, its sync mode),
validated exactly like create, without deleting and recreating the source.

## Requirements

### Requirement: The owner can patch a REST or SQL source's config

`PATCH /api/data-sources/:id` SHALL accept an optional `config` object alongside the optional `name`. For a `rest_api`
source the editable keys SHALL be `pagination`, `rateLimit`, `rowCap`, `maxResponseBytes`, `endpoint`, `method`,
`queryParams`, `headers`, `body`, `bodyContentType`, `rootSelector` and `parameters`. For a `sql` source they SHALL be
`rowCap`, `query` and `tlsMode` (HEL-1864: the one editable connection field). A key absent from `config` SHALL keep its
stored value. An explicit `null` on an optional key SHALL clear it, so a cleared `rowCap`, `maxResponseBytes`,
`pagination` or `rateLimit` falls back to its default and a cleared `tlsMode` falls back to `verify`. The next run of any
pipeline reading the source SHALL use the new config. A source on a Google Sheets connector is the exception (see
`google-sheets-source`): its request fields (`endpoint`, `method`, `queryParams`, `body`, `bodyContentType`,
`rootSelector`, `rowShape`, `pagination`, `rateLimit`) are derived from its `parameters`, so a patch naming `parameters`
stores the request the merged parameters derive, and a patch setting a derived field to another value is a `400`.

#### Scenario: Adding pagination to an existing REST source

- **WHEN** the owner patches a REST source with `config: {pagination: {style: "link"}}`
- **THEN** the response is `200`, the stored config carries that pagination, and every other stored key is unchanged

#### Scenario: An unrelated edit keeps a source without pagination

- **WHEN** the owner patches a REST source that has no `pagination` with `config: {rowCap: 5000}`
- **THEN** the stored config still has no `pagination` key and its `rowCap` is 5000

#### Scenario: Null resets a limit to the default

- **WHEN** the owner patches a source whose `rowCap` is 5000 with `config: {rowCap: null}`
- **THEN** the stored config has no `rowCap` and the next run reads at the default cap of 1000

#### Scenario: The next run uses the new row cap

- **WHEN** the owner raises a SQL source's `rowCap` to 2000 and a pipeline reading it then runs
- **THEN** that run reads up to 2000 rows from the source

#### Scenario: Switching a grandfathered source to verify

- **WHEN** the owner patches a SQL source stored with `tlsMode: "insecure"` with `config: {tlsMode: "verify"}`
- **THEN** the response is `200`, the stored `tlsMode` is `verify`, every other stored key (the password included) is
  unchanged, and the next connection uses verified TLS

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

### Requirement: A paging or row-cap edit clears a stale paging warning

When a config edit changes `pagination` or `rowCap` on a REST source, the source's stored paging warning SHALL be
cleared, and an observation from a read that finished before the edit SHALL NOT restore it, even when written after the
edit. A later run SHALL set a new warning if it still applies. (A read still in flight across the edit is a stated
limitation: it may restore the warning until the next run.)

#### Scenario: Fixing pagination clears the warning

- **WHEN** a REST source shows a paging warning and the owner patches its `pagination`
- **THEN** the listed source has no paging warning

#### Scenario: An older run cannot restore the cleared warning

- **WHEN** an observation whose read finished before the edit is written after the edit
- **THEN** the paging warning stays cleared

### Requirement: Config edits are owner-only and never expose or overwrite secrets

Only the source's owner SHALL patch it. An editor or viewer grantee, a stranger and an unknown id SHALL get the same
`404` body. A response SHALL redact the source exactly as a list read does (a SQL password shows as `***`). Because the
SQL password is not editable, no request SHALL change it. Audit and log lines for an edit SHALL name changed keys only,
never their values. Refinement patch-sets SHALL NOT be able to carry `config`.

#### Scenario: A grantee gets the unknown-id response

- **WHEN** a user with an editor grant on the source patches its `config`
- **THEN** the response is the same `404` an unknown id gets, and nothing is written

#### Scenario: SQL password survives an edit

- **WHEN** the owner patches a SQL source's `query`
- **THEN** the response shows the password as `***` and the stored password is unchanged

#### Scenario: A refinement cannot patch config

- **WHEN** a refinement patch-set's dataSource update carries `config` (or any key other than `name`)
- **THEN** the whole patch-set is refused with a curated decode error that names `config` when `config` is present, any other extra key is refused without being echoed back, and the source's config is unchanged

### Requirement: The source detail panel edits REST and SQL settings

The source detail panel SHALL offer "Edit settings" to the owner of a `rest_api` or `sql` source. The REST form SHALL
edit every REST editable field, prefilled with the stored config (including `rowCap`, `maxResponseBytes` and
`rateLimit`), with the connector shown but not editable; the SQL form SHALL edit `query`, `rowCap` and the TLS
verification setting (`tlsMode`), with the other connection fields shown but not editable, and SHALL show the insecure
warning while `tlsMode` is `insecure`. On save the client SHALL send exactly the keys whose controls the user changed,
with a cleared optional field sent as `null`; saving an untouched form SHALL send no request. Before saving any
data-shaping change, the UI SHALL ask for confirmation that says the source is re-read and its column types re-detected,
and, when pipelines read the source, how many. A returned `fetchError` SHALL be shown, and a `400` message SHALL be shown
on the form. For a `rest_api` source on a Google Sheets connector (connector config `authType: "oauth2"` with
`oauthProvider: "google_sheets"`) the REST form SHALL instead offer Spreadsheet (an ID or a Sheets URL), Tab and Range,
prefilled from the stored `parameters`, plus `rowCap` and `maxResponseBytes`, and SHALL NOT offer the derived request
fields or headers; a changed Spreadsheet, Tab or Range SHALL be sent as the whole stored `parameters` map with those keys
replaced and is data-shaping. While the connector list is still loading the form SHALL show a loading state and no
editable request controls. A Spreadsheet value that is neither an ID nor a Sheets URL SHALL be shown as a field error
and nothing sent.

#### Scenario: Save sends only changed keys

- **WHEN** the owner opens Edit settings on a REST source and changes only the row cap
- **THEN** the PATCH body is `{config: {rowCap: <n>}}`

#### Scenario: Untouched save sends nothing

- **WHEN** the owner opens Edit settings and saves without changing anything
- **THEN** no request is sent and no confirmation is shown

#### Scenario: An endpoint edit leaves stored values alone

- **WHEN** a REST source has a stored `rowCap`, `rateLimit`, duplicate-free headers and a `parameters` entry no
  placeholder references, and the owner changes only the endpoint
- **THEN** the PATCH body is `{config: {endpoint: "<new>"}}` and nothing else

#### Scenario: Warning before a shaping change on a used source

- **WHEN** the owner changes the endpoint of a source that two pipelines read and presses Save
- **THEN** a confirmation names 2 pipelines and says column types are re-detected, and nothing is sent until it is
  confirmed

#### Scenario: Tuning-only save needs no confirmation

- **WHEN** the owner changes only the row cap of a source that two pipelines read and presses Save
- **THEN** the PATCH is sent with no confirmation

#### Scenario: Turning verification on sends only tlsMode

- **WHEN** the owner opens Edit settings on an `insecure` SQL source, which shows the warning, turns verification on and
  saves
- **THEN** the PATCH body is `{config: {tlsMode: "verify"}}`, no re-read confirmation is shown, and the warning is gone

#### Scenario: Editing a Sheets source's range

- **WHEN** the owner opens Edit settings on a Sheets source, changes Range to `A1:D20`, and confirms the re-read
- **THEN** the PATCH body is `{config: {parameters: {<stored parameters with range "A1:D20">}}}`, no endpoint, query or
  root selector control is shown, and the stored endpoint afterwards is the one derived for `A1:D20`

### Requirement: The Edit settings form shows the row-cap advisory of a re-read
When a save from the Edit settings form is answered with a `rowCapNotice`, the web UI SHALL show that text verbatim as a
warning that stays until the user dismisses it, so that the form closing cannot hide it. When the answer carries no
`rowCapNotice`, or carries `fetchError`, the form SHALL show no row-cap advisory.

#### Scenario: A REST edit over the cap shows the advisory
- **WHEN** the owner changes a REST source's endpoint, confirms the re-read, and the answer carries a `rowCapNotice`
- **THEN** the form closes and the `rowCapNotice` text is shown verbatim as a warning that stays until dismissed

#### Scenario: A Google Sheets edit over the cap shows the advisory
- **WHEN** the owner changes a Google Sheets source's Range, confirms the re-read, and the answer carries a
  `rowCapNotice`
- **THEN** the form closes and the `rowCapNotice` text is shown verbatim as a warning that stays until dismissed

#### Scenario: The form was left while the save was in flight
- **WHEN** the owner leaves the form before the save is answered, and the answer carries a `rowCapNotice`
- **THEN** the `rowCapNotice` text is still shown verbatim as a warning that stays until dismissed

#### Scenario: An edit with nothing to report shows no advisory
- **WHEN** a save is answered with neither `rowCapNotice` nor `fetchError`
- **THEN** the form closes and no advisory is shown

#### Scenario: A failed re-read shows only the read failure
- **WHEN** a save is answered with `fetchError`
- **THEN** the form stays open with that failure and no row-cap advisory is shown

### Requirement: A rename leaves the stored config alone

A rename of a data source (a `PATCH /api/data-sources/:id` with only `name`, or a patch set's data source edit, its
rollback or its undo) SHALL write the name and the update time only. It SHALL NOT write the source's config, so a config
edit saved while the rename is being applied is kept.

#### Scenario: A rename keeps a config edit it did not see

- **WHEN** the owner switches a SQL source to `tlsMode: "verify"` while a rename that read the source before that is
  being applied
- **THEN** the source has the new name and its stored `tlsMode` is `verify`

### Requirement: The owner can patch a Cloud Storage or S3 source's config
`PATCH /api/data-sources/:id` with `config` on a `gcs` or `s3` source SHALL accept `rowCap`, `objectKey`, `objectMatch`,
`refreshMode` and `format`. An absent key SHALL keep its stored value; `null` SHALL clear any of them but `objectKey`, on
which it is a `400`. The merged config SHALL be validated by the rules create applies to it. While the source's flag
(`gcsSource`, `s3Source`) is off for the caller, every config edit SHALL be `403 FEATURE_OFF`; an unknown id, a stranger and
a grantee SHALL still get the same `404`. An access token MAY make the same edits as a signed-in session.

#### Scenario: Lowering the row cap
- **WHEN** the owner of a `gcs` or `s3` source patches `config: {rowCap: 50}` and a pipeline reading it then runs
- **THEN** the answer is `200`, the other stored settings and the key are unchanged, and the run reads 50 rows

#### Scenario: From one file to a prefix
- **WHEN** the owner patches `config: {objectKey: "exports/", objectMatch: "prefix"}` on a one-file source
- **THEN** the answer carries the columns of every matching file, and the source lists them

#### Scenario: The flag is off
- **WHEN** a caller with `s3Source` off patches the config of their `s3` source
- **THEN** the answer is `403 FEATURE_OFF`, nothing is written and nothing is requested from the bucket

### Requirement: A stored storage key stays with its bucket
A config edit of a `gcs` or `s3` source SHALL NOT change where its stored key is used. Naming `bucket`, `region`, `endpoint`,
`serviceAccountKey`, `accessKeyId` or `secretAccessKey`, with any value, SHALL be a `400` that names the field and says to
create a new source, and SHALL write nothing. No other request (a rename, a patch set, a proposal, a helio-mcp tool) SHALL be
able to change them on a saved source. Whatever `objectKey` holds, every request of the re-read and of later reads SHALL go
to the stored host and bucket with the stored key.

#### Scenario: Another bucket is refused
- **WHEN** the owner patches `config: {bucket: "other"}`, alone or beside `rowCap`
- **THEN** the answer is `400` naming `bucket`, the stored config and key are unchanged, and nothing is requested

#### Scenario: A path cannot leave the bucket
- **WHEN** an access token's patch sets `objectKey` to `../other-bucket/x.csv`, `/other/x.csv` or a key holding `?`, `#` or `%2e%2e`
- **THEN** it is refused, or every request it causes names the stored host and bucket

### Requirement: An edit of a Cloud Storage or S3 source re-reads it
An edit that changes the stored value of any editable key of a `gcs` or `s3` source, `rowCap` included, SHALL re-infer the
schema with one inference, making no more requests than creating the source makes. On success the schema SHALL be replaced;
on a failed read the edit SHALL stay saved, the previous columns SHALL be kept and the answer SHALL carry `fetchError`. When
the re-read left rows or objects out, the answer SHALL carry the `rowCapNotice` create gives. An edit that changes no stored
value SHALL request nothing.

#### Scenario: Raising the cap finds a later column
- **WHEN** a file's column starts in row 120, the source's cap is 100, and the owner patches `rowCap` to 150
- **THEN** the schema gains that column, and preview and the next run have the same columns

#### Scenario: The new path cannot be read
- **WHEN** the owner patches `objectKey` to an object that does not exist
- **THEN** the answer is `200` with `fetchError`, the new path is stored and the previous columns are kept

#### Scenario: Nothing changed
- **WHEN** the owner patches a source whose cap is 100 with `config: {rowCap: 100}`
- **THEN** the answer is `200` with the stored columns and nothing is requested from the bucket

### Requirement: Pipelines say what an edit broke
After an edit of a `gcs`, `s3`, `bigquery` or `snowflake` source a pipeline that reads it SHALL use the new settings on its next run. Nothing of the
pipeline SHALL be deleted by the edit. When a column a step uses is no longer among the source's columns, the pipeline's analysis or its
run SHALL name the step or the column.

#### Scenario: A used column is gone
- **WHEN** a pipeline step uses the column `amount` and the owner points the source at a file without it
- **THEN** the pipeline keeps its steps, and its analysis or its next run names what is missing

### Requirement: The source page edits Cloud Storage and S3 settings
The source detail panel SHALL offer "Edit settings" to the owner of a `gcs` or `s3` source: which files to read, the path,
prefix or pattern, all matching files or only the newest, the format and the row cap, prefilled from the stored config. The
bucket, and for S3 the region and endpoint, and the key's identity SHALL be shown but not editable, with the reason and the
advice to create a new source. The form SHALL say that another path reads other files of the bucket with the stored key. Only
changed keys SHALL be sent, after the confirmation that the source is re-read and how many pipelines read it.

#### Scenario: Changing only the row cap
- **WHEN** the owner changes the row cap of an S3 source to 200, saves and confirms the re-read
- **THEN** the PATCH body is `{config: {rowCap: 200}}`

#### Scenario: From newest of a prefix to one file
- **WHEN** the owner of a `newest` prefix source chooses "One file" and enters a path
- **THEN** the PATCH body clears `objectMatch` and `refreshMode` and sets `objectKey`, and nothing else

### Requirement: Previews from before an edit are dropped
When a config edit made in the app is saved, whether or not the re-read succeeded, the source page SHALL drop the preview it
shows and any preview answer still on its way, and the pipeline editor SHALL not reuse the sample of that source it kept from
before. A refused edit and a rename SHALL drop neither.

#### Scenario: The old preview goes
- **WHEN** the source page shows a preview and the owner saves a new path
- **THEN** the old rows are gone, and Preview reads the new file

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

### Requirement: Found columns are stored only while the settings they were read with are in force

A read of a source's columns (a refresh, the read of a config edit, or a create's first read) SHALL be stored only if no setting that shapes the
columns has changed since the read began. The comparison SHALL be made in the database transaction that stores the columns, on the locked source
row, so it holds when the read and the edit run on different backend instances. When such a setting has changed, nothing SHALL be written and the
stored columns SHALL stay as they are.

Settings that do not shape the columns SHALL be: `pagination`, `rateLimit`, `rowCap` and `maxResponseBytes` of a `rest_api` source, `rowCap` and
`tlsMode` of a `sql` source, and `rowCap` of a `bigquery` or `snowflake` source. A change of only these, or of the name, SHALL NOT refuse a read.
For a `rest_api` or `sql` source, a config edit SHALL read again exactly when it changes a setting that shapes the columns.

A refused refresh SHALL answer `409` with "This source changed while it was being read; try again" and SHALL write no audit event. A refused read
of an edit or a create SHALL answer `200` with that text in `fetchError`, no `inferredSchema`, and the source's settings as they are now.

#### Scenario: A refresh ends after an edit made on another instance

- **WHEN** a refresh is reading a source, another backend instance saves an edit of its endpoint and stores the new columns, and the refresh then
  ends
- **THEN** the new columns stay, and the refresh answers `409` with "This source changed while it was being read; try again"

#### Scenario: A refresh ends while the edit is being saved

- **WHEN** a refresh stores its columns while an edit of the query is written but not yet committed
- **THEN** the refresh waits for the edit and then stores nothing

#### Scenario: Two edits overlap

- **WHEN** a first edit's read ends after a second edit has saved other settings and stored their columns
- **THEN** the second edit's columns stay, and the first edit answers `200` with the text in `fetchError` and the second edit's settings and columns

#### Scenario: A row-cap edit or a rename during a read

- **WHEN** a REST source's endpoint is edited, and its row cap or its name is changed while the edit's read still runs
- **THEN** the columns that read found are stored

#### Scenario: An edit and an edit back

- **WHEN** a source is edited and edited back to the settings a running refresh began with
- **THEN** the refresh's columns are stored

### Requirement: A SQL source's sync settings are edited with an explicit choice about stored rows
For a `sql` source `syncMode` and `cursorColumn` SHALL also be editable, validated as on create. A PATCH SHALL take a top-level `clearStoredRows`, absent meaning false, only for a `sql` source. Without it no edit SHALL remove a stored row, except leftovers that a switch to `incremental` finds from an older version. With it but without a change of query, column or mode an edit SHALL be refused with `400`. An edit of the cursor
column, or back to `replace`, of a source that holds rows SHALL answer `409` with their number unless `clearStoredRows` is true. An edit of the query SHALL keep the rows and the last value unless it is true; keeping them SHALL be refused with `400` when the new query does not
have the cursor column with the same kind of type. Settings, clearing and a new name SHALL be written in one transaction. An edit that read the source earlier SHALL NOT put an old mode, column or query back. The rule that an access token cannot weaken TLS SHALL hold for these edits as for any other, judged on the source as read before any connection is made, and again on the stored one when writing. The edit form SHALL ask before rows are removed and show how many.

#### Scenario: A new query, rows kept
- **WHEN** the owner of an incremental source holding 5 rows adds a column to its query and keeps the rows
- **THEN** the 5 rows and the last value stay, the source lists its old columns and the new one, and the next run adds rows that have the new column

#### Scenario: Another column without confirmation
- **WHEN** a PATCH changes `cursorColumn` of a source holding 5 rows without `clearStoredRows`
- **THEN** it answers `409` naming 5 rows and changes nothing

#### Scenario: Back to all rows
- **WHEN** the owner confirms the switch back to `replace`
- **THEN** the stored rows and the last value are gone and each run reads the whole query

#### Scenario: A token and TLS
- **WHEN** an access token patches a `verify` source that keeps its password with `tlsMode: "insecure"` and a new `query`, `cursorColumn` or `syncMode`
- **THEN** it answers `403`, stores nothing and opens no connection to the database

#### Scenario: Two edits at once
- **WHEN** a row-cap edit that read the source before a switch to `incremental` is written after it
- **THEN** the source has the new row cap and stays `incremental`
