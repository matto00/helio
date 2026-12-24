## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 4d3988e12b438b0486e7216ebd26f565c5e656e9 (change dir untracked). Paths are under `backend/src/main/scala/com/helio/`.
No server, DB or test run was needed; all findings come from reading the code and from arithmetic on the repo's own constants.

### What I verified (with evidence)

- `scripts/concertino/prior-reports.sh ... skeptic-design` answered `READY count=0`: this is the first round.
- The root cause claim holds: `DataSourceTable.*` includes `inferredSchema` (`DataSourceRepository.scala:307`), and its mapper parses the
  whole column.
- The list of direct `.inferredSchema` readers of a read-back source holds (grep over main): `PipelineAnalyzeReads:104,203,225`,
  `PipelineAnalyzeProjection:82`, `PipelineNodeReads:208`, `PipelineNodeSchemas:36,40`, `PipelineStepOwnership:93`,
  `PipelineProposalAnalyze:232`. `toDataSourceEntry` uses none (`WorkspaceContextEntryOps:16-17`). `update` writes only
  name/config/updatedAt, so an empty in-memory list is not written back.
- The list of `DataSourceResponse.fromDomain` users is NOT complete (change request 1).
- The MCP fallback claim in D4 holds: `helio-mcp/src/contextBuild.ts:219`, `batched ?? (await api.analyzePipeline(...))`.
- One Sleeper-sized analyze fits an empty pool. `heldBytes` is 156.1 MiB for one list and 311.2 MiB for root plus baseline, against 352 MiB.
  A patch-set edit (`heldBytes + saveBytes` + the unit's floor claim) is 329.2 MiB. Both are tight, and neither is refused by arithmetic.
- The ticket's two criteria each have tasks. No migration is planned.

The direction (list-free row projection, set-based projected reads, one claim per step, streamed list) is sound. The gaps below are specific.

### Stated selection criterion

"no uncharged whole-list parse left, by construction; no availability loss for ordinary workspaces." (design.md, Goals)

### Verdict: REFUTE

### Change Requests

1. **D1 silently empties the refresh response of CSV, text, PDF and image sources, and D8 would not catch it.**
   `POST /api/data-sources/:id/refresh` reads the source with `findByIdOwned` (`DataSourceRefreshOps.scala:29`), and each of the four kinds
   answers `.map(_ => Right(source))` (`:148`, `:187`, `:231`, `:279`): the read-back source, not the upsert's result. The route
   writes it with `DataSourceResponse.fromDomain` (`DataSourcePreviewRoutes.scala:60,62`). After D1 the body carries `inferredSchema: []`.
   Design Context says "everything else ignores it" and omits this path, so it breaks standing constraint C3.
   - Add this path to D1 or D6, to tasks 2.x and to the byte-identity specs in 3.4. Today's body carries the list from BEFORE the refresh. Say
     whether that is preserved or whether the list just written is returned; returning the new list is a wire change and must be stated as one.
     A wide CSV answered with the previous list also needs a charge.
   - Fix the guard. D8 (b) scans for `.inferredSchema` reads, but this leak goes through `fromDomain`, which has to be allowlisted. So
     "D8's guard covers it" (D1, Hazard) is false for the most likely leak: a read-back source reaching a response. Make the guard cover every
     `DataSourceResponse.fromDomain` call site, or make the difference visible to the compiler (a response cannot be built from a list-free
     source without passing a list). `inventory.md` must list every `fromDomain` caller with where its list comes from.

2. **D4/D9: the analyze claim ends before the memory it admits is gone, and the heap proof has no pass condition.**
   `withLists` closes when `f` (the projection) ends. The response still holds per-root and per-step column objects, then the JSON tree, String and
   bytes are built with no charge. HEL-2215 measured the tree, String and bytes of ONE Sleeper column list at 138.2 + 62.0 + 62.0 MiB (archived
   design.md, Context). Full analyze repeats a list per root and per step. Three concurrent analyzes can therefore pass the claim one after
   another and still exceed 1,536 MB while marshalling. That is the ticket's symptom ("several at once can exceed the heap").
   Task 1.3 makes exactly this case the red, D9 says "After: ... peaks inside the charge at 1.10", and the Non-goals and Risks say the response
   memory is only measured. These cannot all hold.
   - Either hold the analyze claim (sized for it) until the response is marshalled or written. The existing `schemaHold`/`SchemaUnit` does this:
     the marshalling to a strict entity happens inside the route future it watches.
   - Or state plainly that concurrent wide analyzes can still run out of memory, and raise that as an escalation before execution.
   - In both cases write the pass condition for the 3-concurrent-analyze run into task 3.2 (backend survives; peak bound; which requests may be
     refused).

3. **D5 takes a claim, a per-user slot and a possible 503 for ordinary source pages.** The floor is per page, and it is small: `SchemaClaimBytes` =
   1,677,576 bytes. By `heldBytes`, 200 sources x 15 columns x 12-character names is 1,687,576 bytes, already above it (200 is the default page
   size, and 500 is allowed). Such a page would open a `SchemaUnit`: one of the user's 4 slots, a wait of up to 10 s, then 503 when another tenant's
   runs fill the pool. Today it always answers. This contradicts the proposal ("Small reads take no claim, so a full pool never refuses an
   ordinary workspace"), the design Goal, and the spec scenario "An ordinary page". Set a rule that keeps ordinary pages unclaimed (for example, a
   list-specific floor, or charging only when some source is wide), give its worst-case uncharged memory under concurrency, and add a spec: full
   pool plus 200 ordinary sources gives 200. Check the same sum-over-everything floor for context-analyze: with a full pool, D4 omits pipelines of an
   ordinary workspace once their lists together pass it.

4. **D5: the charge covers one batch, but the design allows two.** It charges `max batch estimate` once and says "Prefetch at most one batch". The
   spec says "one batch in memory at a time". With a prefetch, one batch is being written while the next is held. Either drop the prefetch or charge
   two batches, and make design and spec agree.

5. **D5: a batch read is not bounded against change, except for split sources.** Only "a source split over batches" is checked by `updated_at`.
   - An unsplit small source refreshed to 650,000 columns between the precount and its batch would be read whole under a small charge. D2's `Grew`
     bound is not carried over to the batch statement. State the bound for every batch.
   - Say what `updated_at` is compared with (the page snapshot, or the first batch), and what a source deleted mid-stream does. Without a rule its
     missing rows would become `[]`.
   - An unsplit source rewritten after the page read would pair the old name and `updatedAt` with the new list. Today the row is one snapshot. Decide
     and state it.
   - Say what a badly shaped stored list does on this route: today the whole list request fails.

6. **D6: no outcome is given when the previous list cannot be charged after the config was already saved.** Three post-save answers use the read-back
   source: `CreateSourceEnvelope.scala:119` (inference failed), `:129` (save refused busy) and `SourceConfigEditService.scala:174` (exception).
   In the `:129` case the pool is full by definition, so the follow-up charge for a wide previous list is likely refused too. The edit is committed, so a
   503 would misreport it, and an empty list would break C3. Name all three sites, choose the behaviour (for example, read the previous list under a
   claim before the update for every wide edit), and add a spec.

7. **Missing spec delta.** D3's floor also applies to create and dry runs (task 2.3 moves those callers). The existing requirement "Pipeline creation and
   apply read a root's stored column list only under a claim, without a full parse" (`openspec/specs/source-read-limits/spec.md:876`) says a needed
   list is read "only after claiming". The new "at or below that size SHALL take no claim" contradicts it, and the change only ADDS requirements. It also
   says `analyze-proposal` is not covered. Add a MODIFIED delta for that requirement and list it in the proposal.

### Non-blocking notes

- Send deadline: three Sleeper-sized sources are about 177 MiB, and `schemaHold` ends the stream after 60 s, so the client needs about 25 Mbit/s
  plus the database time of every batch. A slower client can never load the page, and a retry does not help. Add this to Risks and let 1.4 report it.
- Root plus drift baseline makes one Sleeper analyze claim 311 of 352 MiB, so any other wide work makes it busy. Computing the drift in SQL would
  roughly halve it. Worth a line under Rejected.
- Patch sets also store and re-parse copies of the list outside `data_sources`: `PatchSetApplicationRepository.scala:172` writes the journal, and undo runs
  `json.convertTo[DataSourceResponse]` in `PatchSetUndoConflictCheck.checkDataSource` and `PatchSetUndoRestorers.restoreDataSourceUpdate`. D4 treats
  the baseline copy as in scope, so list these in `inventory.md` with a stated class. The journal write also happens while D7's charge is held, so
  measure it against the 1.10 rule in C1.
- `workflow-state.md` is in the change directory; check that it is not committed by accident.
