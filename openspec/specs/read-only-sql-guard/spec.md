# read-only-sql-guard Specification

## Purpose
One shared, dialect-aware read-only guard and connection probe that every SQL-family connector routes a query and a
connection test through, so read-only safety is reasoned about in one place.

## Requirements

### Requirement: Shared read-only guard is a strict superset of the keyword check
The system SHALL check every SQL source query with one shared guard, parameterised by dialect (`postgresql`,
`mysql`; any other value SHALL be checked under both dialects and rejected if either rejects). The guard SHALL reject
every query the previous keyword check rejected (case-insensitive whole-word `CREATE`, `DROP`, `ALTER`, `DELETE`,
`INSERT`, `UPDATE`, `TRUNCATE` anywhere in the raw text) with the same message text as before.

#### Scenario: Previously rejected keyword stays rejected with the same message
- **WHEN** the query is `SELECT 'please delete me' AS note`
- **THEN** the guard rejects it with the message
  `Query contains DDL/DML keywords (CREATE, DROP, ALTER, DELETE, INSERT, UPDATE, TRUNCATE) which are not permitted`

### Requirement: Stacked statements are rejected
The guard SHALL reject a query that contains more than one non-empty statement, where statements are separated by `;`
outside string literals, quoted identifiers and comments. A trailing `;` (followed only by whitespace, comments or
further `;`) SHALL be accepted.

#### Scenario: Two statements are rejected
- **WHEN** the query is `SELECT 1; SELECT 2`
- **THEN** the guard rejects it with a curated message stating that only a single statement is permitted

#### Scenario: Semicolon inside a literal or comment is not a separator
- **WHEN** the query is `SELECT ';' AS s /* ; */ FROM t;`
- **THEN** the guard accepts it

### Requirement: Comment-hidden and additional write statements are rejected
Before the additional checks the guard SHALL mask comments and blank string-literal and quoted-identifier bodies
using the dialect's lexical rules: in postgresql `--`, nested `/* */`, `'...'`, `E'...'`/`e'...'` (only when the
prefix is not preceded by an identifier character), dollar quotes (only when not preceded by an identifier character and the tag
does not start with a digit) and `"..."`; in mysql `#`, `--` followed by whitespace, `/* */`, backslash escapes in
`'...'`/`"..."` and backtick identifiers. In the mysql dialect (and for an unknown dialect) a query whose raw text contains `/*!` or `/*M!` SHALL be
rejected with a curated message (owner-approved exception to backward compatibility). A mysql `/*+ ... */` optimizer hint
SHALL be lexed as an ordinary comment ending at the first `*/`. A mysql `@` user-variable token (dots included) never
provides a qualifier dot. The guard SHALL reject a statement whose first keyword
is a write, privilege, session or administrative command (including `MERGE`, `COPY`, `GRANT`, `REVOKE`, `REASSIGN`, `DO`, `LOCK`,
`SET`, `VACUUM`, `OPTIMIZE`, `REPAIR`, and mysql `ANALYZE` except `ANALYZE [FORMAT = x] [(] SELECT|WITH|VALUES`) and any statement containing the keyword `INTO` outside a literal, identifier
or comment, except an `INTO` used as a column label, as the grammar reads it: directly preceded by `AS`; by a `.` that follows an unquoted word
(keywords included) not directly abutting a number, a quoted identifier, `)` or `]` (never a `.` that ends a numeric literal such as `1.`); or by `NAME` inside
`XMLELEMENT(` / `XMLPI(`. Keyword matching SHALL be token-based, and a postgresql numeric literal (digit groups `digit(_?digit)*`), including an exponent of
`e|E`, optional sign and digits, SHALL end before a following letter (so `1into` and `1e+1into` yield an `INTO`
token); in mysql an exponent number also ends before a letter (`1e1into` yields `INTO`) while any other digit-leading
word is one identifier (`1into`).
In the mysql dialect and for an unknown dialect the guard SHALL reject, with the fixed message
`Query must be read-only: CALL statements are not permitted`, a statement whose first keyword is `CALL` (after any
leading `(`), and a statement written as a JDBC call escape (`{call ...}` or `{? = call ...}`, any case and spacing),
both on the text as written (before connecting) and on the text the driver sends. This is an owner-approved exception to
backward compatibility (HEL-1943): a stored procedure that does its own transaction control can write past the
server-enforced read-only transaction on MySQL/MariaDB. In the postgresql dialect `CALL` SHALL NOT be rejected by this
rule.
Unterminated literals, quoted identifiers or comments SHALL be rejected. Matching SHALL be case-insensitive.

#### Scenario: Comment-hidden stacked write is rejected
- **WHEN** the query is `SELECT 1 /* x */ ; grant all on t to public`
- **THEN** the guard rejects it

#### Scenario: Additional keyword is rejected regardless of case
- **WHEN** the query is `CoPy (SELECT 1) TO '/tmp/x'` or `SELECT * INTO new_t FROM t`
- **THEN** the guard rejects it

#### Scenario: MySQL executable comments are refused
- **WHEN** the dialect is mysql and the query is `/*!50000 OPTIMIZE TABLE t */` or
  `SELECT /*!40001 SQL_NO_CACHE */ * FROM t`
- **THEN** the guard rejects it with a message naming executable comments

#### Scenario: A postgresql comment that starts with ! is an ordinary comment
- **WHEN** the dialect is postgresql and the query is `SELECT 1 /*! note */`
- **THEN** the guard accepts it

#### Scenario: Token-boundary tricks cannot hide INTO
- **WHEN** the dialect is postgresql and the query is `SELECT name'\' AS a, 1 INTO t4 -- '` or
  `SELECT 1 AS x$a$, 2 INTO t2 FROM y -- $a$`, `SELECT 1. INTO t`, `SELECT 1into t` or
  `SELECT name INTO t FROM a`
- **THEN** the guard rejects it

#### Scenario: Keyword inside a literal, identifier or comment does not trigger the new checks
- **WHEN** the query is `SELECT "copy", 'grant into merge' AS s, t.into FROM t -- merge into`, or (postgresql)
  `SELECT arr[1].into FROM a` or `SELECT xmlelement(name into)`
- **THEN** the guard accepts it

#### Scenario: MySQL CALL is refused
- **WHEN** the dialect is mysql or unknown and the query is `CALL p()`, `call p(1)`, `/* x */ CALL p()`,
  `{call p()}`, `{ CALL p() }`, the nested `{{call p()}}` or `{? = call f()}`
- **THEN** the guard rejects it with `Query must be read-only: CALL statements are not permitted`, before any connection
  is opened, and the connection test returns the same message

#### Scenario: CALL as a name stays accepted on mysql
- **WHEN** the dialect is mysql and the query is `SELECT ` + "`call`" + ` FROM t` or `SELECT 'call p()' AS s`
- **THEN** the guard accepts it

#### Scenario: PostgreSQL CALL is unchanged
- **WHEN** the dialect is postgresql and the query is `CALL p()`
- **THEN** this rule does not reject it

#### Scenario: A column label stays accepted
- **WHEN** the dialect is postgresql and the query is `SELECT 1 AS into`, `SELECT t.into FROM t` or
  `SELECT xmlelement(name into)`
- **THEN** the guard accepts it

#### Scenario: Any other INTO is refused
- **WHEN** a query of any dialect of the shared guard holds an `INTO` that is not a column label
- **THEN** the guard refuses it before any connection is opened

### Requirement: Re-check in the session's escape mode before running
Before running a stored query or the connection probe, the system SHALL re-run the guard after connecting, lexing in
the session's actual escape mode (postgresql `standard_conforming_strings`; mysql `NO_BACKSLASH_ESCAPES`,
`ANSI_QUOTES` and MariaDB `MSSQL` bracket identifiers, where `]]` is an escaped `]`); a mysql `sql_mode` flag outside the guard's allowlist of lexing-neutral and modelled flags SHALL
reject with the message `Query could not be checked: the database session uses an SQL mode the guard cannot analyse`. If the mode cannot be determined the guard SHALL be run in every mode and the query rejected if any
mode that lexes cleanly rejects it.

#### Scenario: Non-default escape mode cannot hide INTO
- **WHEN** a postgresql session has `standard_conforming_strings=off` and the stored query is
  `SELECT 'a\', ' INTO t5 -- '` (one literal then an output
  literal in the default mode; a literal, then `INTO t5`, then a comment when backslash escapes apply)
- **THEN** the query is rejected with the guard's curated message and not executed

### Requirement: Read-only queries stay accepted
The guard SHALL accept every read-only query the previous keyword check accepted that is a single statement (except
the owner-approved mysql executable-comment refusal and, for mysql and unknown dialects, the owner-approved `CALL`
refusal),
including CTEs, string literals containing `;` or the new keywords, quoted identifiers, a trailing `;`, comments, and
unquoted identifiers named like an unreserved new keyword (e.g. a column `copy`), and `into` used as a qualified
column name or output name.

#### Scenario: CTE is accepted
- **WHEN** the query is `WITH x AS (SELECT id FROM t) SELECT * FROM x`
- **THEN** the guard accepts it

### Requirement: Every SQL query path routes through the guard
Creating, inferring, testing, proposing and applying a `sql` source SHALL reject a query the guard rejects with `400`
before any connection is opened. Executing a stored `sql` query (preview, refresh, pipeline run) SHALL re-check it
and return the guard's curated message as the failure: a rejection in the default escape mode SHALL open no
connection; a rejection in the session's escape mode happens after connecting but before the query is prepared or sent.

#### Scenario: Stacked statement on create is rejected before connecting
- **WHEN** a `sql` source is created with query `SELECT 1; SELECT 2`
- **THEN** the response is `400` and no JDBC connection is opened

### Requirement: SQL connection probe
The SQL connection test SHALL run the guard on the configured query, then open a connection and run a `SELECT 1`
probe, and SHALL return ok only when the probe returns a row. Every failure SHALL be a curated message (the guard's
message, an egress/config refusal message, or `SQL connection failed`) and SHALL NOT contain the password, the raw
driver exception text or the configured query.

#### Scenario: Bad password yields the curated failure
- **WHEN** the connection test runs with a wrong password
- **THEN** it returns `SQL connection failed` and the password does not appear in the result

### Requirement: Judge what the driver sends and run it in a read-only transaction
After connecting, the system SHALL also run the guard on the driver's escape-rewritten text (`nativeSQL`), and for postgresql SHALL refuse with the single-statement message any query the pgjdbc driver would split into more than one statement (a trailing `;` or whitespace is not a statement). Every stored query and the connection probe SHALL run with autocommit off in a transaction the database enforces as read-only (`setReadOnly(true)`), rolled back afterwards. A write the database refuses in that transaction (SQLSTATE 25006) SHALL be reported as the fixed message `Query must be read-only: the database refused a write in a read-only transaction`, never the driver's text. A SELECT that calls a side-effecting function (for example `nextval`) is therefore refused. For mysql the system SHALL NOT rely on the driver's version-gated propagation: it SHALL issue `SET SESSION TRANSACTION READ ONLY` itself, verify the server-side flag is on, and otherwise refuse with the fixed message `Query could not be run: the database session could not be placed in a read-only transaction`.

#### Scenario: Side-effecting function is refused by the database
- **WHEN** a stored postgresql query is `SELECT nextval('s')`
- **THEN** execution fails with the fixed read-only message and the sequence is not advanced

#### Scenario: A driver-side split is refused
- **WHEN** a postgresql query is `SELECT 1 AS x<U+00A0>$a$ -- $a$ ; GRANT ALL ON TABLE t TO u`
- **THEN** the single-statement message is returned and nothing is prepared or executed

### Requirement: The stored-query guard decides before any rows-pool claim

Every SQL read SHALL run the read-only query guard on the stored query before it creates a direct-read rows unit or
takes or waits for any rows-pool claim, including the group claim a pipeline run takes for all of its roots. A query the guard refuses SHALL be refused with the guard's own message, at
once, whatever the state of the rows pool, and SHALL take no claim. A query the guard accepts SHALL take its claim
exactly as before. The in-session re-check, which needs a live connection, SHALL still run after the claim and the
connection.

#### Scenario: Refused query under a full rows pool

- **WHEN** the rows pool is full and a SQL read is made for a query the guard refuses
- **THEN** the read fails with the guard's message, not the busy message, without waiting for the claim budget and without taking a claim

#### Scenario: Pipeline run with a refused SQL root under a full rows pool

- **WHEN** the rows pool is full and a pipeline run, dry run, step or Output preview, or Output backfill has a SQL root whose stored query the guard refuses
- **THEN** the run fails at once with the guard's message, the same failure it gives with an empty pool, without taking the run's group claim

#### Scenario: Refused query answers the same whatever the pool state

- **WHEN** the same guard-refused query is read once with an empty rows pool and once with a full one
- **THEN** both reads fail with the same message and the route answers the same status

#### Scenario: Accepted query under a full rows pool

- **WHEN** the rows pool is full and a SQL read is made for a query the guard accepts
- **THEN** the read waits for its claim and fails with the busy message exactly as before
