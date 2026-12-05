## Skeptic Report — design gate (round 6, skeptic-design-6.md)

Reviewed at HEAD 4e53a8b37851ab4ad9e0ea0c6b2f990e5cce2ba6. The planning artifacts are untracked, and no code has changed. This round checks only the two defects from round 5 (CR1, CR2) and the round-5 notes. I judged the design against owner ruling 2 and did not reopen the cap or the value 4.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio branch=bug/bound-default-rest-read-heap/HEL-1961`.

- **CR1 (limit messages behind the `Page n: ` prefix): addressed.**
  - I re-read the live code:
    - `RestPagedFetch.scala` `named(err)` prefixes errors from page 2 on. The `RestPagination.next` error is prefixed too.
    - `budgetError` is returned without a prefix: from `overdue`, from `Left(_) if overdue` and from `onDeadline`.
    - `SourceReadLimits.isLimitError` (`:35-36`) and `forSource` (`:30-31`) match by equality.
    - `InProcessPipelineEngine.scala:820` raises `SourceReadLimitException` only when `isLimitError` is true.
    - `PipelineRunTerminalWrites.scala:105-109` and `PipelineRunSupport.scala:39-40` report a `SourceReadLimitException` message as is, and anything else as "Pipeline execution failed".
  - The fix is new D4d. `isLimitError` and `forSource` accept an optional `^Page \d+: ` prefix. They recognise:
    - the too-many-values message;
    - the too-dense and per-owner busy messages, by fixed prefix;
    - `LargeReadGate.BusyMessage`;
    - `budgetError`, by its prefix "Pagination exceeded its".
  - `forSource` keeps the page number. With this, both failure modes the owner accepted reach a root run as a message that names the source, not as the generic one. That is the "clear busy message" the ruling asks for.
  - **No status-code side effect** (HEL-1964 stays out of scope):
    - dry-run/sync: `executionFailureError` maps both `SourceReadLimitException` and the fallthrough to 422, so only the message text changes;
    - sample: `SourceSampleService.scala:148-152` maps both `SourceReadLimitException` and a plain `IllegalArgumentException` to 502;
    - infer (`SourceService.scala:336-351`) passes the raw `Left` through as a 502.
  - **Prefix matching cannot pick up untrusted text.**
    - Every upstream-derived error starts with `HTTP <code>:` or a curated phrase. A response body can never start the message, so a body cannot pass the fixed-prefix match.
    - `RestRetry` retries on HTTP status only, so a busy `Left` is never retried as a request failure.
  - **Run-level specs, red first:** task 6.2 covers page-2 per-owner cap, page-2 too-dense, deadline through slot waits, and the pre-existing opt-in page-2 case.
  - **Existing tests:** the only tests that pin "Pagination exceeded" are connector-level (`RestRetrySpec`, `RestPagedFetchDeadlineSpec`, `RestPagingEarlyStopSpec`), and the change does not affect them. Task 6.2 tells the implementer to update and name any run-level test that asserts the generic message.
  - **Surfaces:** task 6.4 enumerates sample, preview, infer, create and the dry run.
  - **Spec:** the requirement text and the new scenario "A limit error on a later page reaches the run" match the design.

- **CR2 (slot gate under D4b): addressed.**
  - The new D4b bullet puts the slot gate under the holder:
    - a pending slot waiter is cancelled at close;
    - a slot grant that races close is released at once;
    - close never releases a slot held by in-flight work;
    - every outcome releases the slot: success, non-2xx, request failure, both busy timeouts, too-dense, exception, `overdue` and deadline drop.
  - Map hygiene is stated: an entry is removed when its count is zero and its queue is empty.
  - Task 6.1 covers the full leak matrix, red first:
    - a timed-out waiter leaves the count unchanged;
    - each outcome releases exactly once;
    - a waiter pending at the deadline, and while the probe outlives the fetch, ends with 4 free slots;
    - 5 reads through the 30 s timeout leave 4 free;
    - the map entry is removed.
  - The spec adds: "No slot SHALL outlive the read that took it, including a read abandoned while waiting for a slot."
  - **The retry backoff does not hold a slot:** a non-2xx releases the slot with its body reservation (D4a), and every retry takes a slot afresh (D4a, "Same-owner concurrency sources").
  - **The probe after the deadline:** the slot wait is bounded by `min(30 s, timeLeft())`, and `timeLeft` is zero once `hit` is set (`RestPagedFetch.scala` `timeLeft`), so a probe's slot wait ends at once.

- **Round-5 non-blocking notes: all taken up.**
  - The busy message names "the account that owns this source's connector".
  - The cap is interpolated from `SourceReadLimits.PerPrincipalSlots`.
  - Failure mode 2 quotes the user-visible `budgetError` and names the issuer's internal string as never shown.
  - Failure mode 1 is worded as "if none of those 4 finishes within that wait", in both D4a and the spec.

- **Placeholders:** I found no TODO or TBD in proposal, design, tasks or spec (grep).

### Verdict: CONFIRM

### Non-blocking notes

1. **Slot-gate concurrency invariant.**
   - Task 6.1 tests leaks but not the analogue of pool spec (a): a principal never holds more than 4 slots under concurrent acquires and releases, including when an entry is removed at zero and recreated.
   - Removing an entry at zero is exactly where a stale-entry race could hand out a 5th slot.
   - Recommend:
     - add that case to 6.1;
     - implement with `ConcurrentHashMap.compute`/`computeIfPresent`, as `DraftPreviewGate.scala:49-62` already does, or under one lock, as `LargeReadGate` does.
2. **Do not name the source twice.**
   - D3 quotes the too-dense text as `Source "<name>": The response is too dense ...`, while D4d has `forSource` add the `Source "<name>": ` prefix.
   - The connector-level message should carry no source name, as `TooManyValuesMessage` does today. The final text is then `Source "x": Page 2: The response is too dense ...`.
   - Assert the exact final string once in 6.2.
3. **`forSource` today names the source only for `TooManyValuesMessage`** (`SourceReadLimits.scala:31`). Task 6.3 should state that it now names the source for every recognised message, including `LargeReadGate.BusyMessage` and `budgetError`, which pass through unnamed today. This is what the spec's "naming the source" requires.
4. **The spec wording overstates infer.** It says every limit error reaches "a run, preview or sample naming the source". Bare-URL infer/test has no source name (it passes the raw `Left` as a 502). The spec does not claim infer, but task 6.4's table should state that infer shows the message without a name.
5. **The proposal's Impact line omits a visible behaviour change.** It says "No API shape ... change". It should also say that a paging time-out, and a page-2+ limit error, now show in a run's `errorLog` and dry-run 422 as a curated message instead of "Pipeline execution failed". The PR body should say the same.
6. **Cosmetic:** the "Lock order" paragraph now sits under the D4d heading. It belongs with D4a/D4b.
