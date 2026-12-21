## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at b0e998b594f6868d9edc98e5ec956bab6333ff71 (planning artifacts uncommitted). By reading the code only; nothing was run except
`openspec validate bound-bigquery-read-total --strict` ("is valid").

### What I verified (with evidence)
- The ticket is right: `BigQueryReader.results`/`tableRows` append raw rows with no count; `fetchInUnit` charges once after `read`;
  `inferSchemaWithKey` charges nothing; `issuer.issueAndParse(_)` runs with `ReadReservations.Off`, so no scan and no parse reservation.
- Charging in time: the per-row charge inside `reads.extracting` comes before the next `begin`, which is what releases the page's parse
  reservation (`ReadReservations.begin` -> `releaseHeldParse`). Predecessors sit in the rows account and the live page in the parse pool. Sound,
  same rule as `RestPagedFetch`. It covers run, sample, preview, refresh, create and `/infer`, since all go through `read`.
- One page's parse is bounded: 82 B x values + 82 B x keys + 4.25 B x bytes is at most about 380 MB for the densest 8 MiB body, under the
  384 MB budget. The schema and dry-run replies go through the same path.
- Release: `RowsUnit.run` settles and closes on every outcome; `RowsHold.grow` refuses after close; `finish()` leaves in-flight work its
  own reservation. A `transform` on the race result runs before the settle. Sound.
- `sqlClaimBytes`-style cap: `min(192 MB, restClaimBytes)` matters only at the 25,000-row ceiling (195 MiB today). One helper is right.
- Messages: the new prefix does not collide; upstream errors start with `HTTP <code>:`; all callers (`SourceReadRefusal`,
  `EngineSourceLoadOps`:142) classify with `isLimitError` on the raw text, so the unprefixed pass-through is needed and enough.
- `SourcePreviewRoutes` holds `user`, so passing it to `/infer` and `/test` is available. REST slots are keyed by the owner id value too.
- Empty pages with a token (D7): one sequential request each, nothing held, ends at the deadline. Accepted.
- Scope and ACs: every AC has a task; no drift into HEL-2203, HEL-2212 or HEL-2209.

### Verdict: REFUTE

The approach is right. Three statements in the artifacts are false or contradict each other, and each decides behaviour a user sees.

### Change Requests
1. **D5: "ends in the timeout message" is not what the described wiring does.** With `bodyTimeout = time left`, inner timers fire at the
   deadline and race the outer expiry timer in `withReader`, which is armed AFTER `deadline` is computed.
   - Reservation wait: `waitBound` ends at time left + 5 ms on a JDK timer, then `RestRequestIssuer.reserved` (and `decode`) returns
     `BudgetPassed`. The user sees "BigQuery request failed: Pagination total time budget exceeded".
   - Stalled body: `toStrict(timeLeft)` fails and `send`'s `recover` returns "Request failed". Today its 30 s body timeout starts later than
     the read's deadline, so the expiry always wins; this would be a regression.
   - Closed holder: `ClosedMessage`, and `extracting` returning `None`, also need an answer.
   `RestPagedFetch` solves this with `case Left(_) if overdue => budgetError`. State the same rule in D5 and task 2.4 (after any issue result,
   `deadline.isOverdue()` or a closed `reads` gives `timeoutMessage`), and add a test for a stalled body and for a slot wait at the deadline.
2. **Design D5 and the spec disagree on a busy reservation.** The spec says a refusal by the slot/body/parse limits SHALL be a read-limit
   error. D5 makes it the timeout message, and as designed the busy texts can never be shown for BigQuery: the wait is
   `min(time left + 5 ms, 30 s)` and the whole read has 30 s. So a read whose query was never sent, because the owner's four slots were
   taken, answers `502` "BigQuery query did not finish within 30 s", which tells the user to fix a query that is not the problem. Choose one
   and make D5, the spec requirement and task 3.4 agree:
   (a) report busy: a wait that ends because the slot or pool stayed full gives the busy text (`503`), for example by bounding the
   wait below the deadline; `LargeReadGate.BusyMessage` ("other large REST reads") then needs wording that fits BigQuery too; or
   (b) keep the timeout: the spec says so with a scenario, and the text does not blame only the query.
3. **D1: "Rows with no schema yet become empty objects, as today" is false.** Today raw rows are held and converted at the END with the
   schema found on any page, so page-one rows with a schema on page two are decoded correctly. Under D1 they would silently become `{}`.
   BigQuery should not send this, but silent data loss must not be the fallback. Specify it: in query mode, rows that arrive
   before any non-empty schema fail the read with a curated message. A table whose `tables.get` has no schema may stay as today. Add a test.

### Non-blocking notes
- D1 order: count the schema estimate BEFORE `sameHashRefusal`. That check builds a `TreeSet` per distinct hash code, so on a very large schema
  it is the bigger allocation, and it would run uncharged. It still runs before any row is built.
- Spec scenario "The pool sees page one": say from which baseline. Against the pool's use before the read it grows by page plus schema
  estimate; against the opening claim it grows by estimate minus claim. Task 1.2 will be written from this sentence.
- D2 text bound: `max(32, raw length)` is not a strict upper bound for long numbers. 33 digits with `E-38` print as `0.00000...`, a few characters
  longer than the raw text. Add a small constant per scalar, and put this shape in the 3.1 generator.
- D2 does not price a non-string cell, which `scalar`/`natural` passes through as it is (`case other => other`). Price it with the
  `RestRowEstimate` walk so that a malformed reply is not free.
- Decoding a record cell builds a `JsObject`/`JsNumber` tree before its text. That tree is not in the estimate (one cell at a time). Have
  task 3.2 measure the peak of one large nested cell as well as the retained heap.
- Pricing here is 188 B per cell where SQL uses 200 B for a number with a 1.10 margin. If 3.2 gives a ratio under 1.0, raise the price; do not
  change the measured shapes.
