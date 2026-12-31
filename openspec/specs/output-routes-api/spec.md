# output-routes-api Specification

## Purpose
Expose the Output persistence model (HEL-904/outputs-model) over HTTP so a pipeline node's
visualization can be created, read, updated, deleted, and previewed independently of any panel
placement.

## Requirements

### Requirement: Output CRUD is scoped to a pipeline and ACL-checked
The backend SHALL expose `GET/POST /api/pipelines/:id/outputs` and `GET/PATCH/DELETE
/api/outputs/:id`. Every route SHALL apply the same owner/grantee/other ACL evaluation as the
parent pipeline: owner or a grantee with pipeline-sharing access gets 200; an UNAUTHENTICATED
caller (or one with no ACL relationship at all, on the sharing-aware GET routes) gets 404
(existence not leaked); an AUTHENTICATED caller with no pipeline grant on `POST`/`GET
/api/pipelines/:id/outputs` gets **404** with the same body as an absent pipeline
(`AccessChecker.requireAccess`'s existence-not-leaked rule, HEL-1002; a viewer grantee still gets
**403** on `POST`). `PATCH`/`DELETE
/api/outputs/:id` are owner-only (RLS `outputs_update`/`outputs_delete`) — a non-owner grantee
gets **404** there (RLS makes the row invisible to the update/delete statement, not a 403). `POST`
SHALL accept `{ nodeStepId?, kind, name, config }`; `nodeStepId` absent or null SHALL bind the
Output to the pipeline root. **`OutputResponse.nodeStepId` is `Option[String]`, serialized via
`jsonFormat10` on a protocol with no `NullOptions` mixed in anywhere in this backend — a
root-bound Output's response has the `nodeStepId` key OMITTED entirely, never present as a
literal `null`** (same class of wire-shape imprecision as the `pipeline-shape-registry` delta's
`expand` `outputs` key).

#### Scenario: Owner creates an Output at the pipeline root
- **WHEN** the pipeline's owner calls `POST /api/pipelines/:id/outputs` with no `nodeStepId`
- **THEN** the response is `201 Created` with the `nodeStepId` key OMITTED from the raw response
  JSON entirely (not present as `null`) — asserted against the raw parsed JSON object, not just
  the unmarshalled case class, since `resp.nodeStepId shouldBe None` cannot distinguish "key
  omitted" from "key present as null"

#### Scenario: Authenticated caller with no pipeline grant gets 403 on create
- **WHEN** an authenticated user with no ACL relationship to the pipeline calls
  `POST /api/pipelines/:id/outputs`
- **THEN** the response is `404 Not Found` (HEL-1002: this scenario formerly asserted 403), identical in status and body to a nonexistent pipeline id

#### Scenario: Non-owner grantee gets 404 on PATCH/DELETE
- **WHEN** an editor grantee (not the owner) calls `PATCH` or `DELETE /api/outputs/:id`
- **THEN** the response is `404 Not Found` (owner-only RLS makes the row invisible to the write,
  not a 403)

### Requirement: DELETE /api/outputs/:id cascades to panels and reports removed placements
The backend SHALL delete every panel placement referencing the Output before deleting the Output
row, in the same transaction, and SHALL return the count and ids of the panels removed.

#### Scenario: Deleting an Output removes its placements
- **WHEN** `DELETE /api/outputs/:id` is called for an Output placed on two dashboards
- **THEN** the response is `200 OK` with `{ removedPanelIds: [<id>, <id>] }` and both panels no
  longer exist

### Requirement: GET /api/outputs/:id/rows returns paginated data rows
The backend SHALL expose `GET /api/outputs/:id/rows?offset=&limit=&sort=&filter=`, replacing
`GET /api/types/:id/rows`, returning the Output's node's materialized row snapshot
(`node_snapshots`), offset/limit paginated (mirroring `Page`/`PagedResult`'s existing convention
used by `GET /api/dashboards`/`GET /api/panels` — NOT a `page`/`pageSize` scheme). ACL is the same
sharing-aware `outputRepo.findById` select `GET /api/outputs/:id` uses.

`sort` is `<column>:<asc|desc>`. A column SHALL be treated as server-sortable only when it is
present in the Output's own declared `schema` (`OutputResponse.schema`) with a Structured
`DataFieldType` (`string`, `integer`, `float`, `boolean`, `timestamp`) — never inferred from
sampled row data. Ordering SHALL always include `row_index ASC` as a trailing tiebreaker,
regardless of the requested `sort`, so repeated paginated requests against an unchanged
sort/filter never duplicate or drop rows across pages. A numeric/timestamp cast failure on an
individual row's value (a malformed value in an otherwise correctly-typed column) SHALL sort that
row's key as `NULL` (last) rather than fail the request.

`filter` is a URL-encoded JSON object `{"quick"?: string, "columns"?: {[column]: string}, "ops"?:
[{"column": string, "op": "eq"|"in"|"gte"|"lte", "value"?: string, "values"?: string[]}]}`.
`quick`/`columns` retain HEL-1027's unchanged case-insensitive substring ("contains") semantics: a
`quick` term matches when ANY Structured-category column's value contains it; each `columns` entry
matches only its own column. `ops` entries add range/equality/list-membership matching:

- `eq` requires `value` (a single string); `in` requires `values` (1-100 strings; more than 100
  is a defined 400 naming the column); `gte`/`lte` require `value` and apply only to `integer`,
  `float`, or `timestamp` columns.
- Every `ops` value is compared using the same value-typed cast the column itself uses
  (`safe_numeric`/`safe_timestamptz` for numeric/timestamp columns, plain text for `string`/
  `boolean`) — a malformed `ops` value degrades to "no match" for that clause, never a `500`. Exception: an `eq`
  whose `value` is the empty string SHALL match every row whose cell is null or the empty string, whatever the
  column's cast (the "blank" rule shared with the filter step).
- `eq`/`in` on a given column SHALL be accepted only when that column is currently reported
  eq/in-eligible by `GET /api/outputs/:id/filter-capabilities` (see below) — a column whose actual
  distinct-value count in this Output's data exceeds the capability contract's cardinality bound
  is rejected as a defined 400 naming the column and operator, even though the column's TYPE would
  otherwise make `eq`/`in` structurally valid. This is the mechanism that keeps the rows endpoint
  and the capability contract from drifting apart: both resolve eligibility through the same
  underlying check.
- Multiple `ops` entries MAY target the same column (e.g. `gte` and `lte` together express a
  range) and are ANDed together, and with every active `quick`/`columns` term. Two entries naming
  the same column AND the same operator are rejected as a defined 400 (ambiguous).
- A `columns` entry or an `ops` entry naming a column that is not server-sortable-eligible (not in
  `schema`, or in the Content category) SHALL be rejected — see the error requirement below; the
  `quick` term is exempt from this rejection and silently excludes Content-category columns from
  its own match instead.

When `filter` is present and non-empty, the response's `total` SHALL be the count of rows matching
the filter (not the Output's raw row count) — the same value used to derive `hasMore` client-side.
When `filter` is absent, `total` is the Output's raw row count, unchanged from prior behavior.

#### Scenario: First page of rows
- **WHEN** `GET /api/outputs/:id/rows` is called with no query params on an Output with rows
- **THEN** the response is `200 OK` with the first page of rows using the endpoint's default
  offset (`0`) and limit (`200`)

#### Scenario: Negative offset is rejected
- **WHEN** `GET /api/outputs/:id/rows?offset=-1` is called
- **THEN** the response is `400 Bad Request`

#### Scenario: Sort ranks the whole Output, not one page
- **WHEN** `GET /api/outputs/:id/rows?sort=revenue:desc&limit=50` is called on an Output with more
  than 50 rows, where `revenue` is declared `integer` in the Output's `schema`
- **THEN** the response's 50 rows are the 50 HIGHEST `revenue` values across the ENTIRE Output, not
  merely the highest among the first 50 rows by `row_index`

#### Scenario: Sort is stable across pages
- **WHEN** two consecutive requests are made with the same `sort` and increasing `offset`, against
  an Output whose sort column has duplicate values
- **THEN** no row appears in both pages and no row is skipped

#### Scenario: Sorting on a non-declared or Content-category column is rejected
- **WHEN** `sort=<column>:asc` names a column absent from the Output's `schema`, or present with a
  Content-category type (`string-body`, `binary-ref`)
- **THEN** the response is `400 Bad Request` naming the offending column, and no rows are returned

#### Scenario: A malformed value in a numeric column does not fail the whole request
- **WHEN** `sort=quantity:asc` is requested and `quantity` is declared `integer`, but one row's
  `quantity` value is a non-numeric string
- **THEN** the response is `200 OK`; that row sorts after every row with a valid numeric value

#### Scenario: A calendar-invalid value in a timestamp column does not fail the whole request
- **WHEN** `sort=signup_date:asc` is requested and `signup_date` is declared `timestamp`, but one
  row's value is digit-shaped like a recognized format while being calendar-invalid (e.g.
  `2024-02-30`, a non-existent February 30th)
- **THEN** the response is `200 OK`; that row sorts after every row with a valid timestamp value —
  it never produces a `500` (a digit-shaped-but-calendar-invalid value is a distinct failure mode
  from a value that fails to match any recognized format shape at all, and both SHALL degrade to
  the same "sorts last" behavior, never an error)

#### Scenario: Filter narrows the whole Output, not one page
- **WHEN** `GET /api/outputs/:id/rows?filter=%7B%22quick%22%3A%22acme%22%7D&limit=50` (quick
  term `"acme"`) is called on an Output with more than 50 matching rows spread beyond the first 50
  by `row_index`
- **THEN** every returned row's rendered columns contain `"acme"` (case-insensitive), regardless of
  each matching row's position in the Output

#### Scenario: Range filter narrows the whole Output on a date column
- **WHEN** a `filter` with `ops: [{"column": "signup_date", "op": "gte", "value": "2026-01-01"},
  {"column": "signup_date", "op": "lte", "value": "2026-01-31"}]` is applied on an Output larger
  than one page, where `signup_date` is declared `timestamp`
- **THEN** every returned row's `signup_date` falls within the requested range, regardless of each
  matching row's position in the Output, and `total`/`hasMore` describe the filtered set

#### Scenario: In-list filter narrows the whole Output on a text column
- **WHEN** a `filter` with `ops: [{"column": "region", "op": "in", "values": ["US", "EU"]}]` is
  applied on an Output larger than one page, where `region` is declared `string` and is currently
  eq/in-eligible
- **THEN** every returned row's `region` is exactly `"US"` or `"EU"`, regardless of each matching
  row's position in the Output, and `total`/`hasMore` describe the filtered set

#### Scenario: eq/in on a column the capability contract does not currently allow is rejected
- **WHEN** a `filter` with an `eq` or `in` op names a column whose actual distinct-value count in
  this Output's data exceeds the capability contract's cardinality bound
- **THEN** the response is `400 Bad Request` naming the offending column and operator, even though
  the column's declared type would otherwise make the operator structurally valid

#### Scenario: gte/lte on a non-numeric, non-timestamp column is rejected
- **WHEN** a `filter` op `gte` or `lte` names a column declared `string` or `boolean`
- **THEN** the response is `400 Bad Request` naming the offending column and operator

#### Scenario: More than 100 in-list values is rejected
- **WHEN** a `filter` op `in` supplies more than 100 `values`
- **THEN** the response is `400 Bad Request` naming the offending column

#### Scenario: A malformed range/equality value does not fail the whole request
- **WHEN** a `filter` op `gte`/`lte`/`eq` on a numeric or timestamp column supplies a value that
  fails to parse under that column's cast
- **THEN** the response is `200 OK` with zero rows matching that clause (never a `500`)

#### Scenario: A malformed element inside an in-list does not fail the request or the other elements
- **WHEN** a `filter` op `in` on a numeric or timestamp column supplies `values` where one element
  fails to parse under that column's cast and the others are valid
- **THEN** the response is `200 OK`; rows matching a valid element are still returned, the
  malformed element matches no row, and the request never produces a `500`

#### Scenario: Filtered total drives hasMore
- **WHEN** a filter matches fewer rows than fit in one page
- **THEN** the response's `total` equals the matched row count and the client-computed `hasMore`
  (`offset + limit < total`) is `false`

#### Scenario: Filtering on a non-eligible column is rejected
- **WHEN** `filter=%7B%22columns%22%3A%7B%22notes%22%3A%22x%22%7D%7D` names a column
  (`notes`) that is Content-category or absent from `schema`
- **THEN** the response is `400 Bad Request` naming the offending column

#### Scenario: A zero-match filter on a populated Output reports `materialized: true`
- **WHEN** a filter is applied that legitimately matches zero rows of an Output whose underlying
  node has genuinely produced data (a specific-enough filter term, not a malformed one)
- **THEN** the response's `materialized` field is `true` and `items` is empty — this is
  distinguishable from, and SHALL NOT be reported the same as, an Output whose node has never
  produced any data at all (`materialized: false`); the filtered `total` being `0` SHALL NOT, by
  itself, ever be treated as evidence that the Output was never materialized

#### Scenario: A hostile column name is rejected, not executed
- **WHEN** `sort`, a `filter.columns` key, or a `filter.ops[].column` names a value containing SQL
  metacharacters (e.g. `'; DROP TABLE node_snapshots; --`)
- **THEN** the response is `400 Bad Request` (treated as an unrecognized/non-eligible column name)
  with no SQL error and no effect on any table

#### Scenario: eq with an empty value matches null and empty cells
- **WHEN** an Output's rows hold `team` = null, `""`, and `"red"` and are read with `ops: [{"column":"team","op":"eq","value":""}]`
- **THEN** the null and `""` rows are returned and the `"red"` row is not

### Requirement: GET /api/outputs/:id/panels lists placements
The backend SHALL expose `GET /api/outputs/:id/panels` returning every panel placement (id,
dashboardId, dashboardName) referencing the Output, for the delete-warning UI and the Output sheet.

#### Scenario: Output with no placements
- **WHEN** `GET /api/outputs/:id/panels` is called for an Output placed nowhere
- **THEN** the response is `200 OK` with `{ items: [] }`

### Requirement: GET /api/outputs/:id/assertion-status reports the node's last assertion outcome
The backend SHALL expose `GET /api/outputs/:id/assertion-status`, replacing
`GET /api/types/:id/assertion-status`, returning the last pipeline run's assertion outcome
(pass/fail/severity) for the Output's bound node.

#### Scenario: Node with a passing last run
- **WHEN** the Output's node's last run had no failing assertions
- **THEN** the response is `200 OK` with a passing assertion status

### Requirement: Lean paginated list endpoint for Outputs
The backend SHALL expose a paginated `GET /api/outputs?offset=&limit=` list endpoint scoped to
the OUTPUTS THE CALLER OWNS (`OutputRepository.findAllByOwner` — NOT sharing-aware, unlike
`GET /pipelines/:id/outputs`; a shared-but-not-owned Output does not appear here), returning
summary fields only (no full `schema`).

#### Scenario: Paginated Outputs list
- **WHEN** `GET /api/outputs?offset=0&limit=20` is called
- **THEN** the response is `200 OK` with at most 20 items owned by the caller and a total count

#### Scenario: A grantee-owned Output on a shared pipeline does not appear in another caller's list
- **WHEN** the caller owns pipeline P and has granted an editor a share on P, and the editor has
  created their OWN Output on P
- **THEN** `GET /api/outputs` for the pipeline owner does not include the editor's Output (it is
  visible via `GET /pipelines/:id/outputs`, but not via this owner-scoped list)

### Requirement: PATCH /api/outputs/:id partial-merges config, never replaces it
The backend SHALL expose `PATCH /api/outputs/:id` accepting any subset of `{ name, config }`,
owner-only-ACL-scoped like the other Output write routes. When `config` is provided, its top-level fields SHALL
be merged into the existing `config` object rather than replacing it wholesale: a top-level key present in the patch
replaces that key's stored value, and every stored top-level key absent from the patch is kept unchanged. No
top-level key is deep-merged (HEL-1313: the former one-level deep merge of `legend`, `tooltip`, `seriesColors` and
`axisLabels` is removed; no renderer reads those keys, and they are now unknown config keys). Absent-vs-null
`RequestValidation` normalization (HEL-362/HEL-623 idiom) applies: an absent key leaves the existing value untouched,
while an explicit `null` clears it.

#### Scenario: A patch replaces only the keys it names
- **WHEN** `PATCH /api/outputs/:id` is called with `{ "config": { "compare": "7d" } }` on a chart Output whose stored
  config also has `chartType` and `fieldMapping`
- **THEN** the response is `200 OK`, the stored `compare` is `"7d"`, and `chartType` and `fieldMapping` are unchanged

#### Scenario: Partial chart.legend merges instead of being rejected
- **WHEN** (superseded by HEL-1313) `PATCH /api/outputs/:id` is called with a `legend` config key that is not already
  stored with that exact value
- **THEN** the response is `400` naming `legend` as an unknown config key (no renderer reads it; chart styling lives on
  the panel's `appearance.chart`), and the stored config is unchanged

#### Scenario: Same partial-merge holds for tooltip, seriesColors, and axisLabels
- **WHEN** (superseded by HEL-1313) a patch sends `tooltip`, `seriesColors` or `axisLabels` with a value different from
  the stored one
- **THEN** the response is `400` naming the key, exactly as for `legend`; re-sending a stored value unchanged is
  accepted and leaves it stored as-is (no deep merge)

#### Scenario: Absent config leaves the Output unchanged
- **WHEN** `PATCH /api/outputs/:id` is called with `{ "name": "Renamed" }` and no `config` key
- **THEN** the Output's `config` is unchanged and only `name` is updated

### Requirement: Teardown-by-tag cascades to an Output's placements
Removing a tagged pipeline's Outputs via the teardown/tag-cascade path SHALL also remove any
dashboard placements referencing those Outputs.

#### Scenario: Tag-cascade delete removes placements along with outputs
- **WHEN** `teardown_resources` removes all resources under a tag that includes a pipeline with
  placed Outputs
- **THEN** both the pipeline's Outputs and the dashboard placements referencing them are removed

### Requirement: GET /api/outputs/:id/filter-capabilities reports per-column filter operators
The backend SHALL expose `GET /api/outputs/:id/filter-capabilities`, ACL-scoped identically to
`GET /api/outputs/:id/rows` (`outputRepo.findById`). For every column present in the Output's
declared `schema` with a Structured `DataFieldType`, the response SHALL list exactly the operators
`GET /api/outputs/:id/rows`'s `filter` will currently accept for that column: `contains` always;
`gte`/`lte` for `integer`/`float`/`timestamp` columns; `eq`/`in` only when the column's actual
distinct-value count in this Output's `node_snapshots` data is at or below the capability
contract's cardinality bound. A column absent from `schema`, or present with a Content-category
type, SHALL NOT appear in the response at all. Two Outputs sharing identical column types MAY
report different operators for the same column name when their underlying data's cardinality
differs — the contract SHALL be derived from the Output's own data, never from column type alone.

#### Scenario: A low-cardinality column reports eq and in
- **WHEN** an Output's `region` column (declared `string`) has 12 distinct values across all of
  its rows
- **THEN** the response lists `region` with operators including `contains`, `eq`, and `in`

#### Scenario: A high-cardinality column of the same declared type does not report eq or in
- **WHEN** a different Output's `notes` column (also declared `string`) has thousands of distinct
  values across its rows
- **THEN** the response lists `notes` with `contains` only — `eq`/`in` are absent

#### Scenario: A Content-category or undeclared column is omitted entirely
- **WHEN** the Output's `schema` includes a `string-body` column, or the underlying data has a
  field never declared in `schema`
- **THEN** that column does not appear anywhere in the response

#### Scenario: The contract and the rows endpoint never disagree
- **WHEN** the capability contract for an Output reports a given column as eq/in-eligible (or not)
- **THEN** `GET /api/outputs/:id/rows`'s `filter.ops` accepts (or rejects) `eq`/`in` on that exact
  column consistently with the contract, for the same Output at the same point in time

### Requirement: GET /api/outputs/:id/distinct-values returns capped, frequency-ordered values
The backend SHALL expose `GET /api/outputs/:id/distinct-values?column=`, ACL-scoped identically to
`GET /api/outputs/:id/rows`. The named `column` SHALL be rejected with a defined 400 naming the
column unless it is currently reported eq/in-eligible by `GET /api/outputs/:id/filter-capabilities`
for this same Output. On success, the response SHALL contain that column's distinct non-null
values across the Output's `node_snapshots` data, each paired with its occurrence count, ordered by
occurrence count descending, capped at the same bound `filter-capabilities` uses to decide eq/in
eligibility.

#### Scenario: Distinct values are capped and frequency-ordered
- **WHEN** `GET /api/outputs/:id/distinct-values?column=region` is called on an eq/in-eligible
  `region` column
- **THEN** the response's `values` list is ordered by descending occurrence count and contains at
  most as many entries as the capability contract's cardinality bound

#### Scenario: A column without eq/in eligibility is refused
- **WHEN** `GET /api/outputs/:id/distinct-values?column=notes` is called on a column the
  capability contract does not report as eq/in-eligible (high cardinality, Content-category, or
  absent from `schema`)
- **THEN** the response is `400 Bad Request` naming the column

#### Scenario: A hostile column name is rejected, not executed
- **WHEN** `GET /api/outputs/:id/distinct-values?column=` is called with a value containing SQL
  metacharacters (e.g. `'; DROP TABLE node_snapshots; --`)
- **THEN** the response is `400 Bad Request`, with no SQL error and no data leakage

### Requirement: Output config writes validate config.compare
Every write that persists an Output's `config` (Output create, Output update after its partial merge, single-call
pipeline creation, the grounding of a pipeline proposal's Outputs, and the patch-set preview of an Output update) SHALL accept `config.compare` only when it is absent,
`null`, or one of the strings `previous_run`, `1d`, `7d`, `30d`, or `custom:<d>`, where `<d>` is an ISO-8601 duration
in days, hours, minutes and seconds (`PnDTnHnMnS`) that is positive and at most 365 days. Any other value, including
a non-string, a week/month/year duration or a different letter case, SHALL be rejected with 400, and nothing SHALL be
persisted. Proposal grounding, which reports per-Output problems rather than failing the request, SHALL report an
invalid `compare` as that Output's `validationError`.

#### Scenario: Valid compare values are accepted
- **WHEN** an Output is created or updated with `compare` set to `previous_run`, `7d` or `custom:PT6H`
- **THEN** the write succeeds and the stored config carries that value

#### Scenario: Invalid compare is rejected
- **WHEN** an Output is created, updated, previewed in a patch set, or created in a single-call pipeline create with `compare` set to `2d`, `7D`, `custom:P1W`, `custom:-PT1H`,
  `custom:P400D`, `custom:P`, `custom:PT`, an overflowing duration or the number 7
- **THEN** the response is 400 and the stored config is unchanged

#### Scenario: Invalid compare in a pipeline proposal
- **WHEN** a pipeline proposal names an Output whose `compare` is invalid
- **THEN** that Output's grounding result carries a `validationError` naming `compare`

#### Scenario: Clearing compare
- **WHEN** an Output update sets `compare` to `null`
- **THEN** the write succeeds and the Output has no comparison

### Requirement: Rows responses carry the full-filtered-set metric value for metric Outputs
`GET /api/outputs/:id/rows` and the public `GET /api/dashboards/:dashboardId/panels/:panelId/rows` SHALL include a
`metric` key when the Output's kind is `metric`, a row
filter is applied, and `offset` is `0`, and SHALL omit the `metric` key otherwise. When the Output's config resolves to a metric field, `metric` SHALL be
`{"field": string, "agg": string|null, "value": number|null}` and `value` SHALL be the metric computed
with the history summary's field-selection rule and aggregation semantics over EVERY row matching the filter, in
ascending row order regardless of any requested `sort`, independent of `limit`, or `null` when there is no finite value.
When the config resolves to no metric field, `metric` SHALL be present as `null`, matching the stored history
summary. The public route's behaviour here is the public-dashboards panel rows route, specified in this capability. The public response SHALL keep its existing `items`, `total`, `offset` and
`limit` keys unchanged; both responses SHALL be described by JSON Schemas that allow the optional `metric`.

#### Scenario: Filtered aggregate covers rows beyond the page
- **WHEN** a metric Output with `aggregation: {value: "amount", agg: "sum"}` has 500 rows matching the filter and the request is `offset=0&limit=200`
- **THEN** `metric.value` is the sum of `amount` over all 500 matching rows, and `items` still holds 200 rows

#### Scenario: Unfiltered or non-first page omits the metric
- **WHEN** the request has no filter, or `offset` is greater than `0`, or the Output kind is not `metric`
- **THEN** the response has no `metric` key

#### Scenario: Metric with no valid field
- **WHEN** a filtered request targets a metric Output whose config maps only `label`
- **THEN** the response has `"metric": null`

#### Scenario: Public route parity
- **WHEN** the same filtered request is made through the public panel rows route for a panel bound to that Output
- **THEN** the public response's `metric` object is identical to the authenticated route's, and its `items`/`total`/`offset`/`limit` keys are as before

### Requirement: Output responses report history-payload availability
Every Output returned by `GET /api/pipelines/:id/outputs`, `POST /api/pipelines/:id/outputs`, `GET /api/outputs/:id`,
`PATCH /api/outputs/:id` and `GET /api/outputs` SHALL carry a read-only boolean `historyPayloadsAvailable`. It SHALL be
true exactly when the owner of the Output's pipeline is on a tier whose payload retention keeps at least one run
(runs > 0 and age > 0). It SHALL be derived from the pipeline owner's tier, never from the requesting user's tier,
and SHALL NOT be settable by a client. It SHALL be resolved only for Outputs the caller is already authorized to read.

#### Scenario: Free-tier pipeline owner
- **WHEN** the pipeline's owner is on the free tier (default retention 0 runs)
- **THEN** each of that pipeline's Outputs is returned with `historyPayloadsAvailable: false`

#### Scenario: Beta or owner tier pipeline owner
- **WHEN** the pipeline's owner is on the beta or owner tier
- **THEN** each of that pipeline's Outputs is returned with `historyPayloadsAvailable: true`

#### Scenario: Cross-tier editor grantee
- **WHEN** a free-tier editor grantee reads or patches an Output on a beta-owned pipeline
- **THEN** the response carries `historyPayloadsAvailable: true` (the pipeline owner's tier, not the caller's)

#### Scenario: Client cannot set it
- **WHEN** a PATCH body's `config` includes `historyPayloadsAvailable`
- **THEN** the top-level response field still reflects the pipeline owner's tier

### Requirement: Output responses report history-payload limits
Every Output response that carries `historyPayloadsAvailable` (`GET/POST /api/pipelines/:id/outputs`,
`GET/PATCH /api/outputs/:id`, `GET /api/outputs`) SHALL also carry a read-only object `historyPayloadLimits` with
`maxRows` (integer), `maxBytes` (integer), and `tiers` holding `free`, `beta` and `owner`, each with `maxRuns`
(integer) and `maxAgeDays` (integer). The values SHALL be the payload-history limits the running server enforces,
including any environment overrides, and SHALL NOT be settable by a client.

#### Scenario: Default limits
- **WHEN** the server runs with no payload-history overrides and an Output is fetched
- **THEN** `historyPayloadLimits` is `{"maxRows":1000,"maxBytes":1048576,"tiers":{"free":{"maxRuns":0,"maxAgeDays":0},"beta":{"maxRuns":10,"maxAgeDays":7},"owner":{"maxRuns":30,"maxAgeDays":30}}}`

#### Scenario: Overridden limits
- **WHEN** the server's payload-history config sets max rows to 500 and beta retention to 5 runs / 3 days
- **THEN** every Output response's `historyPayloadLimits` reports `maxRows: 500` and beta `maxRuns: 5`, `maxAgeDays: 3`

#### Scenario: Client cannot set it
- **WHEN** a PATCH body's `config` includes `historyPayloadLimits`
- **THEN** the top-level response field still reflects the server's configured limits

### Requirement: Output config writes reject unknown keys per kind
Every write that persists an Output's `config` (Output create, Output update, single-call pipeline creation, the
grounding of a pipeline proposal's Outputs, and the patch-set preview and apply of an Output update) SHALL accept only
top-level keys in the Output kind's known-key set. Every kind SHALL accept `fieldMapping`, `compare` and
`historyPayloads`; additionally chart SHALL accept `chartType`, `aggregation`, `chartOptions`, `annotation`, `referenceLines`, `referenceBands`; metric
SHALL accept `aggregation`, `label`, `unit`, `format`, `conditionalFormats`; table SHALL accept `columnOrder`, `columnFormats`, `columnSort`,
`columnFilters`, `pinnedColumns`, `conditionalFormats`; collection SHALL accept `layout`, `format`,
`conditionalFormats`; timeline SHALL accept `sort`; markdown
SHALL accept `content`. A write that introduces a key outside that set, or changes the stored value of one, SHALL be
rejected with 400 whose message names every offending key and, where one exists, a did-you-mean suggestion; nothing
SHALL be persisted. On an update, an unknown key whose value equals the value already stored under that key SHALL be
accepted unchanged, and writing `null` to an unknown key that is currently stored SHALL be accepted and store JSON `null` under it, so
stored legacy keys never block an update or a read-modify-write round trip. Restoring an Output's journaled prior config
(patch-set rollback, undo) SHALL NOT be subject to this requirement. Reads SHALL never validate config keys.

#### Scenario: Typo'd key is rejected with a hint, for each kind
- **WHEN** an Output of each kind is created with its known config plus a typo'd key (e.g. chart `chartTyp`, metric
  `lable`, table `columnOrdr`, collection `layot`, timeline `sortt`, markdown `contnet`)
- **THEN** the response is 400, the message names the typo'd key and suggests the intended key, and no Output exists

#### Scenario: Key valid for another kind is rejected
- **WHEN** a table Output is created with `chartType`
- **THEN** the response is 400 naming `chartType` as not a table config key

#### Scenario: Stored legacy key does not block an update
- **WHEN** an Output whose stored config carries `metricLabel` is updated with `{ "config": { "compare": "1d" } }`, and
  separately with its full stored config (including `metricLabel` unchanged) plus `compare`
- **THEN** both updates return 200, `metricLabel` is still stored, and `GET /api/outputs/:id` returns it
- **WHEN** that Output is updated with `{ "config": { "metricLabel": null } }`
- **THEN** the response is 200 and `GET /api/outputs/:id` returns `"metricLabel": null` (stored as JSON null; the
  shallow merge is unchanged)

#### Scenario: Changing a stored legacy key is rejected
- **WHEN** that Output is updated with `{ "config": { "metricLabel": "New" } }`
- **THEN** the response is 400 naming `metricLabel` and suggesting `label`

#### Scenario: Single-call create and proposal grounding
- **WHEN** a single-call pipeline create names an Output with an unknown config key, or a pipeline proposal does
- **THEN** the create is 400 naming the key, and the proposal's Output carries a `validationError` naming the key

#### Scenario: conditionalFormats is accepted on metric, table and collection
- **WHEN** a metric, table or collection Output is created with a valid `conditionalFormats` list
- **THEN** the write succeeds

#### Scenario: conditionalFormats is rejected on chart, timeline and markdown
- **WHEN** a chart, timeline or markdown Output is created with `conditionalFormats`
- **THEN** the response is 400 naming `conditionalFormats` as not a config key of that kind

### Requirement: Output config writes validate aggregation and chartType
Every Output config write listed above (except restoring journaled prior config) SHALL, when the written
`aggregation` differs from the stored one (always on create), accept `aggregation` only as `null` (chart/metric), as
`{ groupBy, agg, yField }` on a chart Output, or as `{ agg }` or `{ value, agg }` on a metric Output, where every named
field is a non-empty string, `agg` is one of `count`, `sum`, `avg`, `min`, `max`, and no other field is present. When
such a write sets a non-null metric `aggregation`, the resulting config SHALL name its field via `fieldMapping.value` or
`aggregation.value`, and when both are present they SHALL be equal; a metric with a null or absent aggregation needs no
field. A chart Output whose resulting `chartType` is `scatter`, `heatmap` or `histogram` SHALL NOT carry a non-null
`aggregation` (these chart types never aggregate) when the write changes either key from its stored value.
`chartType`, when written, SHALL be `null` or one of `bar`, `line`, `pie`, `scatter`, `heatmap`, `histogram`. When a
write changes `chartOptions.histogram.binCount` from its stored value, the new value SHALL be absent, `null` or a whole
number from 2 to 100. Any violation SHALL be a 400 with a message naming `aggregation`, `chartType` or `binCount` and
the problem; nothing SHALL be persisted.

#### Scenario: Well-formed chart aggregation is accepted and rendered
- **WHEN** a bar chart Output is created with `aggregation: { groupBy: "region", agg: "sum", yField: "amount" }`
- **THEN** the write succeeds and a dashboard panel bound to it plots one bar per region with the summed amount

#### Scenario: Malformed chart aggregation is rejected
- **WHEN** a chart Output is written with `aggregation` missing `yField`, with `agg: "median"`, or metric-shaped
  `{ value, agg }`
- **THEN** the response is 400 naming `aggregation`

#### Scenario: Aggregation on a scatter chart or a non-aggregating kind is rejected
- **WHEN** a chart Output with `chartType: "scatter"` is written with a non-null `aggregation`, or a table Output is
  written with any `aggregation`
- **THEN** the response is 400 naming `aggregation`

#### Scenario: Aggregation on a heatmap or histogram is rejected
- **WHEN** a chart Output with `chartType: "heatmap"` or `"histogram"` is written with a non-null `aggregation`, or a
  stored aggregated bar chart is patched to `chartType: "histogram"`
- **THEN** the response is 400 naming `aggregation`

#### Scenario: Histogram bin count is validated
- **WHEN** a chart Output is written with `chartOptions.histogram.binCount` of 1, 101, 2.5 or `"10"`
- **THEN** the response is 400 naming `binCount`
- **WHEN** it is written with `binCount` 2, 100 or `null`
- **THEN** the write succeeds

#### Scenario: Metric aggregation shapes
- **WHEN** a metric Output is written with `fieldMapping.value: "amount"` and `aggregation: { agg: "sum" }`, or with
  `aggregation: { value: "amount", agg: "sum" }` and no `fieldMapping.value`
- **THEN** the write succeeds
- **WHEN** a metric Output is written with `aggregation: { agg: "sum" }` and no field, or with
  `fieldMapping.value: "a"` and `aggregation: { value: "b", agg: "sum" }`
- **THEN** the response is 400 naming `aggregation`
- **WHEN** a metric Output is written with `{ fieldMapping: {}, aggregation: null }` or `{ fieldMapping: { label: "x" } }`
- **THEN** the write succeeds

#### Scenario: Rollback restores a value the new rules reject
- **WHEN** a patch set changes a stored scatter chart carrying an aggregation to `chartType: "bar"` and is rolled back
- **THEN** the rollback succeeds and the original scatter config with its aggregation is restored

#### Scenario: Unknown chartType is rejected
- **WHEN** a chart Output is written with `chartType: "area"`
- **THEN** the response is 400 naming `chartType`

### Requirement: Chart Output config accepts and validates reference lines and bands
In addition to the chart keys of the per-kind known-key set, a chart Output's `config` SHALL accept the top-level keys
`referenceLines` and `referenceBands` on every Output config write path (Output create, Output update, single-call
pipeline creation, pipeline-proposal grounding, patch-set preview and apply of an Output update); no other kind SHALL
accept them. `referenceLines` SHALL be `null` or an array of at most 5 objects `{value, label?, tone?}`;
`referenceBands` SHALL be `null` or an array of at most 3 objects `{from, to, label?, tone?}` with `from` less than
`to`. `value`, `from` and `to` SHALL be finite JSON numbers; `label`, when present, a string of 1 to 60 characters
containing at least one non-whitespace character (stored as sent); `tone`, when present, one of `neutral`, `success`, `warning`, `error`; no other item keys SHALL be
accepted. When a write changes either key from its stored value, a violation SHALL be a 400 whose message names the
key (and the offending item index) and the problem, and nothing SHALL be persisted. Values are accepted regardless of
the Output's `chartType`.

#### Scenario: Valid reference lines and bands round-trip
- **WHEN** a chart Output is created with `referenceLines: [{"value": 95, "label": "SLO", "tone": "warning"}]` and
  `referenceBands: [{"from": 0, "to": 50, "tone": "success"}]`
- **THEN** the response is 201 and `GET /api/outputs/:id` returns both keys unchanged

#### Scenario: Caps are enforced
- **WHEN** a chart Output is written with 6 reference lines, or with 4 reference bands
- **THEN** the response is 400 naming `referenceLines` (respectively `referenceBands`)

#### Scenario: Malformed items are rejected
- **WHEN** a chart Output is written with a line whose `value` is `"95"`, a label of 61 characters, a whitespace-only label, a
  tone of `"red"`, an extra item key, or a band whose `from` is not less than `to`
- **THEN** the response is 400 naming the key and the specific problem, and no change is persisted

#### Scenario: Clearing and other kinds
- **WHEN** a chart Output's `referenceLines` is updated to `null` or `[]`
- **THEN** the update succeeds
- **WHEN** a metric Output is created with `referenceLines`
- **THEN** the response is 400 naming `referenceLines` as not a metric config key

#### Scenario: Single-call pipeline create validates reference marks
- **WHEN** a single-call pipeline create names a chart Output with 6 reference lines
- **THEN** the create is 400 naming `referenceLines` and nothing is created

### Requirement: Rows responses are in the Output's schema order
`GET /api/outputs/:id/rows`, `GET /api/dashboards/:dashboardId/panels/:panelId/rows` and `GET /api/outputs/:id/history/:point/rows` SHALL write each row's keys in the Output's declared schema order, then any key the schema does not name in ascending code-point order, and SHALL carry a `columns` array in that same order: the schema names present in at least one row of the page (every schema name on an empty page), then the other keys seen on the page. `columns` reveals nothing the Output's rows do not already expose. Clients SHALL build column order from `columns`, not from the order of a parsed row's keys or a natural sort. This changes the default column order of existing panels with no column config or no x-axis mapping from alphabetical to schema order.

#### Scenario: Wire key order
- **WHEN** an Output's schema is `zeta, 10, alpha` and its rows are read
- **THEN** each row's keys appear in the response body in the order `zeta, 10, alpha` and `columns` is `["zeta", "10", "alpha"]`

#### Scenario: Key outside the schema
- **WHEN** a stored row holds a key the Output's schema does not name
- **THEN** that key follows the schema columns, in ascending code-point order, in both the row and `columns`

### Requirement: DELETE /api/outputs/:id requires current pipeline edit access
`DELETE /api/outputs/:id` SHALL, in addition to the existing creator-only rule, require the caller to be the parent
pipeline's owner or a current `editor` grantee at the time of the delete. A caller failing either rule SHALL get
`404 Output not found` and nothing SHALL be deleted. `PATCH /api/outputs/:id` applies the same rule (see "PATCH
/api/outputs/:id requires current pipeline edit access").

#### Scenario: Creator who lost edit access gets 404
- **WHEN** the Output's creator holds only a `viewer` grant on the pipeline, or none, and calls `DELETE`
- **THEN** the response is `404 Output not found` and the Output and its placements remain

#### Scenario: Non-owner grantee still gets 404
- **WHEN** an `editor` grantee who did not create the Output calls `DELETE /api/outputs/:id`
- **THEN** the response is `404 Output not found`, as before

### Requirement: PATCH /api/outputs/:id requires current pipeline edit access
`PATCH /api/outputs/:id` (including an empty body) SHALL write only when the caller created the Output AND is, inside
the write's transaction, the parent pipeline's owner or a current `editor` grantee. A caller failing either rule SHALL
get `404 Output not found` and nothing SHALL be written. A patch-set edit that updates an Output, and the rollback of such
an edit, SHALL apply the same rule. No caller SHALL gain the right to edit an Output they did not create.

#### Scenario: Creator downgraded to viewer cannot edit their Output
- **WHEN** user B created Output O on A's pipeline P as an editor, B's grant is now `viewer`, and B calls
  `PATCH /api/outputs/O` with a new name
- **THEN** the response is `404 Output not found` and O's name and config are unchanged

#### Scenario: Grant revoked or downgraded between the read and the write
- **WHEN** B, the creator and a current `editor`, sends a PATCH and B's grant is revoked or downgraded to `viewer`
  after the request's read of the Output but before its update
- **THEN** the response is `404 Output not found` and nothing is written

#### Scenario: Owner and current editor still edit their own Output
- **WHEN** the pipeline owner, or a current `editor`, patches an Output they created
- **THEN** the response is `200` with the updated Output, as before

### Requirement: Output config writes validate chartOptions keys and value types

Every Output config write (create on `POST /api/pipelines/:id/outputs`, `PATCH /api/outputs/:id`, the Outputs of a
single-call `POST /api/pipelines`, a patch-set / proposal output create or update, and a pipeline draft save) SHALL
judge `config.chartOptions` against this accepted shape, and reject any violation with a 400 whose message names the key
path starting at `chartOptions`:

- `chartOptions` is an object or `null`; each of its entries is one of `line`, `bar`, `pie`, `scatter`, `histogram`,
  whose value is an object or `null`.
- `line`: `smooth`, `showPoints`, `areaFill`, each a boolean.
- `bar`: `orientation` one of `vertical`, `horizontal`; `stacking` one of `none`, `stacked`, `normalized`; `barGapPct`
  a number from 0 to 100.
- `pie`: `donutHolePct` a number from 0 to 90; `showPercentLabels` a boolean.
- `scatter`: `sizeField`, `colorField`, each a string.
- `histogram`: `binCount` a whole number from 2 to 100.
- Every known entry or option value may also be `null` (treated as absent). A `null` for an unknown entry or option is
  accepted only when that path is stored (it clears it); otherwise it is rejected like any unknown key.

The message SHALL start `Invalid chartOptions:`, SHALL name paths only from this vocabulary, SHALL name an unknown key
only when that key is a short plain identifier (otherwise a fixed placeholder stands in for it), SHALL suggest a known
key of the same entry that shares a 5-character prefix with (or is within edit distance 2 of) an unknown key, SHALL
list at most 10 problems, and SHALL never contain a value from the request.

Only what a write introduces or changes is judged: a `chartOptions` path whose written value equals the value stored at
the same path is accepted unjudged. Three restore paths that write back previously stored config, and that no request
body reaches, are never judged: patch-set rollback, pipeline draft-save undo, and patch-set undo of bound Outputs.

#### Scenario: A near-miss key gets a suggestion

- **WHEN** a chart Output is written with `chartOptions: {"bar": {"stacked": true}}`
- **THEN** the 400 message names `chartOptions.bar.stacked` and suggests `stacking`

#### Scenario: binCount violations use the same message shape

- **WHEN** a chart Output is written with `chartOptions.histogram.binCount` of 101
- **THEN** the 400 message names `chartOptions.histogram.binCount` and its range 2 to 100

#### Scenario: Null for an unknown key

- **WHEN** a fresh chart Output is written with `chartOptions: {"bar": {"stacked": null}}` or `{"area": null}`
- **THEN** the response is 400 naming that path
- **WHEN** an Output storing `chartOptions.bar.stacked: true` is PATCHed with `chartOptions: {"bar": {"stacked": null}}`
- **THEN** the write succeeds

#### Scenario: An unknown option key is rejected naming its path

- **WHEN** a chart Output is created or updated with `chartOptions: {"bar": {"stacked": true}}`
- **THEN** the response is 400, the message names `chartOptions.bar.stacked`, and nothing is written

#### Scenario: An unknown chart-type entry is rejected

- **WHEN** a chart Output is written with `chartOptions: {"area": {}}`
- **THEN** the response is 400 naming `chartOptions.area`

#### Scenario: A wrongly typed or out-of-range value is rejected without echoing it

- **WHEN** a chart Output is written with `chartOptions.bar.stacking` of `"stack"`, `chartOptions.line.smooth` of
  `"yes"`, or `chartOptions.pie.donutHolePct` of 95
- **THEN** the response is 400 naming that path and its accepted values or range, and the message does not contain the
  written value

#### Scenario: Every option the product reads is accepted

- **WHEN** a chart Output is written with every option key above set to a valid value, or with any of them `null`
- **THEN** the write succeeds and the config is stored as sent

#### Scenario: Every write path validates the same way

- **WHEN** the same invalid `chartOptions` is sent through each Output config write path listed above
- **THEN** each rejects it naming the same key path and writes nothing: a 400 on every path except a patch-set output update edit, which keeps the patch-set contract for edit failures (200 with `edits: []` and a `failure` naming the path)

#### Scenario: A stored Output holding an unknown key keeps working

- **GIVEN** a chart Output whose stored config holds `chartOptions: {"bar": {"stacked": true, "stacking": "stacked"}}`
  written directly to the database
- **WHEN** it is read (`GET /api/outputs/:id`, its rows, a dashboard panel placing it) or a PATCH changes only a
  non-`chartOptions` key
- **THEN** each succeeds, and the stored `chartOptions` is returned and rendered unchanged

#### Scenario: A PATCH touching chartOptions on such an Output judges only what it changes

- **GIVEN** the same stored Output
- **WHEN** a PATCH re-sends `chartOptions` with `bar.stacked: true` unchanged and `bar.stacking` changed to
  `"normalized"`
- **THEN** the write succeeds
- **WHEN** a PATCH sends `chartOptions` with `bar.stacked` changed to `false`
- **THEN** the response is 400 naming `chartOptions.bar.stacked`
- **WHEN** a PATCH sends `chartOptions` without `bar.stacked`
- **THEN** the write succeeds and the stored `chartOptions` no longer holds it

### Requirement: A rows read names the saved table it read
`GET /api/outputs/:id/rows` and `GET /api/dashboards/:dashboardId/panels/:panelId/rows` SHALL answer with `version`, an
opaque string that is the same for two reads of the same saved rows and different once a write has changed them. A read
that a write overtook SHALL get a value no other read has. A read of a table without a version row (never written, or not
since versions began) SHALL carry no `version`. The price and limits of the joint read do not change.

#### Scenario: Two pages of one table
- **WHEN** two pages of an Output are read with no write between them
- **THEN** both carry the same `version`
