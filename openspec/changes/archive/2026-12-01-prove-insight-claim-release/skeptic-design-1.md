## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 5e6f512ac55932382be03530eadfb52dbefd4c6f (artifacts untracked in the change dir).

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/insight-claim-release-proof/HEL-1916`.
- Premise (the production code releases the claim on the failure path, so this is a test-only ticket and needs no escalation):
  `InsightRenderService.scala:121-137`. `startRequested` does `inFlight.add(id)`. `abandon` (line 123) does
  `inFlight.remove(id); observe(id, r)`. The `Failure(e)` branch (lines 125-128) calls `abandon(RenderResult.Errored)` inside
  `transform`, before the returned future completes. A held claim answers `Right(InsightRefreshAccepted(id, started = false))`
  without calling the repository (line 121). `inFlight` is a per-instance field (line 82). Every design Context claim checks out.
- Premise (the current test is blind): `InsightRefreshGrantRecheckSpec.scala:113-130`. The follow-up refresh is
  `service(model).refresh(...)`, which builds a fresh instance with an empty `inFlight`. It passes whether or not the claim
  is released. Confirmed.
- D1 is feasible. `PipelineRepository` is a concrete, non-final class (`PipelineRepository.scala:15`), and
  `currentWriteAccessInternal` is a concrete `def` (line 113), so an anonymous subclass can override it and call `super`. The
  existing test already overrides it this way.
- D2 call count of exactly 2 is sound. In the insight path, `currentWriteAccessInternal` is called only at
  `InsightRenderService.scala:124`. `renderAuthorised`/`launch` call `findByIdInternal`, not this method. The only other caller
  is `PipelineRunBackfill.scala:108`, which a refresh never reaches. Each `refresh` therefore calls the repository exactly once.
  Under mA, the second refresh short-circuits, which leaves the count at 1.
- D2 ordering is deterministic. The released claim and the observer notification both happen inside `transform`, before the
  awaited future fails, so the second refresh cannot race the release. `observed.remove` before the second refresh follows the
  refusal-path test (lines 101-112), which passes today.
- D4 mutation discriminates correctly. Replacing `abandon(RenderResult.Errored)` with `observe(id, RenderResult.Errored)`
  keeps the first attempt's `Errored` observation, so the first half of the test still passes. The red then lands precisely on
  `started = false`, and the old test stays green under mA (fresh instance). This red-under-mutation, green-on-main pair is
  the right proof for a test-only defect.
- AC coverage:
  - AC1 (one instance, a repository that fails once, the second refresh `started: true`, red without `abandon`) is covered
    by D1, D2, D4 and tasks 2.1-2.2.
  - AC2 (rename) is covered by D3 and task 2.1.
  - The driver constraints (mutation never committed, escalate rather than fix) are covered by D4, tasks 2.2 and the Non-Goals.
- Scope: one test file, nothing beyond the ACs. No contract, schema or API change, so `skip_specs: true` is correct.
- No TODO/TBD placeholders. Proposal, design and tasks agree.

### Verdict: CONFIRM

### Non-blocking notes

- Task 1.1 and 2.2 say to commit the mutation transcripts "as .txt in the change dir". Fine under C12. Make sure the
  committed text holds only test output, never a diff of the mutated source that could be mistaken for a committed mutation.
- `tasks.md` has an empty "Standing Constraints" heading. Either fill it with a pointer to the lane constraints or drop it.
- D3's example name is long. Any name works as long as it states "the same service's next refresh starts".
