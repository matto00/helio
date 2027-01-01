## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Details are in the run's private evidence folder, `skeptic-design-3-private.md` ("the private note").

### What I verified (with evidence)

- **D3, requests seen from the output side.** Read `execute`, `sendQueryPreamble`, `sendSimpleQuery`, `sendOneQuery`, `fetch` and `processResults` (42.7.15). Each simple query and each sync gives one
  ready-for-query, so the tracking is right, the transaction start included. A request that only asks for more rows is an Execute without a Bind, and only `fetch` sends it.
- **D3, when a batch is given back.** `PgResultSet.next` and `CursorResultHandler` (42.7.13) replace the rows before the ready-for-query is read. The release point is right.
- **D3, the account.** Read `RowsHold`, `RowsAccount`, `SqlClaimedRead`, `SqlRowReader` and `SqlPooledAccess`. The order detach, settle, close works; a busy refusal already makes the pool close the connection.
  Adding up the totals of one read against the pool gives change request 1.
- **Kept between reads.** Rows and column descriptions of type lookups, settings, type ids and the buffer are in one figure, checked in `giveBack`. Nothing is refused by it.
- **HEL-2279.** Read `SqlSyncRead` and the diff of `SqlRowReader` in its worktree. One attach per statement fits it; task 1.14 waits for its merge, which also settles who owns the check on whole numbers.
- **D1, D2, D4 to D8.** Unchanged in substance since round 2; the added order rule and the refusal of COPY replies touch nothing Helio uses.
- **Independent check of the sums.** Its findings C1 to C10 and R1 to R6 are in the table, and D3 says the same as the table.

### Stated selection criterion

"For a PostgreSQL source, Helio should check the sizes stated in an answer against those limits before the driver reads the data, in one place of its own." (proposal.md)

### Prior change requests

Long quotes are shortened with [...].

- skeptic-design-1.md #1 (a): "D3: notices. [...]" — RESOLVED (D1 drops them; task 2.4)
- skeptic-design-1.md #1 (b): "Also state the effect of the driver's own type lookup." — RESOLVED (D3: the charge lasts to the end of the read; lookups have the small limits)
- skeptic-design-1.md #2: "say which message types count, and correct the cost. [...]" — RESOLVED (D3 "Kept messages"; task 2.2)
- skeptic-design-1.md #3: "state the most one read, and one connection test, may hold in all, and compare it with what the read reserves. [...]" — RESOLVED (what is above the reserve is charged to the rows pool; the table
  in the run's evidence has the sum and the connection test)
- skeptic-design-1.md #4: "add the proof for 1 to 3. [...]" — RESOLVED (tasks 2.4 and 2.2)
- skeptic-design-2.md #1: "D3: correct the sum, then make it fit. [...]" — RESOLVED (D3 counts the batch in use and the arriving one, and gives lookups a small
  limit). This rests on the design, not on the recorded ruling: the event log holds the raised escalation and no answer to it.
- skeptic-design-2.md #2: "D3: what a connection keeps between reads. [...]" — RESOLVED (D3 "What a
  connection keeps between reads"; tasks 1.10, 2.6)
- skeptic-design-2.md #3: "design.md, D3: shorten three passages" — RESOLVED (done)
- skeptic-design-2.md #4 (a): "What one read holds while the second batch arrives, and during a type lookup, is not above the stated sum. [...] Measure on 42.7.15, with the driver's softly held strings cleared or counted
  on purpose" — UNRESOLVED (change request 2)
- skeptic-design-2.md #4 (b): "Reads of many different query texts on one pooled connection: what it keeps stays under its stated figure." — RESOLVED (task 2.6)

### Criterion drift

Unchanged.

### Verdict: REFUTE

The approach is sound, the large objections of both rounds are answered, and I found nothing that needs another design. Four narrow corrections remain: one rule in D3, two lines in tasks.md and the wording of two
earlier reports. None needs a decision by the owner.

### Change Requests

1. **D3, when the text of the row being built is charged.** Charge that part of a statement's own answer in the same step that gives the
   earlier batch back, and keep the rule for type lookups as it is. Add to task 2.5: with small limits and nothing else running, a result over the read's budget still gives the budget message, and one just within it
   is read. State the small corner that stays, or remove it. Arithmetic and examples: private note, item 1.
2. **tasks.md 2.2: measure the other figures too, on 42.7.15.** It covers messages and rows only. Add: the row being converted, the conversion of numbers, the read buffer, and what type lookups leave with the connection, each
   shown not to be above its constant; and one read held at the arrival of its second batch and during a lookup, compared with what the account says at that moment. The probes exist already. Private note, item 2.
3. **tasks.md 1.1: limit what the committed red output may say.** Commit it only where test names and failure texts are neutral.
   Private note, item 4.
4. **The two earlier reports, before the first commit: shorten the passages that repeat measurements.** The persisted copies keep the full text. The private note, item 3, lists them.

### Non-blocking notes

- D1 and D3: giving a batch back "once the driver has taken the new one" needs the stream to keep the last bytes of a read until the next call. D1 says it works in the caller's buffer only. Say so, let `available` count those
  bytes, and add the case to task 2.1.
- D2 says 256 KiB "where no read runs"; D3's "everywhere else" also has type lookups, which do run inside a read. Use D3's wording.
- D3: say that on MySQL, and on a connection with no checked socket, the helper does nothing, and that raising the account to the reserve before connecting is for PostgreSQL only.
- Task 1.14: let one sync with a bound value read a batch larger than the small limit, so that its statement is known to run under the read's own limits.
- proposal.md, Impact: `SqlOpenConnection.scala` (task 1.10) is missing from the list.
- The public planning files otherwise keep to the rule (C1).

(Shortened after the review; the run's evidence keeps the full text.)
