## Context

`SqlConnectorDriver.checkQuery` (`backend/src/main/scala/com/helio/domain/connectors/SqlConnectorDriver.scala:56-65`) is
`(?i)\b(CREATE|DROP|ALTER|DELETE|INSERT|UPDATE|TRUNCATE)\b` over the raw text. Callers: `SourceService.validateSqlCreate`
(create + inline-root dry run), `inferSql`, `testSql`; `PipelineProposalService:310`; `PipelineProposalAnalyze:272`.
`execute`/`fetch`/`inferSchema(config)`/`testConnection` never re-check, so preview, refresh and pipeline runs trust the
create-time check. `testConnection` runs no query. Dialects: `postgresql`, `mysql`. See proposal.md and ticket.md.

## Goals / Non-Goals

**Goals:** one guard + one probe in `domain/connectors`, dialect-parameterised, adoptable by a future connector with no
re-derivation; strict superset of today's rejections; no read-only query newly rejected (corpus-proven).
**Non-Goals:** see proposal.md Non-goals (pooling and role docs stay in HEL-534; read-only txn is in scope, D6).

## Decisions

**D1. Guard = old regex on raw text AND new checks on masked text.** `ReadOnlySqlGuard.check(query, dialect)` first runs
the existing regex on the raw text with the existing message, unchanged, so every old rejection (including keywords
inside literals, e.g. `SELECT 'delete'`) stays rejected with the same text — the superset holds by construction. The new
checks run on a masked copy (comments removed, literal/quoted-identifier bodies blanked), so they cannot fire on text
inside a literal, identifier or comment. Alternative (run everything on masked text) rejected: it would newly ACCEPT
`SELECT 'drop'`, breaking "everything rejected today stays rejected".

**D2. Dialect-aware lexer, fail closed.** A small hand-written scanner (no new dependency; a full parser is out of
proportion and itself a compat risk). Masked text = comments become whitespace; literal and quoted-identifier bodies are
blanked (delimiters kept). Unterminated literal/identifier/comment → reject (cannot execute).
- postgresql: `--` to EOL; nested `/* */`; `'...'` with `''`; `"..."` with `""`; `U&'`/`U&"` as plain. Token starts
  follow pgjdbc `Parser` (Parser.java:434-437, 493-494) and the server scanner: `E'` or `e'` (pg scan.l `[eE]`) opens an escape string (backslash
  escapes) ONLY when the char before the `E`/`e` is not an identifier char (`name'\'` is identifier `name` + standard literal); an `e`/`E` directly after an identifier char (`1e'..'`) is refused as unterminated: pg<15 reads an escape string, pg15+/pgjdbc do not, and every such form is a server error;
  `$tag$` opens a dollar quote ONLY when the char before the first `$` is not an identifier char (`[A-Za-z0-9_$]` or
  non-ASCII) and the tag is empty or starts with a letter/underscore (`$1` is a parameter; `x$a$` is an identifier).
- mysql: `#` and `--` followed by ASCII whitespace/control/EOF to EOL (`--x` and `--<U+2003>` are code: servers test the lead byte, so any non-ASCII char is an identifier char, never whitespace, in both dialects); `/* */` not nested; `'...'`/`"..."`
  with backslash and doubled-quote escapes; backtick identifiers with doubled backticks. Executable comments
  (OWNER RULING 2026-12-01, `reject-mysql-exec-comments`): in the mysql dialect (and for an unknown dialect) any query
  whose RAW text contains `/*!` or `/*M!` — anywhere, including inside a literal — is refused before lexing, with the
  D5 message (replaces per-reading analysis that kept finding write-throughs). postgresql: an ordinary comment.
  A `/*+ ... */` optimizer hint is an ordinary non-nested comment ending at the first `*/` (MySQL 5.7-trunk lexer
  source, MariaDB 13 probe; skeptic round 8).
  User variables: `@` not followed by `@`/quote/backtick starts ONE token of `[A-Za-z0-9_.$]`+non-ASCII, dots included
  (`@v.`), so a dot in it is never a qualifier dot (D4 (b)). Order: D1 raw regex, then the `/*!` refusal, then lexing.
- Numeric literals (both dialects): digits, optional `.` and digits, optional exponent = `e|E`, optional `+|-`,
  digits; in pg every digit run is `digit(_?digit)*` (pg 16+: `1_0.`, `1_000.` are numbers); a leading `.digits` and a trailing `digits.` belong to the number (`1.`, `.5`, `1.e3`, `1e+1`). pg: the number
  ends at the first char that cannot continue it and a letter/underscore starts a new token (pg <15 lexes `1into` as
  `1`+`into`), so `1into`, `1.5into`, `1e1into`, `1e+1into`, `1e-1into` all yield `INTO`. mysql (sql_lex.cc
  `MY_LEX_NUMBER_IDENT`, 8.0 lines 1655-1666; MariaDB probe in skeptic round 4): a digit run followed by an exponent
  (`e|E`, optional sign, a digit) is a FLOAT ending after the exponent digits, and the next char starts a new token even
  if a letter (`1e1into`, `1e+1into` → number + `INTO`); `0x<hex>`/`0b<bin>` or any other digit-leading run followed by an
  identifier char is one identifier (`1into`); a `.` ends a number (`1.5into` → `1.5`+`into`); directly after a
  qualifier `ident.`, an identifier is read with no number logic (`t2.1e1into` is a column). Unknown dialect: both.
- Every layer checks the text the driver sends, `new String(q.getBytes(UTF_8), UTF_8)`: a lone surrogate becomes `?` on the wire (a pg operator char that can open `E'`/`$tag$`); normalised, not rejected. Keyword checks compare whole word tokens of the masked stream, never a `\b` regex, with an ASCII-only case fold (Unicode folding maps U+017F to S and U+0131 to I, which the servers do not).
- Escape mode is a lexer parameter `EscapeMode(backslashInSingle, backslashInDouble, doubleQuoteIsIdentifier)`; the
  defaults are the servers' defaults (pg `standard_conforming_strings=on`; mysql backslash escapes on, no
  `ANSI_QUOTES`). See D2a for non-default modes.
- Unknown dialect → run both scanners, reject if either rejects. Call sites keep the guard-then-`validateConfigShape`
  order, so `SELECT 1` on dialect `oracle` still gets `Unsupported SQL dialect 'oracle'...` (pinned by a test).

**D2a. Server escape modes (skeptic CR4) — option (b), re-check in the session's actual mode.** A database owner can
set pg `standard_conforming_strings=off`, mysql `NO_BACKSLASH_ESCAPES` or `ANSI_QUOTES`; a single-mode lexer can then
mask code (`SELECT 'a\' INTO OUTFILE '/tmp/x' -- '` under NO_BACKSLASH_ESCAPES). Pre-connect checks (create, infer,
test, proposals) lex in the default mode. `execute` and the probe re-run the guard AFTER connecting and BEFORE
preparing the query, in the session's actual mode: pg via `BaseConnection.getStandardConformingStrings`; mysql via
Connector/J's server session (`isNoBackslashEscapesSet`, `useAnsiQuotedIdentifiers`) or, if unavailable,
`SELECT @@SESSION.sql_mode` (the full mode string is read). MariaDB `MSSQL` mode: `[...]` is a quoted identifier,
`]]` inside it a literal `]` (body blanked, unterminated rejects); the reader always uses the full sql_mode string. The reader keeps an allowlist of lexing-neutral flags; any flag outside it and the 3 modelled ones is `Unmodelled` → reject
(fail closed; enumerated in code); modelled: ANSI_QUOTES, NO_BACKSLASH_ESCAPES, MSSQL (also in the all-modes set). If the mode cannot be read, the guard runs in EVERY mode and rejects if any cleanly-lexed
mode rejects (fail closed). Chosen over always lexing every mode (newly rejects reads that only look dangerous under a mode the server is not in)
and over a residual-risk note (HEL-534 is unbuilt).

**D3. Stacked statements.** Split masked text on `;`; more than one non-blank segment → reject. Trailing `;`/blank
segments allowed. Tension T1 (old accepted `SELECT 1; SELECT 2`): resolved to reject. It is ticket-mandated, and every
multi-statement string always fails at `executeQuery` (pgjdbc PgStatement.java:268-297 "No results"/"Multiple
ResultSets", whichever order; mysql URL never sets `allowMultiQueries`) — but possibly AFTER the server already ran the
earlier statements (e.g. `UPDATE...; SELECT`), which is the guard's strongest motivation. Task 3.5 proves the pg half
on the pre-change code for `SELECT 1; SELECT 2` and `SET ...; SELECT ...`.

**D4. New statement checks (denylist, not allowlist).** On the single masked statement, after leading `(`/whitespace,
reject a leading keyword in the list below; also reject every `INTO` token in the masked statement EXCEPT one in a
position where the grammar reads an unquoted `INTO` as a column label. Enumerated from pg `gram.y` (every production
taking `ColLabel`/`attr_name`, the only places a reserved word like INTO can be a name):
- (a) after `AS`: target-list `a_expr AS ColLabel` and `xml_attribute_el: a_expr AS ColLabel` (`SELECT 1 AS into`;
  in mysql `AS into` is a syntax error, so the exemption is harmless there);
- (b) `attr_name` after a qualifier `.`, i.e. a `.` preceded by any unquoted word token (keywords included: `copy.into`,
  `name.into`, `public.into.into`) that does not directly abut a preceding number token (both dialects), a quoted
  identifier, `)` or `]` — never a numeric literal, `$n` or a string literal
  (`t.into`, `t . into`, `(r).into`, `arr[1].into`, also `arr[1]. INTO t15`, which pg reads as `arr[1].into` + alias);
  never a `.` ending a numeric literal (`1. INTO t` is SELECT INTO). mysql only has the identifier form (`t.into`);
  the `)`/`]` forms are pg-only and harmless in mysql;
- (c) `XMLELEMENT ( NAME ColLabel` and `XMLPI ( NAME ColLabel` — exempt only when the tokens before `INTO` are
  exactly `XMLELEMENT|XMLPI`, `(`, `NAME`. A bare `NAME INTO` stays rejected (`SELECT name INTO t9 FROM a` is a write).
No other `ColLabel` position exists in a SELECT (aliases after a FROM item and function named-args take `ColId` /
`type_function_name`, which exclude reserved words). `$1.into` is newly rejected, strictly-safer: pgjdbc sends no bind
for `$1`, so the server always errored on it.
Leading-position only for the list because several (COPY, MERGE, COMMENT...) are unreserved and may be unquoted
column names (T2: `SELECT copy FROM t` stays accepted); D3 guarantees a single statement, so a leading check suffices.
Allowlist rejected: a forgotten read-only form would be newly rejected, the one AC we cannot break.
Per-keyword classification of the list (only forms that were BOTH accepted by the old regex AND executable through
`executeQuery` matter for compat; Connector/J QueryInfo.java:669-726 + pgjdbc result handling):
- Writes/privilege/DDL-like, may execute today, newly rejected deliberately (not read-only): MERGE, COPY, GRANT, REVOKE,
  REASSIGN, DO (pg anonymous code block), VACUUM, CLUSTER, REINDEX, REFRESH, COMMENT, SECURITY, IMPORT, LOAD, REPLACE, RENAME,
  LOCK, UNLOCK, FLUSH, KILL, SHUTDOWN, INSTALL, UNINSTALL, CHECKPOINT, PURGE; mysql ANALYZE/OPTIMIZE/REPAIR return rows
  but write statistics/tables, so they are writes — EXCEPT MariaDB `ANALYZE [FORMAT = <w>] [(...] SELECT|WITH|VALUES`
  (a read; D1/D3/INTO still apply, so `ANALYZE SELECT 1 INTO @v` rejects). `ANALYZE [LOCAL|NO_WRITE_TO_BINLOG] TABLE`
  stays rejected. mysql `CHECK`/`CHECKSUM TABLE` stay accepted (accepted+executable before; like CALL). (**Corrected (HEL-1943): the read-only transaction does NOT stop a mysql/MariaDB procedure that does its own transaction control (COMMIT; START TRANSACTION READ WRITE; ...); mysql and unknown-dialect CALL is now refused by the guard (owner ruling 2026-12-05).**)
- Need session state a fresh per-query connection never has, so never executable alone: EXECUTE, DEALLOCATE, FETCH,
  MOVE, CLOSE, HANDLER, RELEASE.
- Produce no result set: mysql Connector/J refuses before sending; pgjdbc EXECUTES then throws "No results" (autocommit
  commits, which is why REASSIGN is in the write class; pg ABORT/END are unlisted and harmless): SET, RESET, PREPARE, BEGIN, START, COMMIT, ROLLBACK,
  SAVEPOINT, DECLARE, DISCARD, LISTEN, NOTIFY, UNLISTEN, USE, SIGNAL, RESIGNAL, pg ANALYZE.
- NOT listed — CALL (skeptic CR2): mysql CALL is MAY_PRODUCE_RESULT_SET and runs today; pg ≥11 CALL with INOUT returns
  a row. A read-only procedure is as read-only as `SELECT f()`, so CALL joins the functions-in-SELECT non-goal. **Corrected (HEL-1943): the read-only transaction does NOT stop a mysql/MariaDB procedure that does its own transaction control (COMMIT; START TRANSACTION READ WRITE; ...); mysql and unknown-dialect CALL is now refused by the guard (owner ruling 2026-12-05).**
- Deliberate known rejection via INTO: mysql `SELECT ... INTO @v` (executed before, but sets a variable and is not a
  row read), `SELECT ... INTO` (pg creates a table), `INTO OUTFILE/DUMPFILE`, `MERGE INTO` incl. pg17 MERGE in a CTE.

**D5. Curated messages, no echo.** Fixed strings only; the matched keyword is reported from the fixed list (uppercase
canonical), never user text: single statement — `Query must be a single statement: statements separated by ';' are
not permitted`; leading keyword — `Query must be read-only: <KEYWORD> statements are not permitted`; INTO —
`Query must be read-only: SELECT ... INTO and other INTO clauses are not permitted`; unterminated —
`Query could not be checked: it contains an unterminated string, quoted identifier or comment`; executable comment —
`Query contains a MySQL executable comment (/*! or /*M!), which is not permitted: remove the comment`; unmodelled session mode — `Query could not be checked: the database session uses an SQL mode the guard cannot analyse`.

**D6. Routing.** Callers use `ReadOnlySqlGuard.check(cfg.query, cfg.dialect)`; `SqlConnectorDriver.checkQuery` is
removed. `execute` re-checks before `connect` (default mode, no connection opened) and after it in session mode (D2a)
before preparing — covers preview, refresh, inferSchema, fetch, pipeline runs. JDBC escape processing rewrites the text on `prepareStatement` (pgjdbc `{oj}` loses its braces; Connector/J emits `{fn X}` as bare `X`), so after connecting `execute` and the probe also check `conn.nativeSQL(query)` (`checkSentText`); legitimate `{fn}`/`{oj}`/`{d}` stay accepted. pgjdbc also splits a prepared query at `;` with its own lexer (a dollar quote opens after a non-ASCII char, so it can split inside a `--` the server reads as a comment) and `nativeSQL` re-joins the pieces, so `SqlDriverSendCheck` refuses a query whose driver-side split has more than one statement (stacked message; a trailing `;` is dropped by pgjdbc and stays accepted). Last, every query runs in a server-enforced read-only transaction (`SqlReadOnlyTxn`: autocommit off, `setReadOnly(true)` = pgjdbc `BEGIN READ ONLY`; Connector/J only sends `set session transaction read only` when it parses the server as >= 5.6.5 and a MariaDB 10.x announces `5.5.5-10.x.y-MariaDB`, so on mysql `SqlReadOnlyTxn` issues `SET SESSION TRANSACTION READ ONLY` itself, verifies `@@SESSION.transaction_read_only` (or `tx_read_only`) is 1 and fails closed with a fixed message otherwise, rollback in `finally`; also used by the probe; an unknown dialect never connects, `validateConfigShape` runs first): a write that gets past the lexical layers fails with SQLSTATE 25006, mapped to a fixed message. ACCEPTED behaviour change: a SELECT calling a side-effecting function (`nextval`, a writing stored function) is now refused. Not stopped by it: pg `COPY ... TO file`, mysql `INTO OUTFILE` (lexer guard and least-privilege roles). Evidence: live-readonly-txn-verification.txt.

**D7. Probe.** `SqlConnectionProbe.test(query, dialect, openConnection: () => Connection)`: guard → open → session-mode
guard (D2a) → `SELECT 1`
(prepared, `setQueryTimeout(10)`, `executeQuery`, require `next()`) → close (finally). Returns `Either[String, Unit]`;
`SqlConnectorDriver.testConnection` delegates to it and keeps its existing exception mapping (egress/config refusals
verbatim, everything else `SQL connection failed`, cause logged server-side). Generic over `() => Connection` so a
future JDBC dialect connector reuses it unchanged. Not added to the `ConnectorDriver` trait (REST has no query).

## Risks / Trade-offs

- [A read-only form is newly rejected] → denylist, leading-only, and a corpus asserting old-accepts ∧ new-accepts per
  dialect (CTEs, literals with `;`/keywords, quoted identifiers, trailing `;`, comments, SHOW/EXPLAIN/VALUES/TABLE).
- [Lexer bug masks real code] → per-dialect evasion corpus; a mutation per rule must turn a named test red.
- [Side-effecting functions in SELECT, CALL] → server read-only txn (D6) refuses writes; file/remote-exec: roles. **Corrected (HEL-1943): the read-only transaction does NOT stop a mysql/MariaDB procedure that does its own transaction control (COMMIT; START TRANSACTION READ WRITE; ...); mysql and unknown-dialect CALL is now refused by the guard (owner ruling 2026-12-05).**

## Migration Plan

No migration, no API change; rollback = revert.
## Planner Notes

- Self-approved: scope restatement (ticket.md); helio-mcp description text only. T1 stacked statements rejected (ticket-mandated, always fail at executeQuery; proven on old code).
- Self-approved: T2 avoided by design (leading-only denylist; INTO exempt in exactly the enumerated ColLabel
  positions (a)-(c)) — the exemption set is grammar-derived, so no previously-accepted read-only query is rejected.
- Self-approved: CALL left accepted (keeps the compat AC; functions non-goal); D2a option (b) for escape modes. **Corrected (HEL-1943): the read-only transaction does NOT stop a mysql/MariaDB procedure that does its own transaction control (COMMIT; START TRANSACTION READ WRITE; ...); mysql and unknown-dialect CALL is now refused by the guard (owner ruling 2026-12-05).**
- OWNER-APPROVED back-compat DEVIATION (2026-12-01): mysql/unknown-dialect `/*!`/`/*M!` queries newly rejected (pg
  keeps `/*!` as a comment, per the escalation's mysql framing). State both in the PR.
