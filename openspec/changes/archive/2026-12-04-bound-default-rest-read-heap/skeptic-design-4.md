## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at HEAD 4e53a8b37851ab4ad9e0ea0c6b2f990e5cce2ba6. The planning artifacts are untracked, and there is no code change yet.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio branch=bug/bound-default-rest-read-heap/HEL-1961`.
- **OpenSpec:** `openspec validate bound-default-rest-read-heap --type change` reports "Change 'bound-default-rest-read-heap' is valid".

**Round-3 CR1 (per-principal cap): the mechanism is sound, and the principal claim holds against the code.**

- **Connector-resolved paths.** `RestApiConnectorDriver.resolveConnector` (`:85-112`) returns the `Connector` on both the `Owned` branch (`findByIdOwned`, `:90`) and the `Internal` branch (`findByIdInternal`, `:91`). `credentialFor` (`:119-133`) already uses `connector.ownerId`.
  - `fetchPaged` (`:317-339`) holds the connector in scope.
  - `fetchFirstPage` and `fetchWithRetry` go through `buildResolvedRequest` (`:148-157`). That function has the connector but returns only the `HttpRequest`, so it must also return the connector (or its owner). This is an internal change only. "No new threading through the engine" is therefore true.
- **Unpersisted Auto connector.** `inferSchemaForConnector` is called from `SourceService.dryRunRestSchema:222-225`. The Auto connector there is built with `user.id` as its `ownerId`, so the key is the caller. Correct.
- **Ephemeral paths.** `fetchEphemeral`, `inferSchemaEphemeral` and `fetchEphemeralPage` (`:348-396`) take no user or context today. D4a's phrase "the calling user (`Owned(user)`), the only context those paths have" describes the callers, not the driver. Both production callers have `user` in scope:
  - `SourceService.scala:350`
  - `PipelineProposalAnalyze.scala:327`
  
  So the key has to be added to the driver signature. Task 1.4 covers this ("confirms each ephemeral caller has one"), and the "anonymous" fallback will be unused. This is a wording nit, not a defect.
- **Lock order with the slot.** A read waits for a slot holding nothing, for the body pool holding only its own slot, and for the parse pool holding its slot and body reservation. A parse holder never waits. The retry sleeps (`RestRetry.scala:111-117`) come after the body reservation and slot are released, because a retryable status releases them. I found no cycle.
- **Arithmetic.** 32 / 4 = 8 principals to fill the body pool. 4 x 8 MiB = 32 MiB = 1/8 of 256 MB. 640 MB is 41.7% of 1,536 MB, and 954 MB is 62.1%.
- **D6.** It now has a "Cross-tenant behaviour, named" paragraph.
- **Spec.** The ADDED requirement carries the slot text and the new scenario "One tenant's slow upstream does not block another tenant".
- **Tasks.** Task 2.1 adds the per-principal spec, covering both contexts, the ephemeral caller and effective-limit weighting. Task 3.3 adds the slot gate and task 3.4 wires it.

**Round-3 non-blocking notes: all taken up.**
- D2 states the fit objective: minimise E at S5b@8MiB, with ties broken by the sum of E. It fits paged shapes on the per-page increment. Task 1.3 mirrors both.
- D4a weights the body reservation by the effective limit.
- The MODIFIED scenario body now explains why its title is kept.

**New finding: the cost of the cap to one principal's own reads (CR1 below).**
- `InProcessExecutionBackend.scala:54` loads every root of a run concurrently with `Future.sequence`. I found no cap on the number of roots in a pipeline. Join, union and lookup secondaries also load through `loadSource` during the walk (`PipelineStep.scala:175`).
- `PIPELINE_RUN_MAX_CONCURRENT` allows 3 real runs per owner, and sample, preview, infer and dry runs come on top of those.
- The paging budget is a wall-clock deadline fixed at fetch start (`RestPagedFetch.scala:43`, `deadlineAt = nowMillis() + totalTimeout`). Any slot or body-pool wait between pages therefore uses up the 120 s budget.
- Taken together, one owner can legitimately issue more than 4 concurrent default-limit REST requests on one instance, all against their own connectors.

### Verdict: REFUTE

### Change Requests

1. **D4a/D6 do not state, or size against, what the 4-slot per-principal cap costs the principal's own legitimate concurrency. Its new failure modes contradict the proposal's "no default read that works today is refused" and AC4.**
   - **Today:** a run with N REST roots issues N requests at once. At 4 slots, roots 5..N queue behind the first four.
   - **New failure mode 1, unpaged reads.** A queued request busy-fails after 30 s. Requests slower than 30 s each therefore now fail a run with more than 4 concurrent REST requests from one owner. That run works today, and `Future.sequence` fails the whole run on any root.
   - **New failure mode 2, paged reads.** Each page re-queues for a slot, and the wait counts against the 120 s paging deadline (`RestPagedFetch.scala:43`). Suppose 8 paged roots each take about 70 s when run in parallel today. Serialised 4-wide, each now takes about 140 s and fails "Page N: ...". The same applies to 3 concurrent scheduled runs of one owner with 2+ REST roots each.
   - **Revise D4a, D6, Risks and the spec requirement text to do all of the following:**
     - (a) Enumerate the same-principal concurrency sources: concurrent roots (`InProcessExecutionBackend.scala:54`), secondaries, 3 concurrent runs, and sample, preview, infer and dry runs.
     - (b) Justify the slot count against them, or choose a different count or keying. Options include a larger count; slots per read rather than per request; a per-principal byte share rather than a request count; or a slot wait that does not count against, or time out before, the paging deadline.
     - (c) State the remaining same-principal consequence explicitly, including the paging-deadline interaction.
     - (d) In task 2.1, add a spec proving that a run with more concurrent default-limit REST requests than the cap, all from one principal against fast upstreams, succeeds. This shows the slots cycle rather than fail. Add a case for a paged read whose slot waits cross the paging deadline, ending through the curated `overdue` path, not a busy message mistaken for an upstream error.
   - **If a same-principal regression remains that the owner ruling did not cover,** name it so the orchestrator can raise it. The owner accepted busy-fails from dense reads competing for a bounded pool. He did not accept a per-user request-concurrency limit on REST sources.

### Non-blocking notes

- **D4a wording on the ephemeral key.** "The only context those paths have" should say the driver's ephemeral methods take no user today. Both callers (`SourceService.scala:350`, `PipelineProposalAnalyze.scala:327`) have `user`, so it is passed in as a new parameter. The "anonymous" fallback is then expected to be unused.
- **`buildResolvedRequest` must surface the connector or its owner** to `fetchFirstPage` and `fetchWithRetry`. State this in task 3.4 so the executor does not resolve the connector twice (a second DB read per request).
- **`fetchOverride` test paths have no connector.** State which principal recording-pool tests use, so the per-principal spec does not run vacuously through the override.
