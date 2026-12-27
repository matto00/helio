## Context

See proposal.md. Pattern: `bigquery` (HEL-527, 2211, 2218, 2252) for the driver and rows, `s3` (HEL-568) for the newest
wiring of a flagged kind with a secret. Snowflake facts below are from docs.snowflake.com, read 2026-12-26; the pages
carry no date of their own. Nothing here has run against Snowflake.

## Checkpoint answers

**1. SQL REST API, not JDBC.**

| | JDBC driver | SQL REST API |
| --- | --- | --- |
| Size | 4.4.2: a 99 MB jar (or a 7 MB thin jar and its dependencies). 5.0.1: 30 MB for Linux, with a native library | nothing added |
| Known vulnerabilities | none open for 4.4.2 or 5.0.1 (osv.dev, 2026-12-26); 8 past advisories, 3 of them in 2026 | none added |
| Egress guard and deadline | opens its own connections, also to cloud storage for results; the guard cannot pin them | every request through `PinnedExchange`; results come from the account host |
| Row and byte limits | the driver holds result chunks of 16 to 160 MB | each cell is counted before it is kept |
| Cancel | `Statement.cancel` and a query timeout (5.0.0 ignored the timeout; fixed in 5.0.1, Dec 14 2026) | a cancel call per statement, plus a server-side `timeout` in the request |
| Testing without an account | a mocked driver proves little | a loopback server speaks the documented wire format |

**2. Key pair only.** The SQL API lists OAuth, key pair, workload identity and programmatic access tokens (PAT)
(`developer-guide/sql-api/authenticating`, `.../reference`): no password. Password-only sign-in is also ending:
"Aug. 2026 - Oct. 2026: strong authentication for ALL users"; people need a second factor and service users cannot use a
password (`user-guide/security-mfa-rollout`; reader and trial accounts are exempt; dates may move per account). A PAT is
the documented replacement, but by default its user needs a network policy, and Helio has no fixed outbound address to
allow (`docs/deployment.md`); it also expires, after 15 days by default. The config stores `authMethod: "key_pair"`, so
a PAT can be added later without a migration.

**3. Cost.** A warehouse is billed per second with a 60-second minimum at every start
(`user-guide/cost-understanding-compute`) and stops after 10 idle minutes by default (`sql/create-warehouse`).

| Action | Statements | Can start a warehouse |
| --- | --- | --- |
| Test connection | `EXPLAIN` | no (`sql/explain`: "does not require a running warehouse"; a little cloud-services use) |
| Create, infer, refresh | the query with `LIMIT 0` | assume yes |
| Preview of the source | `EXPLAIN`, then the query | yes |
| Opening a pipeline page: one sample per root source, by itself | the same | yes |
| Selecting or changing a step in the editor, by itself | the same | yes |
| Each Output's preview after a run or save, and on opening its editor, by itself | the same, once per Output | yes |
| Pipeline run, scheduled or not | the same | yes, every run |

The automatic rows exist today for every live kind (`useSourceSamples`, `useStepPreviewFetch`, `refreshVisibleOutputPreviews`), and
an editor the pipeline is shared with triggers them on the owner's credits. An X-Small warehouse is 1 credit an hour, so an hourly
schedule that starts it each time costs at least 0.4 credits a day, and about 4.4 with the default auto-suspend. BigQuery has a 1 GiB
cap from its dry run; Snowflake bills time, not bytes, so the cap here is time: a statement stops after 30 s at most.
What softens it: Snowflake answers an identical query from its result cache for 24 hours while the data is unchanged
(`user-guide/querying-persisted-results`), so every read of a source sends the same text and parameters.

**Decided at the checkpoint (2026-12-26, relayed by the driver).** REST API; key pair only (this replaces "password OR key-pair"
in the ticket's criteria); the automatic reads stay as they are in this ticket, with the cost notice and the flag off. HEL-2288
makes Snowflake and BigQuery samples load only on request and must be on main before either flag is turned on;
`docs/feature-flags.md` names it as a condition of `snowflakeSource`.

Form text: "Helio runs your query on your Snowflake warehouse and uses your credits, at least one minute each time the
warehouse starts. That happens on every pipeline run and preview, and when someone opens or edits a pipeline that uses
this source. Create source and Infer schema can start the warehouse too. Testing the connection does not start a
warehouse." The docs add the schedule arithmetic, a low `AUTO_SUSPEND` and a resource monitor.

## Decisions

**D1 Requests.** `SnowflakeStatements`: `POST /api/v2/statements?async=true`, `GET .../{handle}` (polled from 250 ms to 1 s;
`202`, `429` and `503` mean "not yet"), `GET .../{handle}?partition=n`, `POST .../{handle}/cancel`. `async=true` because a
synchronous call can hold the reply for 45 s with no handle to cancel. Body: `statement`, `timeout` (the seconds left, at
least 1), `warehouse`, `role`, `database`, `schema`, and `parameters`: `multi_statement_count` `"1"`, `rows_per_resultset` (row
cap plus one, also for a preview, which stops reading earlier), `client_result_chunk_size` 16, `query_tag` `helio` and the
output formats of D9. A submit is never retried; `429` or `503` there is an error. The handle must match `[0-9a-fA-F-]{8,64}`; a URL in a reply is never
used; redirects fail. Code `391908` (an incomplete result, sent with `200`) is a read-limit error.

**D2 One streaming path.** Partitions are sized by Snowflake (the reference shows 14 MB and 44 MB) and are gzipped after the
first, so the 8 MiB whole-body read of `RestRequestIssuer` does not fit. `SnowflakeHttp` uses `PinnedExchange.resolve` and
`PinnedExchange.apply` as the issuer does (same guard, pin and deadline) and feeds the body, through a bounded gunzip when
`Content-Encoding` is `gzip`, to Jackson's non-blocking parser (`jackson-core` 2.18.11, already on the classpath and pinned;
declared directly, no new artifact). Reading stops at the wanted row count. Rows before the metadata are kept raw up to
8 MiB, then a read-limit error. A non-2xx body is read to `RemoteErrorText.MaxBodyBytes`.

**D3 Limits.** Each request takes `ReadReservations.begin` (one of the owner's 4 slots, an 8 MiB body reservation). That
reservation stands for the one cell being parsed, at most 4,000,000 characters (about 8 MB, briefly twice that while it is
copied); a longer one is a read-limit error. Each cell is priced when it is complete, checked against what is left of the read's 192 MB and charged to
the shared rows pool, before it is kept, so a row of many large cells stops in the middle of the row. `CountedRows` (count,
charge, close) is extracted from `BigQueryHeldRows`, and the string and number prices of `BigQueryRowEstimate` become
package-visible; BigQuery specs stay unedited. The reader enforces the row cap plus one itself, so truncation is proven.
Totals of one read, over all its parts, since no part has a body limit: 256 MiB of reply bytes counted after expansion (skipped
fields and whitespace included), the 192 MB of kept values (every cell is priced, a null too, so cells are bounded), and the
deadline. The gunzip emits at most 64 KiB at a time and each piece is counted before it is parsed, so a small part that expands
enormously stops at the total having held one piece. A giant cell stops at 4,000,000 characters while it is still arriving.

**D4 Deadline and cancel.** One deadline for the whole read: 15 s for test, infer, create, refresh, preview and sample (under
Pekko's 20 s request timeout, as S3), 30 s for what goes through the run engine: runs and step previews, as every kind today.
The sample service has its own engine, which gets a second driver instance with 15 s. When a read ends with its statement not
finished, for any reason, one cancel is sent with a 5 s limit of its own, not awaited. If the submit's reply was lost, `timeout`
still stops the statement. The timeout text says a suspended warehouse may still have been starting. A cancel can fail (network,
`422`, its own limit); it is logged by its class only and not repeated. The customer may then still be billed for the statement
until its `timeout` (never past the read's deadline by more than the rounding to a whole second), then for the warehouse until
its auto-suspend, 10 minutes by default. The docs say so.

**D5 Read-only.** *Layer 1*, `ReadOnlySqlGuard` dialect `snowflake`, with its own scanner (`SnowflakeSqlLexer`): `'..'` with
backslash and doubling, `"..."` identifiers, `$$..$$`, `--` and `/* */`.
- The statement must start with `SELECT`, `WITH` or `(` (an allow-list) and be balanced in parentheses.
- Refused anywhere in the raw text, inside strings and comments too: the seven words of `ddlDmlPattern`, `->>` and `SYSTEM$`.
  A `SELECT SYSTEM$...` can change the account; `->>` chains statements and could leave the subquery below.
- Refused as code: a `;` other than one trailing (which is not sent), `CALL`, `AS PROCEDURE`, `INTO`, `IDENTIFIER(`, `TABLE(`
  followed by a string or a variable, `@`, and, directly after `FROM` or `JOIN`, a string that starts with `@` or a cloud URL.
- Refused because the reading is unsure: `//`, a nested `/*`, a carriage return without a newline inside a `--` comment, `$$`
  after an identifier character, anything unterminated.

*Layer 2*, on Snowflake: `EXPLAIN USING TEXT SELECT * FROM (<newline>query<newline>)` must succeed before the query is sent.
Snowflake compiles it without running it, and inside those parentheses only a query fits. To leave them a text needs a `)`
the scanner missed and then `->>` or a second statement; `->>` is refused in the raw text, and `multi_statement_count` 1 (*layer 3*)
stops the second. The schema read is that same subquery with `LIMIT 0`, so it needs no `EXPLAIN` first.

*Accepted, and not stopped by any layer:* `TABLE(f())` where `f` is a table function or a procedure (Snowflake allows only
procedures that read there), and functions with outside effects that the role may call (external functions, sequences, AI
functions that bill). The role is the boundary, and the default `DEFAULT_SECONDARY_ROLES = ('ALL')` widens it, so the docs ask
for a `TYPE = SERVICE` user that holds only a read role, with `DEFAULT_SECONDARY_ROLES = ()`. Staged files are refused to keep the
source to tables and views, not for safety: reading one is a read.
The query runs as written, not as the subquery, because an outer level drops its `ORDER BY` (`constructs/limit`). `EXPLAIN`
fails on `INFORMATION_SCHEMA` objects, so those cannot be read.

**D6 Account and host.** `SnowflakeAccount.parse`: 1 to 4 labels joined by `.`, each
`[A-Za-z0-9]([A-Za-z0-9_-]{0,61}[A-Za-z0-9])?`, at most 200 characters. The host is always that text, lower-cased, `_` replaced by
`-` (a documented equal form; Java sends no TLS server name for a host with `_`), plus the constant `.snowflakecomputing.com`,
https, port 443. A URL, a `privatelink` label and a `cn-` region are refused with their own text. The egress guard still runs.

**D7 Key.** `SnowflakePrivateKey.parse`: one unencrypted PKCS#8 PEM, RSA of 2048 bits or more; an encrypted or PKCS#1 key gets its
own message with the `openssl` command. Redacted `toString`. The PKCS#8 decode is shared with `ServiceAccountKey`. Each request
carries an RS256 JWT made by the JDK (`iss` = `ACCOUNT.USER.SHA256:<fingerprint>`, `sub` = `ACCOUNT.USER`, upper case, the account as
typed; for a locator only its first label), valid 5 minutes. The key never leaves Helio. Storage as S3: one
`connector_credentials` row `snowflake:<sourceId>`, written and deleted with the source in one transaction, read with the owner's
id. Config: `authMethod`, `keyFingerprint` and `hasPrivateKey`, not the key. The JWT is scrubbed from error text (`RestTokenRedaction`).

**D8 The address and the key stay together.** The config cannot be edited (as BigQuery, GCS, S3; the row "S3, GCS, BigQuery
source config" of HEL-2274's D7), so another account always means a new source and the key again.

**D9 Types** (names matched in any case). `fixed` with scale 0 → `integer` (outside a Long: text, as BigQuery); other `fixed`, `real`, `decfloat` → `float`
(`NaN`, `inf` → null); `boolean`; `date` and `time` → `string`; `timestamp_ltz`, `_tz` → `timestamp` in UTC; `timestamp_ntz` →
`timestamp` read as UTC (Snowflake's default type has no zone; the docs say so); everything else → `string`. The docs describe the
default timestamp text in two ways that disagree, so the request sets the documented output formats (`YYYY-MM-DD`,
`HH24:MI:SS.FF9`, ISO 8601 with nine decimals and the offset) and the reader accepts only those: any other text stays as it is, never
a guessed date. Number bounds as `BigQueryTypes`. Two columns with one name are refused, and more than 8 names with one hash code.

**D10 Flag and wiring.** `FeatureFlags.SnowflakeSource`, off for every tier, readiness on the connector master key. The driver
asks for the owner's flag (the caller's for a draft) before the key is read and refuses without a gate.
`ConnectorAuthType.KeyPair("key_pair")`, a generic brand after `webhook`, generic icon, no logo. Every place that names `s3` gets a
`snowflake` arm, found with a fresh `git grep`. V175: the newest list on `origin/main` plus `snowflake`, copied again right before the merge
(V171 to V174 belong to HEL-2257, 606, 2271 and 2272 and reach main first). Stored JSON is parsed with HEL-2270's `StoredJson.parse` once it is on main.

**D11 MCP.** No create tool: the BigQuery and SQL tools take a secret as input, GCS and S3 have none, and that is stricter.

**D12 Form.** `SnowflakeForm` in `ui/forms/`: account, user, key (paste or file, cleared after save), warehouse, role, database and
schema (optional), query, cost note, Test connection, Infer schema, Create. Create needs no inference first, since both run a
statement. Names are sent as typed ("as Snowflake shows them, usually in capitals").

## Risks / Trade-offs

- [The wire format is only documented, never observed] → the owner's checklist (`first-real-test.md`): sign-in (also an account name
  with `_`, in both forms), async submit, `EXPLAIN`, `rowType` on `LIMIT 0`, timestamps, gzip partitions, the row limit, the result cache, cancel, and that a connection test leaves a suspended warehouse suspended.
- [A network policy refuses Helio] → Snowflake's error is shown; docs. [A slow warehouse start] → the timeout text; try again.

## Planner Notes
Self-approved: no config edit, no logo, 15 s interactive deadline, no staged files.