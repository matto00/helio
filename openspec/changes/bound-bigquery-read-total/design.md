## Context

`BigQueryReader.results` and `tableRows` append raw rows to `held` across pages. `BigQueryConnectorDriver.fetchInUnit`
charges `RestRowEstimate.bytes(kept)` once, after `read` returns; `inferSchemaWithKey` charges nothing. Requests go out
through `RestRequestIssuer.issueAndParse` with `ReadReservations.Off`, so a page (8 MiB limit) is parsed with no density
check and no reservation: up to about 360 MB of heap for the densest 8 MiB body, times the reads in flight.

What exists and is reused:

- SQL (`SqlRowReader.loop`): a running estimate per row, checked against a 192 MB per-read budget and then charged to
  `RowsAccount`, both before the row is kept. Budget refusal wins over busy.
- REST paging (`RestPagedFetch`): each page's kept rows are charged to `RowsAccount` before the page's parse reservation
  is released at the next `ReadReservations.begin`. It has no per-read total: over the pool it is refused as busy.
- `ReadReservations` / `DefaultReadPools` (HEL-1961): slot, body reservation, density scan, parse reservation.

## Goals / Non-Goals

**Goals:** a total limit per read; the shared pool charged per row as pages arrive; every reply bounded before parsing;
full release on every ending. **Non-Goals:** see the proposal.

## Decisions

**D1. Convert each page as it arrives and hold only the converted rows.** Today raw rows of all pages and the converted
rows are live together at the end. A new `BigQueryHeldRows(account, budgetBytes, want)` owns the read's rows:

- `useSchema(fields)`: once, for the first non-empty schema. Counts the schema's own estimate, then runs
  `BigQueryTypes.sameHashRefusal` (whose sets are the larger allocation; it must stay before any row is built).
- `add(rawRows)`: for each row up to `want`: estimate, budget check, charge, build with `BigQueryTypes.row`, append.
- `close()`: drops the rows and refuses any later `add`. Thread-safe, locked per row, so `close` never waits for a page.

Later pages of a query repeat the schema; it is parsed once. Today raw rows are decoded at the end with a schema from ANY
page; decoding per page needs it first. In query mode, rows that arrive before any non-empty schema fail the read with a
fixed message ("BigQuery returned rows without a schema"), never a silent `{}`. BigQuery documents the schema on every
complete answer, so this is a malformed reply. In table mode a `tables.get` with no schema keeps today's behaviour.

**D2. The estimate is computed from the RAW row, before it is built.** `BigQueryRowEstimate` (pure, own file):

- Row: 256 B (`SqlRowOverheadBytes`, covers the row object and the map's fixed part) plus, per SCHEMA field (a missing
  cell still becomes a null entry), 152 B + 36 B (the `restRowBytes` value and key prices) plus the cell's content.
- Scalar content: 2 B per raw character. This also covers a long number, which `RestRowEstimate` prices as a bare value.
  A timestamp uses at least 32 characters, because a short epoch becomes a 20-27 character ISO text. A cell that is
  neither a string, null, record nor array is passed through as it is, so it is priced by the `RestRowEstimate` walk.
- Record or repeated column (kept as JSON text): 2 B per character of an UPPER BOUND of that text, computed by walking
  the cell with its field: every sub-field name at each occurrence, escapes at their longest (6 for a control
  character), punctuation, and 32 characters on top of each scalar's own (a number can print a few characters longer
  than its raw text). Names repeat per element, so the text can be more than ten times its wire size; estimating first
  means it is refused before it is built. The short-lived tree of the one cell being rendered is not in the estimate;
  its peak is measured (task 3.2).
- Schema: 200 B per field at any depth plus 2 B per character of its name, type and mode.

A property test asserts `estimate(raw row) >= RestRowEstimate.bytes(built row)` over generated shapes, and a measured
table (retained heap per shape against the estimate, ratio at least 1.0) goes in `measurements.md`. If a ratio is under
1.0 the price goes up; the shapes do not change.

**D3. The limit is the SQL read's 192 MB.** `BigQueryReadBudgetBytes = SqlReadBudgetBytes`: the same kind of source, the
same row-cap ceiling, below the 352 MB pool, so one read is refused by its own limit before it is told "busy". Order per
row: budget first, then `account.charge` (non-waiting), as in SQL. The opening claim is
`min(budget, restClaimBytes(rows))` through one helper used by `fetchInUnit`, inference and `EnginePreReadOps.rootClaim`,
which must stay equal.

**D4. Messages, all through `isLimitError`.** New prefix `The BigQuery result is larger than the `; text: "... 192 MB one
BigQuery read may hold; read fewer rows (a lower row cap), or use a query that selects fewer or narrower columns". It
advises both because preview and inference ignore the row cap and table mode cannot pick columns. `BigQueryReader.send`
passes a limit error through without its "BigQuery request failed: " prefix (which today turns a page-limit refusal into
a 502), and rewrites the page-limit refusal to a text that starts with the existing `BodyTooLargePrefix` and gives the
same advice instead of `maxResponseBytes`. An upstream error text starts with `HTTP <code>:`, so it cannot imitate one.
`PerPrincipalBusyMessage` now says REST or BigQuery source reads, and `LargeReadGate.BusyMessage` "other large source
reads" instead of "REST reads", because BigQuery shares both; the four specs that repeat the old text change with it.

**D5. Every BigQuery request uses `ReadReservations(defaultReadPools)`.** `withReader` creates one per read and calls
`finish()` at its end; the reader issues with `issuePage(request, bodyTimeout = time left on the deadline, reads = ...)`.
The principal is the source owner, or the caller for `/infer` and `/test` with a key in the request (the route's `user` is
passed down; never `Anonymous`). A page's rows are added inside `reads.extracting`, so its parse reservation is held
until they are charged. This covers the moment a page and its predecessors are both live: predecessors are in the rows
account, the raw page is in the parse pool, and the page's own rows are charged one by one before they are built. A
reservation wait is bounded at 10 s (`SourceRowsRequestWaitSeconds`, the same as the rows claim), and one that ends because
the slot or pool stayed full gives the existing busy refusal (`503`), so a query that was never sent is not reported as
slow. The bound is a view of the shared pools: a `DefaultReadPools` holding the SAME body, parse and slots objects with a
10 s `acquireTimeout`; REST keeps its own.
The inner timers run on the time left, so they race `withReader`'s expiry. The rule is `RestPagedFetch`'s: after any
issue result, or when `extracting` answers `None`, an overdue deadline or a closed `reads` gives `timeoutMessage` and no
inner text ("Pagination total time budget exceeded", "Request failed", `ClosedMessage`) is shown.
`jobs.query` and `getQueryResults` hold a slot and a body reservation while BigQuery works, so the server-side wait sent
as `timeoutMs` drops from the whole remaining time to at most 2 s; a slow query then yields its slot between polls, and the
owner's other reads take turns well inside the 10 s wait. An incomplete answer is already polled again.

**D6. Release.** `RowsUnit.run` already settles and closes on every completion, including a failed future. At the
deadline `withReader`'s race answers first; `held.close()` and `reads.finish()` run in the same `transform`, so the rows
are dropped when the account releases them, not when the abandoned request ends. An in-flight body or parse keeps its
own reservation until it ends (HEL-1961's rule). There is no other cancellation path in this driver. Inside a run's
group, kept rows stay charged until the run's unit closes, as for the other kinds.

**D7. Empty pages with a token.** They hold nothing, cost one sequential request each and stop at the deadline. BigQuery
may send a short page legitimately, so they are not refused. A test pins flat memory and the timeout message.

**D8. Seams.** Driver constructor gains defaulted `defaultReadPools`, `rowsPool` and `readBudgetBytes`. `fetchInUnit`
passes `rowsPool` for a standalone read; a run passes its own hold.

## Risks / Trade-offs

- A wide full-cap read (25,000 rows x 50 short columns, about 240 MB estimated) is now refused; the same SQL read is
  refused today. The default cap is 1,000 rows.
- BigQuery and REST reads of one owner now share four request slots. Accepted: the alternative is an uncounted 8 MiB body
  and parse per read. The 2 s poll limits how long a slow query holds one.
- A page over 8 MiB is still refused rather than asked for again in smaller pages (non-goal).

## Planner Notes

- Self-approved: the 192 MB limit (reuses an existing ruled value), sharing the REST slots, the 2 s poll, the 10 s wait.
- `SourceReadLimits.scala` is also edited by HEL-2205: keep the block compact, away from its lines, and expect a merge.
- Red tests must compile on today's code, so they use the real 192 MB limit and an injected `RowsHold`; the smaller
  injected-limit tests come with the implementation.
- No migration. No real BigQuery project: `BigQueryStub` only.
