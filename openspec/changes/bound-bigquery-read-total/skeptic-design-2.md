## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at b0e998b594f6868d9edc98e5ec956bab6333ff71 (planning artifacts uncommitted). By reading the artifacts and code only. The one check run was
`openspec validate bound-bigquery-read-total --strict`, which answered "is valid". No test, server or heap measurement was run.

### What I verified (with evidence)

Round 1 change requests:
- **CR1 (timeout text): settled.** D5 and task 2.4 state the `RestPagedFetch` rule: after any issue result, or `extracting` = `None`, an overdue deadline or a
  closed `reads` gives `timeoutMessage`. It covers each inner text I could find: `BudgetPassed` and "Request failed" (`RestRequestIssuer`
  `reserved`, `send`, `decode`), and `ClosedMessage` (`ReadReservations.step`). `waitBound` adds 5 ms, so a wait cut by the deadline is
  already overdue when it answers. Tests: 3.8 (stalled body, wait crossing the deadline) and a spec scenario.
- **CR2 (busy or timeout): settled as busy.** D5, the spec requirement with its "slots stay taken" scenario, and task 3.8 agree: 10 s wait, then the
  existing busy text (`503`). It is buildable: `DefaultReadPools` takes its `body`, `parse` and `slots` objects and `acquireTimeout` as constructor
  arguments. Both busy texts are reworded, and "four specs repeat the old text" is right (LargeReadGateSpec, RowCapRunSpec,
  RowCapCreateAndSampleSpec, RowCapReadPathsSpec).
- **CR3 (rows before a schema): settled.** Fixed error in query mode, with a requirement, a scenario and task 3.8. Existing stub scripts send
  the schema with the first rows, so no existing fixture has to change for it.

Driver points, re-derived from the code:
- **Charging before the next page:** rows are charged inside `reads.extracting`; the page's parse reservation is released only by the next `begin` (or
  `finish`). Predecessors are in the rows account while the live page is in the parse pool. Run, sample, preview, refresh, create and `/infer`
  all go through `BigQueryConnectorDriver.read`, in both modes.
- **Spec scenario arithmetic:** for a standalone unit, `held` = claim + growth = charged once charged > claim (`RowsAccount.charge`, `RowsHold.grow`). The
  "above what it was before the read by the estimate" wording is now correct.
- **Release:** `RowsUnit.run` settles and closes in a `transform` for success, error and failed future. `held.close()` and `reads.finish()` run inside that, on the race
  result, so a deadline drops the rows. A late `add` is refused by `close`, and a late charge by the settled account.
- **One page bounded before parsing:** the density scan and the parse reservation run before `parseJson` once `reads` is enabled. The schema and dry-run
  replies take the same path.
- **2 s poll:** an incomplete answer already goes back through `next`, so capping `timeoutMs` needs no new state. The slot is released per request and
  `PrincipalSlots` is FIFO, so slow queries take turns.
- **Messages:** a limit error must reach `isLimitError` unprefixed (`SourceReadRefusal` classifies the raw text), and D4 does that. The new prefix does not collide.
- **Claim equality:** `EnginePreReadOps.rootClaim` and `fetchInUnit` both use `restClaimBytes(cap + 1)` today; one helper keeps them equal.
- **Empty pages:** they hold nothing, run in sequence and stop at the deadline.
- **Scope:** every AC has a task, and nothing drifts into HEL-2203, HEL-2212 or HEL-2209. The existing bigquery-connector requirements stay true.

### Verdict: CONFIRM

### Non-blocking notes
1. **Two more places repeat the busy texts.** `.claude/skills/helio-api-contract/SKILL.md` line 49 quotes both old messages verbatim, but task 2.7 names only the BigQuery line.
   `openspec/specs/source-read-limits/spec.md`:197 says "too many REST source reads". Update the skill line in task 2.7 and preferably add a small spec delta.
2. **D2, cells whose JSON does not match their column.** `BigQueryTypes.natural` also passes through an ARRAY in a non-repeated column and an OBJECT in
   a non-record column. D2's "neither a string, null, record nor array" can be read as excluding them. Price every passed-through value with the
   `RestRowEstimate` walk, and put both shapes in the 3.1 generator.
3. **The 10 s view must carry `budgetBytes` too,** or a test's small density budget is lost. It also must not override an injected shorter `acquireTimeout`
   (task 3.8 needs one): take the smaller of the two.
4. **Table-mode schema:** parse and count it inside `reads.extracting` as well, so its parse reservation covers it if the deadline passes.
5. **Task 1.2 compiles on today's code, so it cannot call `BigQueryRowEstimate`.** Assert a lower bound (for example `RestRowEstimate.bytes` of page
   one's expected rows, chosen larger than the opening claim), and tighten it to equality with the implementation.
6. **Task 3.2:** add the held schema (many short-named fields, and nested single-field records) to the measured shapes. The 200 B per field price is close
   to a hand count of the object sizes.
7. **Waits add up.** The rows claim, the slot and the body pool can each wait 10 s, so an interactive read under contention can still pass Pekko's 20 s request
   timeout. REST reads have the same property today, so it is not a reason to block.
