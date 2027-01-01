## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Scope: the four change requests of round 3. Details are in the run's private evidence folder, `skeptic-design-4-private.md` ("the private note"). Everything here is from the source and arithmetic; nothing was run.

### What I verified (with evidence)

- **Correction 1, the moment of the charge.** Read `PgResultSet.next` and `CursorResultHandler` (42.7.13), `fetch` and `processResults` (42.7.15). More rows are asked for only after the last row of a batch was converted, and the new
  rows are in place before the answer's last message is read. Charging the text of the row being built at that message is right, and so is leaving it alone for a type lookup, which comes in the middle of a row.
- **Correction 1, the cap.** Read `SqlRowReader` here and in HEL-2279 (6a0b0abdf), `RowsAccount`, `RowsHold` and `SqlClaimedRead`. The reader refuses a row over the read's budget before it charges it, so the kept rows have a fixed
  top, and with the cap one read alone always fits the pool. A sync's extra charge for its write comes after the read. The cap never reaches anything but the row's text. Private note, item 2.
- **Correction 2.** Tasks 2.2, 2.5c and 2.5d name every figure that was missing, on 42.7.15, and compare what is measured with what the account says.
- **Correction 3.** Task 1.1 is as asked.
- **Correction 4.** The two reports are shortened as asked; no request or verdict changed.
- **The notes of round 3.** D1 (kept bytes, `available`), D2 (wording), D3 (MySQL), task 1.14 and the file list of proposal.md are corrected.
- **Public text.** Read all files of the change folder that git would commit. `workflow-state.md` is excluded from git.

### Stated selection criterion

"For a PostgreSQL source, Helio should check the sizes stated in an answer against those limits before the driver reads the data, in one place of its own." (proposal.md)

### Prior change requests

Long quotes are shortened with [...].

- skeptic-design-1.md #1 (a): "D3: notices. [...]" — RESOLVED (D1 drops them; task 2.4)
- skeptic-design-1.md #1 (b): "Also state the effect of the driver's own type lookup." — RESOLVED (D3: lookups have the small limits; the charge lasts to the end of the read)
- skeptic-design-1.md #2: "say which message types count, and correct the cost. [...]" — RESOLVED (D3 "Kept messages"; task 2.2)
- skeptic-design-1.md #3: "state the most one read, and one connection test, may hold in all, and compare it with what the read reserves. [...]" — RESOLVED (what is above the reserve is charged to the rows pool; sums in the run's evidence)
- skeptic-design-1.md #4: "add the proof for 1 to 3. [...]" — RESOLVED (tasks 2.2 and 2.4)
- skeptic-design-2.md #1: "D3: correct the sum, then make it fit. [...]" — RESOLVED (D3 counts the batch in use and the arriving one). This rests on the design: the event log holds the
  raised escalation and no answer to it.
- skeptic-design-2.md #2: "D3: what a connection keeps between reads. [...]" —
  RESOLVED (D3 "What a connection keeps between reads"; tasks 1.10 and 2.6)
- skeptic-design-2.md #3: "design.md, D3: shorten three passages" — RESOLVED (done)
- skeptic-design-2.md #4 (a): "What one read holds while the second batch arrives, and during a type lookup, is not above the stated sum." — RESOLVED (task 2.5c, measured on 42.7.15 against the account)
- skeptic-design-2.md #4 (b): "Reads of many different query texts on one pooled connection: what it keeps stays under its stated figure." — RESOLVED (task 2.6)
- skeptic-design-3.md #1 (a): "Charge that part of a statement's own answer in the same step that gives the earlier batch back, and keep the rule for type lookups as it is." — RESOLVED (D3, second and third point under "What a read really
  holds"; the run's table, item 8)
- skeptic-design-3.md #1 (b): "Add to task 2.5: with small limits and nothing else running, a result over the read's budget still gives the budget message, and one just within it is read." — RESOLVED (task 2.5d)
- skeptic-design-3.md #1 (c): "State the small corner that stays, or remove it." — RESOLVED (the cap removes it: one read alone always fits; the table states what the cap leaves out)
- skeptic-design-3.md #2: "tasks.md 2.2: measure the other figures too, on 42.7.15. [...]" — RESOLVED (tasks 2.2 and 2.5c)
- skeptic-design-3.md #3: "tasks.md 1.1: limit what the committed red output may say. [...]" — RESOLVED (task 1.1)
- skeptic-design-3.md #4: "The two earlier reports, before the first commit: shorten the passages [...]" — RESOLVED (compared with the persisted copies)

### Criterion drift

Unchanged.

### Verdict: CONFIRM

All four corrections are in and sound. I found nothing that makes the plan wrong. The notes below are one-line clarifications; the first two are best written down before the code.

### Non-blocking notes

1. **The run's table, item 8, "Released".** The rule keeps the earlier batch's text charge until the new answer's last message; the examples below it have that charge gone when more rows are asked for. Both are safe, and one read alone fits
   either way. The examples are the intended reading and the real size. Say so in the table and in D3, so that task 2.5 can assert one number. Private note, item 1.
2. **Small limits in specs.** Two figures of the table are fixed. Make them part of `PgAnswerLimits`, so that a spec can shrink them; otherwise "ordinary reads charge nothing" (task 2.5) cannot be shown with small limits, and
   `SourceRowsSqlSpec`'s case on growth past the claim would stay green for another reason. The cap must not go below zero in a small test pool. Private note, item 4.
3. **Task 2.5c: a third moment.** Also measure while the largest row of the second batch is converted, since correction 1 moved exactly that step. Private note, item 5.
4. **Risks.** In a run with several SQL sources, the rows already kept by the first ones count as well, so the run itself can be what fills the pool. One sentence. Private note, item 3.
