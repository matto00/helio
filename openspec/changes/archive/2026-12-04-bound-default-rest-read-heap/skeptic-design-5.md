## Skeptic Report — design gate (round 5, skeptic-design-5.md)

Reviewed at HEAD 4e53a8b37851ab4ad9e0ea0c6b2f990e5cce2ba6. The planning artifacts are untracked, and no code has changed yet. I judged the design against owner ruling 2 (body-pool-per-principal-4). I did not reopen the cap or the value 4.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio branch=bug/bound-default-rest-read-heap/HEL-1961`.
- **Ruling recorded:** `ticket.md` ("Owner ruling 2") and design D4a quote the ruling verbatim, and the cap value is attributed to the owner.
- **Round-4 CR1 is addressed against the ruling:**
  - (a) The same-owner concurrency sources are enumerated in D4a: roots via `Future.sequence` (confirmed at `InProcessExecutionBackend.scala:54`), secondaries, 3 concurrent runs plus dry runs, sample/preview/create/infer/re-infer, editor grantees keyed to the connector owner, and ephemeral analyze reads.
  - (b) The count is now the owner's decision and is not re-derived.
  - (c) Both new failure modes are stated in D4a, the spec requirement text, the proposal and Risks. CLAUDE.md and the PR body are planned in task 4.2.
  - (d) Task 2.1 and the spec scenarios add: 8 roots against fast upstreams succeed; a slot wait reaching the paging deadline ends as a paging time-out; and a 5th read of one owner waits, then busy-fails, while another owner proceeds.
- **Round-4 non-blocking notes are all taken up:**
  - The ephemeral key is a new parameter, with both callers named.
  - `buildResolvedRequest` returns the connector (no second resolve).
  - Per-principal specs run through the real request path with a stub connector repository, never `fetchOverride`.
- **The body reservation is taken before the request is sent.** This is stated in D4a, in the spec ("before the request is issued"), and in a D6/task 2.1 driver spec. The real-HTTP-server spec is red-first under a post-header reservation.
- **The paging deadline is wired the way the design assumes.** `RestPagedFetch.fetch` computes `deadlineAt` at fetch start (`RestPagedFetch.scala:43`). The `onDeadline` timer completes the fetch with `budgetError` independently (`:52-54`), and `timeLeft` is passed to `issue` (`:60`). So `min(30 s, timeLeft())` is implementable at the issuer, and a slot wait crossing the deadline does end in `budgetError`.
- **Lock order:** this is unchanged from round 4, which I re-traced. Slot waits hold nothing, body waits hold only the slot, and a parse holder never waits. No cycle.
- **Where the curated messages actually reach the user** (new finding, CR1):
  - `RestPagedFetch.scala:75` produces `named(err) = if (n == 1) err else s"Page $n: $err"`, and `:89` produces `s"Page $n: $err"`.
  - `SourceReadLimits.isLimitError` (`SourceReadLimits.scala:35-36`) is an equality test: `err == TooManyValuesMessage || err == LargeReadGate.BusyMessage`.
  - The engine converts a REST Left (`InProcessPipelineEngine.scala:820`) into a `SourceReadLimitException` only when `isLimitError(err)`; otherwise it becomes an `IllegalArgumentException`.
  - A root-load `IllegalArgumentException` is not wrapped in a `StepExecutionException`. `PipelineRunTerminalWrites.scala:105-109` and `PipelineRunSupport.scala:38-41` therefore map it to the generic `"Pipeline execution failed"`. An existing test pins this: `PipelineRunServiceSpec.scala:1048-1063`, "A primary-source-load failure ... the persisted errorLog is the SAME pre-existing generic constant".
  - Under this design, the slot and both pools are taken per page. So a paged default read refused on page 2 or later (per-owner busy, instance busy, or too-dense) returns `"Page n: <message>"`. That string fails equality and also fails a "fixed prefix" match. The paging time-budget error (`"Pagination exceeded its 120 s total time budget after N completed pages"`) is not a limit error at all.
  - For a pipeline root, both owner-accepted failure modes would therefore be reported to the user as `Pipeline execution failed`. The spec delta says otherwise: "fail with the per-account busy error" and "fail with the existing paging time-budget error".
  - The opt-in path never hit this, because its permit is taken once per read, before any page. Per-page acquisition is what makes it reachable now.
- **Slot-gate leak coverage** (new finding, CR2):
  - D4b's close semantics (cancel a pending waiter; release a grant that races close) are written for "the pool's queue". Task 2.1's leak matrix (timed-out waiter leaks nothing; release exactly once on success, failure and a thrown exception) is listed "for both pools".
  - The per-principal slot gate has its own waiter queue (task 3.3), but no artifact puts it under D4b or that leak matrix. Task 2.1's per-principal spec covers behaviour only.
  - A leaked slot is permanent for the life of the process. After 4 leaks, every default REST read for that owner busy-fails until restart. That is worse than a pool leak, and a cancel-at-close or grant-races-close bug is exactly where it would happen (the deadline timer firing while page k+1 or the HEL-1901 probe waits for a slot).

### Verdict: REFUTE

### Change Requests

1. **The curated busy, too-dense and paging-budget messages must survive the `"Page n: "` prefix and reach the user of a run, as the ruling's "clear busy message" requires.**
   - **Revise D4a/D6 and task 3.2/3.4** so that `isLimitError`/`forSource` recognise the per-owner busy message, `LargeReadGate.BusyMessage` and the too-dense message when they arrive prefixed by `RestPagedFetch` (`:75`, `:89`). Either strip or allow an optional `^Page \d+: ` prefix, or carry a typed limit outcome out of the paged fetch. Keep the page number in the final text.
   - **Decide how the paging time-budget error reaches a root run.**
     - Preferred: make it a recognised limit error, so failure mode 2 shows the budget message instead of `Pipeline execution failed`.
     - Otherwise: correct the spec requirement text and D4a ("fail with the existing paging time-budget error") to say what a run actually reports, and justify that against "document ... with a clear message".
   - **Add to task 2.1 run-level (engine or `PipelineRunService`) specs, red first:**
     - (a) A paged default-limit root whose page 2 hits the per-owner cap records an `errorLog` containing the per-account busy message and the source name, not `Pipeline execution failed`.
     - (b) The same for a page-2 too-dense refusal.
     - (c) Whatever (1) decides for a root that hits the paging deadline through slot waits.
   - **Check sample/preview/infer** for the same prefixed-message surfaces, and record the result in task 1.4's enumeration.

2. **Put the per-principal slot gate under D4b's close semantics and the pool leak matrix.**
   - **D4b:** state that `ReadReservations` owns the principal slot too. At close, a pending slot waiter is cancelled and leaves the principal's queue; a slot grant that races close is released at once. Close never releases a slot held by in-flight work, which releases it itself.
   - **Task 2.1:** extend the unit/holder specs to the slot gate:
     - a timed-out slot waiter leaves the principal's count unchanged;
     - the slot is released exactly once on success, on failure (including a parse-pool busy timeout and a too-dense refusal) and on a thrown exception;
     - a slot waiter pending when the paging deadline fires (and when the HEL-1901 probe outlives the fetch) leaves the principal back at 4 free slots once in-flight work ends;
     - after the 30 s timeout path, a sequence of 5 reads leaves 4 free slots.
   - **Per-principal map hygiene:** a principal's entry is removed when its count returns to zero, as `DraftPreviewGate` does or should, so the map does not grow with every owner ever seen. Assert this in the same spec.

### Non-blocking notes

- **Per-owner busy message:** it says "for this account". For an editor grantee's run, the principal is the connector owner, not the reader. Consider "for the account that owns this source's connector", or name the source, which `forSource` will do once CR1 lands. Interpolate the cap from its constant rather than hard-coding "4" in the text.
- **D4a failure mode 2 quotes the wrong overdue string.** It cites "Pagination total time budget exceeded", which is the issuer's internal string (`RestRequestIssuer`'s `bodyTimeout() == None` branch). What the paged fetch returns is `budgetError`: "Pagination exceeded its 120 s total time budget after N completed pages". Quote the user-visible one in the spec, CLAUDE.md and the PR.
- **Failure mode 1, precise condition:** in D4a/CLAUDE.md, word it as "the 5th waits up to 30 s and fails if none of the owner's 4 in-flight requests finishes within that wait". That is what the gate implements, and it is slightly narrower than "each slower than 30 s".
