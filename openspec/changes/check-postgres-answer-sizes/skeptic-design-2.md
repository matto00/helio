## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Details are in the run's private evidence folder, `skeptic-design-2-private.md` ("the private note"), with three small local probes and their output.

### What I verified (with evidence)

- **Notices left out (D1).** Read the driver's buffered input, `hasMessagePending` and its callers: Helio never reaches a caller that would wait for a dropped message.
  A time-out or end of stream inside the repeated read reaches the driver as before. Nothing in Helio reads notices on a source connection.
- **Kept messages (D3).** The types are named, and each stated weight is above what round 1 measured for that type. A description of 1,664 columns fits well inside the limit.
- **The sum (D3).** Followed the driver from one fetch to the next and through its type lookup. See change request 1.
- **Connections kept between reads.** Read the pool, its bounds and the driver's statement cache. See change request 2.
- **D5, binary cells.** Read HEL-2279's `SqlRowReader`, `SqlSyncRead` and `SqlCursorQuery`, and ran `BindProbe` again on the lane database. With Helio's reset every cell is text in all 12
  rounds. Without it, binary numbers and dates start at round 6, and with the disable list arrays stay text with the same value. `inTextForm` and the cursor types
  (all scalars) keep working. The driver asks for binary only for a fixed list of its own types, so D2's column rule refuses nothing genuine.
- **`maxResultBuffer` left out.** Read `receiveTupleV3` and `processResults` in 42.7.15. Leaving it unset is right; a value just above the limit is not a harmless second layer. See the
  private note, "The three questions", 2.
- **D7, guard and driver.** Sound. `SqlDriverSendCheck` admits only text the driver sends as one statement, and the server itself refuses such a text if it reads two in it. A disagreement
  therefore ends in an error. Task 2.9 tests this against an independent judge. Conditions in the notes below.
- **Shared files.** The list under Risks matches HEL-2279's diff.

### Stated selection criterion

"Helio should check the sizes stated in an answer against those limits before the driver reads the data, in one place of its own." (proposal.md)

### Prior change requests

- skeptic-design-1.md #1 (a): "D3: notices. [...]" — RESOLVED (D1; task 2.4)
- skeptic-design-1.md #1 (b): "Also state the effect of the driver's own type lookup [...]" — RESOLVED (D3)
- skeptic-design-1.md #2: "**D3, "Kept messages": say which message types count, and correct the cost.** [...] Name the types, and give a cost that is at least the measured size for each (for example
  per part of a notice or error, and per column of a description)." — RESOLVED (D3 "Kept messages" names them; weights above the round 1 measurements; task 2.2)
- skeptic-design-1.md #3: "**D3: state the most one read, and one connection test, may hold in all, and compare it with what the read reserves.** [...]" — UNRESOLVED
  (change request 1)
- skeptic-design-1.md #4: "**tasks.md: add the proof for 1 to 3.** (a) Repeated reads on one pooled connection with notices at login and at the end of each transaction [...] (b) For each message type
  that counts, a measured check that the stated cost is not below what the driver holds, on 42.7.15." — RESOLVED (tasks 2.4 and 2.2)

### Criterion drift

Unchanged.

### Verdict: REFUTE

The stream, its message rules, the TLS design, D5, D6, D7 and the choice on `maxResultBuffer` are sound. What remains is the arithmetic of D3.

### Change Requests

1. **D3: correct the sum**, then make it fit.
   See the private note, item 1.
2. **D3: what a connection keeps between reads.** [...] The private note, item 2, has the measurements and a one-line way out for the descriptions.
3. **design.md, D3: shorten three passages.** The private note, item 3, names them and what may stay.
4. **tasks.md: add the proof for 1 and 2.** (a) What one read holds while the second batch arrives, and during a type lookup, is not above the stated sum. (b) Reads of many different query texts on
   one pooled connection: what it keeps stays under its stated figure. Measure on 42.7.15, with the driver's softly held strings cleared or counted on purpose (this applies to 2.2 as well).

### Non-blocking notes

- D7: state the reason it is safe (one text, one statement sent, refused by the server if it is two), and that it depends on the driver's default query mode.
- Task 2.9: the server uses one SQL state for that refusal and for any syntax error, so the spec has to tell them apart by the text. Run it with `standard_conforming_strings` on and off, and add
  HEL-2279's wrapped forms after the merge.
- Design notes, "a genuine read never has binary cells": true because of the reset between reads, which D5 says. Task 2.8 covers the case without it.

(Shortened after the review; the run's evidence keeps the full text.)
