## MODIFIED Requirements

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
or comment, except an `INTO` used as a column label: directly preceded by `AS`; by a `.` that follows an unquoted word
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
