## MODIFIED Requirements

### Requirement: The owner can patch a REST or SQL source's config

`PATCH /api/data-sources/:id` SHALL accept an optional `config` object alongside the optional `name`. For a `rest_api`
source the editable keys SHALL be `pagination`, `rateLimit`, `rowCap`, `maxResponseBytes`, `endpoint`, `method`,
`queryParams`, `headers`, `body`, `bodyContentType`, `rootSelector` and `parameters`. For a `sql` source they SHALL be
`rowCap`, `query` and `tlsMode` (HEL-1864: the one editable connection field). A key absent from `config` SHALL keep its
stored value. An explicit `null` on an optional key SHALL clear it, so a cleared `rowCap`, `maxResponseBytes`,
`pagination` or `rateLimit` falls back to its default and a cleared `tlsMode` falls back to `verify`. The next run of any
pipeline reading the source SHALL use the new config.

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

### Requirement: A data-shaping edit re-infers the schema

When a patch changes the value of `endpoint`, `method`, `queryParams`, `headers`, `body`, `bodyContentType`,
`rootSelector` or `parameters` (REST) or `query` (SQL), the server SHALL save the edit and then re-infer the source's
schema with the new config. On success the stored inferred schema SHALL be replaced. On a fetch failure the edit SHALL
stay saved, the previous inferred schema SHALL be kept, and the response SHALL carry `fetchError`. An edit that changes
only `pagination`, `rateLimit`, `rowCap`, `maxResponseBytes` or `tlsMode` SHALL NOT fetch from the source. A response to
a PATCH with `config` SHALL have the create response shape `{source, inferredSchema?, fetchError?, rowCapNotice?}`; a
PATCH without `config` SHALL return the data source as before.

#### Scenario: Endpoint change re-infers

- **WHEN** the owner changes a REST source's `endpoint` and the new endpoint returns rows with a new column
- **THEN** the response carries `inferredSchema` with that column and the listed source's schema includes it

#### Scenario: Failed fetch keeps the edit and the old schema

- **WHEN** the owner changes a REST source's `endpoint` to one that returns `500`
- **THEN** the response is `200` with `fetchError`, the new endpoint is stored, and the previous schema is kept

#### Scenario: Re-inference re-detects column types

- **WHEN** a REST source was created with the numeric column `amount` overridden to type `string`, and the owner changes
  the endpoint to one that still returns numeric `amount`
- **THEN** the re-inferred schema types `amount` as detected from the new data (numeric), not `string`

#### Scenario: Tuning-only edit does not fetch

- **WHEN** the owner patches only `rowCap`
- **THEN** no request is made to the source and the response has neither `inferredSchema` nor `fetchError`

#### Scenario: A TLS mode edit does not fetch

- **WHEN** the owner patches only a SQL source's `tlsMode`
- **THEN** no connection is made to the database and the response has neither `inferredSchema` nor `fetchError`

### Requirement: The source detail panel edits REST and SQL settings

The source detail panel SHALL offer "Edit settings" to the owner of a `rest_api` or `sql` source. The REST form SHALL
edit every REST editable field, prefilled with the stored config (including `rowCap`, `maxResponseBytes` and
`rateLimit`), with the connector shown but not editable; the SQL form SHALL edit `query`, `rowCap` and the TLS
verification setting (`tlsMode`), with the other connection fields shown but not editable, and SHALL show the insecure
warning while `tlsMode` is `insecure`. On save the client SHALL send exactly the keys whose controls the user changed,
with a cleared optional field sent as `null`; saving an untouched form SHALL send no request. Before saving any
data-shaping change, the UI SHALL ask for confirmation that says the source is re-read and its column types re-detected,
and, when pipelines read the source, how many. A returned `fetchError` SHALL be shown, and a `400` message SHALL be shown
on the form.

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
