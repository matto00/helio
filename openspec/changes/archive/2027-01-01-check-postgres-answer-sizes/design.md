## Context

`SqlConnectorDriver.connect` opens every connection to a PostgreSQL source (runs, previews, refresh, infer, the
connection test). It gives pgjdbc `PgEgressSocketFactory`, whose socket is already connected to the validated address.
`verify` sources also use `SqlTlsPgSslFactory`; `insecure` sources use pgjdbc's own `LibPQFactory` (`sslmode=prefer`).
`SqlReadCaps` holds the limits of one read. The limit of one batch is now the driver's `maxResultBuffer`.

## Goals / Non-Goals
**Goals:** check the sizes an answer states before the driver reads the data; keep rows, types and messages; keep every
TLS and egress check. **Non-goals:** MySQL, Helio's own database connection, `SqlRowReader.scala`.

## Decisions

### D1. The check is an input stream in front of the driver

`PgAnswerStream` wraps the socket's input stream. Every read goes to the wrapped stream first; the bytes it returned are
then walked by a small state machine, and only then handed to the driver. It never reads ahead. It may keep the last bytes of a read for the next one (D3); `available` counts them. It extends `InputStream`, so
`skip` goes through `read`. A socket hands out one such stream, the same on each call. After a refusal every later read
fails as well. The refusal is a plain `IOException`, which the driver answers by closing the connection: never a timeout
or TLS exception, which have a meaning of their own here.

**Notices and notifications are left out.** Helio never looks at either on a source connection. The stream drops them, of any
size and number, so the driver keeps none and no limit on them is needed. Bytes after a dropped message move forward within
the same buffer. A read that held nothing else reads again; it never returns zero bytes.

### D2. What is checked

| Part | Rule |
| --- | --- |
| Any message | the stated size covers at least itself |
| Not a row | at most 1 MiB for a read's own statement, 256 KiB everywhere else (D3); a protocol-negotiation message at most 4 KiB |
| Types the driver reads by content (row and parameter descriptions, settings, the login requests, the empty ones) | the content ends exactly where the stated size says |
| Row | the column count and the cells add up to the message; a cell is null or 0 or more bytes |
| Column description | a binary column only for the driver's built-in types that are not arrays (D5) |
| Order | from login on, with no request open, only settings, notices, notifications and errors may come; COPY replies are refused |
| Unknown type | size rule only, then passed on: the driver refuses it as it does now |

The first byte on a plain connection is handed over alone. It can be the one-byte reply to the TLS request, and the
driver judges that reply exactly as now.

### D3. Totals

Kept in `PgAnswerLimits`, made from the connection's `SqlReadCaps`; the constants are there too. A read's kept total restarts with each statement.

| Total | Counts | Limit for a read's own statement | Everywhere else | Starts again |
| --- | --- | --- | --- | --- |
| Batch | cell bytes, exactly as the driver counted them | 32 MiB (`fetchBufferBytes`) | 1 MiB | each ready-for-query |
| Row cost | 64 per row + 28 per column | `fetchRows` x (64 + 28 x 1,664) | the same for 16 rows | each ready-for-query |
| Kept messages | see below | 4 MiB | 1 MiB | the limit: ready-for-query, unless the rows were only paused; the charge: end of the read |
| Settings | 512 + 4 x size, for each new or longer setting | 1 MiB | 1 MiB | never |

"Everywhere else" is login, the resets of a pooled connection, the driver's own type lookups, and the connection test.

**Kept messages.** A command result and a column description cost 4,096 + 4 x size, an error 4,096 + 10 x size, plus 224 for each part of an error and 112 for each column of a description. Any other message costs 64. The weights must be at
least what the driver is measured to hold, per type, on 42.7.15 (task 2.2); they go up if it holds more.

**Number columns.** A cell of the read's built-in whole number, boolean and bit columns has at most 20 bytes, of its floating-point, money,
date and time columns 64, of its `numeric` columns 147,457. PostgreSQL writes none longer that Helio can read.

**No row today's limits accept is refused** by these. The batch total is today's. Helio asks for 500 rows at a time, PostgreSQL has at
most 1,664 columns in a result, and the row cost allows exactly 500 such rows.

**What a read really holds is counted in the rows pool.** A read reserves 32 MiB for the driver. The stream adds up what the driver
holds: the batch the reader works on, the one that arrives, the text of the row being built, kept messages, settings and the read buffer.
What is above the reserve is charged to the read's `RowsAccount` at its real size, without waiting, before the bytes reach the
driver, and given back when the driver drops it. No room gives the existing "Server busy" answer. Most ordinary batches stay
under the reserve and charge nothing.

- One helper attaches the account to the connection's stream for one statement and detaches it in a `finally`, after the result is
  closed and before the connection is reset. It also turns a refusal for room into the busy refusal. `SqlClaimedRead` and `SqlSyncRead` use it. On MySQL, and on a
  connection without a checked socket, it does nothing.
- The stream also sees what the driver sends. A request that only asks for more rows replaces the batch before it; any other request
  replaces nothing. An answer nobody asked for is refused. The batch is given back once the driver has taken the new one: the stream
  keeps the answer's last message back until the driver asks for it, and gives the batch back when that message has passed.
- The text of the row being built is charged in that same step, since no row is built from a batch that is still arriving. It is charged only
  as far as one read alone always fits in the pool. A type lookup comes in the middle of a row and leaves this charge as it is.
  A cell's text counts 5 x its bytes; 1 x if over 1 MiB and every byte, seen as it passes, is ASCII (added after review by the batch driver).
- The charge uses the account's own unused share first, then the unit's, then the pool, and returns it the same way. The reserve itself is
  held from before the connection opens.

The full table of what is held, by whom it is counted and when it goes, is in the run's evidence.
**What a connection keeps between reads.** The read buffer, the settings, 72 for each column of a type the driver does not know itself,
and the rows and column descriptions of its last type lookups. Above 640 KiB, `SqlPooledAccess.giveBack` closes the connection instead of keeping it. Nothing is
refused: the next read opens a new one. `preparedStatementCacheQueries=0` is set, so the driver keeps no column descriptions of earlier
query texts; Helio's reset after each pooled read already made that cache useless.

**The check owns the batch limit.** `maxResultBuffer` is no longer set, so that the limit has one owner and nothing of a refused
batch reaches the driver. The refusal carries the SQL state and the words `SqlRowReader` already maps to the curated message. A batch or
row cost over its total gives that message; no room gives the busy message; everything else gives "SQL execution failed". Before login,
and in a connection test, the messages are those such cases have now.

### D4. TLS

pgjdbc hands the connected socket to the `sslfactory` class and reads from the `SSLSocket` it returns. So:

- `PgCheckedSocket` (an `EgressValidatingSocket`) gives checked input until `handToTls()`, then the raw stream.
- `SqlTlsPgSslFactory` (`verify`) and a new `SqlTlsPgPreferFactory extends LibPQFactory` (`insecure`) call it, let their
  parent make the `SSLSocket`, and return `PgCheckedSslSocket`: a delegate whose input is the same check over the decrypted
  bytes. A socket of another class is refused, so no path goes on unchecked.
- The trust manager, `sslmode`, host name verifier and pinned address are not touched: the factories only wrap. `LibPQFactory`
  stays the parent, so pgjdbc's `instanceof` step still runs. `getSession` returns the delegate's session, which
  the host name check and SCRAM channel binding read.
- `PgCheckedSslSocket` overrides every public method of `SSLSocket` and `Socket`; a test walks them by reflection.
- `gssEncMode=disable` is set. Helio never asked for that transport (the default only allows it), so nothing changes.

`MysqlEgressSocketFactory` keeps the plain `EgressValidatingSocket`.

### D5. Array columns stay text

The driver asks for binary cells once a statement has run five times on one session. Helio resets the session after every
pooled read, so its reads get text throughout (shown on a real server, with and without a bound parameter). `binaryTransferDisable`
names the driver's array types, so arrays stay text in every case, and D2's rule on binary columns can be strict for them.
Binary numbers, dates, times, `uuid` and `bytea` pass as now.

### D6. The connection test

A connection test never attaches a read, so the small limits of D3 apply to all of it. MySQL's test is unchanged.

### D7. Driver 42.7.15

What reaches Helio, from the release notes and the source:

- The statement splitter reads non-ASCII names, `$` quotes and `E''` strings as the server does. Some queries Helio refused as "more
  than one statement", which the server reads as one SELECT, now run as that SELECT. `SqlDriverSendCheck` stays as the authority: it
  admits only a text the driver sends as one statement, and in the driver's default query mode the server itself refuses such a text if
  it reads two in it. A spec judges every existing guard query and the newly accepted ones against a real server.
- Text in JDBC escapes (`{fn ...}`) is scanned more strictly; `right` and `timestampdiff` keep their argument in parentheses.
- An unexpected error inside a request closes the connection. A repeated login request and a NUL in the user name are refused.
- Type lookups by name or id use qualified catalog operators. The type a column reports is unchanged.
- Helio's own database: an `ssl` URL value other than `true` or `false` is now refused (the deployment uses `sslmode`); a decimal
  outside the binary format is sent as text. Flyway uses the same driver and no changed feature.

### D8. Servers that are not PostgreSQL itself

Poolers, Redshift and CockroachDB speak the same messages. Settings and unknown types within the limits pass. A server whose
stated sizes do not match its content is refused, as the standard client library does. A server that ignores the batch size Helio asks
for is read while its answer fits the totals. Not tested here: none is installed.

## Risks / Trade-offs

- An error text over about 400 KB is not read; the user sees the same message as now.
- A read with batches over about 16 MiB, some 900 columns or cells of 5 MiB can get the busy answer when the server is nearly full.
  In a run over several SQL sources the rows of the first ones count too, so a later large read can meet a full pool by itself.
- A few ns per cell: measured before and after, plain and TLS, on a real server.
- Shared with HEL-2279: `SqlConnectorDriver.scala`, `README.md`, `SqlRowReaderSpec.scala` (one assertion),
  `EmptyClusterList.scala`. Edits stay small; main is merged after it, `SqlSyncRead` attaches its account too, and its specs run on the new driver.

## Planner Notes

No migration; rollback is a revert. Owner: what a read holds above its reserve is counted at its real size. Self-approved: the limits in D3; leaving out notices; `gssEncMode=disable`; array columns as text; `ticket.md` is shortened from the tracker's text.
