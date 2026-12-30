# snowflake-connector Specification

## Purpose
Lets a user read one Snowflake query result into helio as a live, read-only source over Snowflake's SQL API, signed in with a key pair whose
private key helio stores encrypted and never sends, with bounded reads and a stated cost, and is off unless `snowflakeSource` is on.

## Requirements

### Requirement: Create a Snowflake source
`POST /api/sources` with `type: "snowflake"` SHALL accept a config with `account`, `user`, `warehouse`, `role`, `query` and a
write-only `privateKey` (all required), and optional `database`, `schema` and `rowCap` (1..25000). Every field SHALL be checked
before anything is stored or sent. On success the source and its encrypted key SHALL be stored in one transaction and the
response SHALL be `201` with the source and the create fetch-error envelope. The column types SHALL come from the result
metadata Snowflake reports. Afterwards only `query`, `database`, `schema`
and `rowCap` SHALL be editable (see `source-config-edit`).

#### Scenario: A valid create infers a typed schema
- **WHEN** a user creates a `snowflake` source and Snowflake reports columns `ID fixed(38,0) not null` and `NAME text`
- **THEN** the response is `201` with no `fetchError`, the schema has `ID` as `integer` not nullable and `NAME` as `string`
  nullable, and a preview returns the rows

#### Scenario: A missing field is refused
- **WHEN** a create leaves out the warehouse, the role, the user, the query or the key
- **THEN** the response is `400` naming the field, and nothing is stored

#### Scenario: Another account needs a new source and its key
- **WHEN** a config edit of a `snowflake` source names the account, user, role, warehouse or key
- **THEN** the response is `400` telling the user to create a new source, and the stored config and key are unchanged

### Requirement: The account leads only to Snowflake
The account identifier SHALL be one to four dot-separated labels of letters, digits, `-` and `_`. The request host SHALL
always be that identifier (lower case, `_` as `-`) followed by the constant `.snowflakecomputing.com`, over https, and
every request SHALL pass the egress guard. A redirect SHALL NOT be followed and no URL from a reply SHALL be used. A
`privatelink` account and one in a China region (`cn-`) SHALL be refused with a message that says why.

#### Scenario: Identifiers that could change the host are refused
- **WHEN** the account is `evil.com/`, `a@evil.com`, `a:443`, `a#b`, `a%2eb`, `a..b`, an address in URL form, a host name ending in `.snowflakecomputing.com` or `.cn` (any case, with or without a trailing dot), an empty string,
  or holds a space, a control character or a letter outside ASCII
- **THEN** the create is refused with `400` and no host is looked up

#### Scenario: Ordinary identifiers are accepted
- **WHEN** the account is `myorg-account123`, `acme-marketing_test_account` or `xy12345.us-east-2.aws`
- **THEN** the hosts are `myorg-account123.snowflakecomputing.com`, `acme-marketing-test-account.snowflakecomputing.com` and
  `xy12345.us-east-2.aws.snowflakecomputing.com`

### Requirement: Sign-in uses a key pair and the key stays in Helio
The private key SHALL be an unencrypted PKCS#8 RSA key of at least 2048 bits; any other text SHALL be refused with a
message that never quotes it. The key SHALL be stored encrypted, SHALL be read with the source owner's id, and SHALL be
deleted with the source. Requests to Snowflake SHALL carry a signed token valid for at most five minutes, never the key.
No API response, MCP result, error message or log line SHALL contain the key or a token; a response carries `authMethod`
(`key_pair`), `hasPrivateKey` and `keyFingerprint` instead. No password sign-in SHALL be offered.

#### Scenario: Responses carry no key material
- **WHEN** a `snowflake` source is created, listed, renamed, previewed and refreshed
- **THEN** none of those bodies contains any part of the private key

#### Scenario: Unsuitable keys are refused
- **WHEN** a create sends an encrypted key, a PKCS#1 key, an elliptic-curve key, a 1024-bit key or other text
- **THEN** the response is `400` with a fixed message for that case, holding no part of the input, and nothing is stored

#### Scenario: Snowflake receives a token, not the key
- **WHEN** a source is read
- **THEN** every request has a bearer token whose signature the user's public key verifies, whose issuer names the account, user and
  key fingerprint, and no request contains the key

#### Scenario: A refused sign-in is an envelope
- **WHEN** Snowflake answers `401` during a create
- **THEN** the response is `201` with a `fetchError` about the sign-in, without the token

### Requirement: Reads are read-only
A query SHALL be refused before any request when the read-only guard's Snowflake mode rejects it. The guard SHALL accept only a
single statement that starts with `SELECT`, `WITH` or an opening parenthesis, and SHALL refuse data and schema changes,
the `CALL` command and anonymous procedures, chained statements (`;`, or `->>` anywhere in the text), staged files named with `@`
outside a string or as a string directly after `FROM` or `JOIN`, `SYSTEM$` anywhere in the text, names given as a string or variable (`IDENTIFIER(...)`, `TABLE('...')`), and any
text it cannot read with certainty. A table function or a procedure used as `TABLE(f())` is accepted. Before the user's own
statement is sent, Snowflake SHALL have compiled it as a subquery without running it; when that fails it SHALL NOT be sent. The
schema read sends only that subquery form with `LIMIT 0`, never the user's own statement. A query over `INFORMATION_SCHEMA`
cannot be compiled that way and SHALL fail with Snowflake's error.

#### Scenario: Snowflake syntax that could write is refused by the guard
- **WHEN** a query is `CALL p()`, `WITH p AS PROCEDURE () ... CALL p()`, `SELECT 1; DROP TABLE t`, `SELECT 1 ->> GRANT ROLE r TO USER u`,
  `SELECT * FROM @stage/file.csv`, `SELECT * FROM '@my stage/file.csv'`, `SELECT * FROM TABLE('t')`,
  `SELECT SYSTEM$CANCEL_QUERY('x')`, `EXECUTE IMMEDIATE $$...$$` or `SELECT 1) , (SELECT 2`
- **THEN** it is refused with a fixed read-only message and no request reaches Snowflake

#### Scenario: A chain hidden in a string or a comment is refused
- **WHEN** a query holds `->>` or `SYSTEM$` inside a string or a comment
- **THEN** it is refused by the guard

#### Scenario: Forbidden text inside a dollar-quoted string or a comment does not hide code
- **WHEN** a query hides a second statement behind `$$`, a backslash-escaped quote, a comment or a doubled quote
- **THEN** the guard reads the query as Snowflake does, or refuses it

#### Scenario: Snowflake refuses the compiled form
- **WHEN** the guard accepts a query but Snowflake refuses it as a subquery
- **THEN** the read fails and the query itself is never sent

#### Scenario: Ordinary queries are accepted
- **WHEN** a query is a `SELECT` or a `WITH ... SELECT` with quoted identifiers, casts, `QUALIFY`, a trailing `;`, `--` comments,
  `WHERE handle = '@bob'` or `EXTRACT(YEAR FROM '2024-01-01'::DATE)`
- **THEN** it is accepted and sent as written, without the trailing `;`

### Requirement: Every request shares one deadline and a stopped read is cancelled
A read SHALL have one deadline over every lookup, connection, reply and wait: 30 seconds for a pipeline run and 15 seconds for
a test, create, infer, refresh, preview and sample. At the deadline the read SHALL fail with a message that also names a starting warehouse
as a possible cause. Every statement SHALL carry the time left as its own server-side timeout. When a read ends while its
statement is still running, Helio SHALL ask Snowflake to cancel that statement.

#### Scenario: A slow query is cancelled
- **WHEN** Snowflake still reports the statement as running at the deadline
- **THEN** the read fails with the timeout message and Snowflake receives one cancel for that statement

#### Scenario: The cancel fails
- **WHEN** the cancel request is refused or gets no answer
- **THEN** the read's own answer is unchanged and not delayed, and the statement still carried a server-side timeout that ends with the read

#### Scenario: A silent server does not hold the read
- **WHEN** Snowflake accepts the connection and sends nothing, or stops in the middle of a partition
- **THEN** the read ends at the deadline and its slot, reservations and rows are given back

### Requirement: Rows and bytes are limited before rows are built
A read SHALL ask Snowflake for at most the row cap plus one row, SHALL stop reading once it has them, and SHALL report truncation when more rows
exist. Each value SHALL be counted against 192 MB for the read and against the shared rows pool before it is kept, so a read stops in the
middle of a row that is too large, and a partition SHALL be read as a stream whatever its size. A value of more than 4,000,000
characters SHALL be refused as a read limit while it is still arriving. One read SHALL accept at most 256 MiB of reply bytes in total, counted
after expansion and including content it skips. A reply that says the result is incomplete SHALL fail the read.

#### Scenario: One very wide row stops part way
- **WHEN** one row has 100 values of 3,900,000 characters each
- **THEN** the read fails with the total-size message before the row's last value is read, and holds no more than the total limit

#### Scenario: A large compressed partition is read in bounded memory
- **WHEN** a result has a second, gzip-compressed partition that is larger than 8 MiB when expanded
- **THEN** its rows are returned in order up to the row cap

#### Scenario: The total limit stops the read
- **WHEN** the rows pass 192 MB
- **THEN** the read fails with the total-size message and asks for no further partition

#### Scenario: A small part that expands enormously
- **WHEN** a gzip part of a few hundred kilobytes expands past 256 MiB
- **THEN** the read fails with a read-limit message once the total is passed, without ever holding the expanded part

#### Scenario: One giant value
- **WHEN** one value is hundreds of megabytes long
- **THEN** the read fails with the value-size message after about 4,000,000 of its characters, and the rest is not read

#### Scenario: Truncation is reported
- **WHEN** the row cap is 100 and the query has 250 rows
- **THEN** 100 rows are returned and the read is reported as truncated

### Requirement: Snowflake types map to helio types
Whole numbers SHALL be `integer`, other numbers `float`, booleans `boolean`, the three timestamp types `timestamp` in UTC (one without a zone is read as
UTC), and every other type `string`: dates as `YYYY-MM-DD`, times as `HH:MM:SS`, semi-structured values as JSON text. A null SHALL be JSON `null`. A
result with two columns of the same name SHALL be refused. The request SHALL name the text format of dates, times and timestamps, and a value in any
other form SHALL be kept as its text, never turned into another date.

#### Scenario: Every type maps as specified
- **WHEN** a result holds one column of each type in the documented wire format, including nulls
- **THEN** the schema and the values match the mapping above

### Requirement: The user is told what a read costs
The form SHALL say, next to the query, that reading runs the query on the user's warehouse and uses their credits, at least one minute each time the
warehouse starts, that this happens on every pipeline run, scheduled runs included, and when the user, or someone who can edit a pipeline that
uses the source, asks for a sample or preview of it, that opening or editing a pipeline does not read the source, that creating the source or
inferring its schema can start the warehouse too, and that a connection test does not start a warehouse. Reads of one unchanged source SHALL send the same statement and parameters. A
connection test SHALL send only a statement that Snowflake compiles and does not run. A schema read SHALL ask for no rows.

#### Scenario: A connection test runs no query
- **WHEN** a user tests the connection
- **THEN** the only statement sent starts with `EXPLAIN`

#### Scenario: A schema read asks for no rows
- **WHEN** a source is created, inferred or refreshed
- **THEN** the only statement sent is the query as a subquery with `LIMIT 0`

### Requirement: The kind is behind a flag
The `snowflakeSource` flag SHALL be off for every tier. While it is off for the caller, the tile SHALL be hidden and create, infer, test and config edit SHALL
answer `403 FEATURE_OFF`. While it is off for a source's owner, every read of it SHALL be refused before the key is read, and the source and its data
SHALL be kept. The flag SHALL be off whenever the connector master key is not set.

#### Scenario: An owner without the flag
- **WHEN** a pipeline over a `snowflake` source runs and the flag is off for the source's owner
- **THEN** the run fails with the "turned off for this account" message, no key is decrypted and no request is sent

### Requirement: No agent handles the key
helio-mcp SHALL NOT offer a tool that takes a Snowflake key or password. Its read tools SHALL show a `snowflake` source without
key material.

#### Scenario: Tool list
- **WHEN** the MCP tools are listed
- **THEN** none creates a `snowflake` source
