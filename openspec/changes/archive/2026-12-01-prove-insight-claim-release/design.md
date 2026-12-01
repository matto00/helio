## Context

`InsightRenderService.startRequested` claims `inFlight` for the Output, then calls
`pipelineRepo.currentWriteAccessInternal`. On `Failure(e)` it calls `abandon(RenderResult.Errored)` (removes the claim,
notifies the observer) and fails the returned future. A refresh that finds the claim held answers
`Right(InsightRefreshAccepted(id, started = false))` without touching the repository. The `inFlight` set is a per-instance
field, so only a same-instance follow-up can observe whether the claim was released.

## Goals / Non-Goals

**Goals:** one deterministic test that is green on main and red when the failure-path release is removed.

**Non-Goals:** any production change (if the release turns out to be missing, escalate: that is a behaviour change);
splitting `InsightRenderService`; touching other cases in the spec.

## Decisions

- **D1 Fail-once repository.** Anonymous `PipelineRepository(ctx, dataSourceRepo)` subclass overriding
  `currentWriteAccessInternal`: an `AtomicInteger`/`AtomicBoolean` makes the first call `Future.failed(...)`, later calls
  `super.currentWriteAccessInternal(...)`. Alternative (two repositories swapped between calls) is impossible: the
  repository is a constructor argument, so a same-instance test needs a stateful one.
- **D2 Same instance.** Build `svc` once; first refresh by the editor fails (assert `isFailure`, observer `Errored`,
  no send, no row, no charge, as today); then `observed.remove(fx.insight.value)` and a second `svc.refresh` by the owner
  asserts `Right(InsightRefreshAccepted(fx.insight.value, started = true))`, then `result(fx.insight).reachedModel shouldBe
  true` and `model.sends shouldBe 1` (the second render really ran, so the claim taken by the second call is real).
  Also assert the fail-once repository was called exactly twice (proves the second call reached the re-check, i.e. was
  not short-circuited, and that "fails once" held).
- **D3 Name.** Rename to state the proof, e.g. "answer an error, not 202, when the render-start check itself fails, and
  release the claim: the same service's next refresh starts (no send, no row, no charge on the failed attempt)".
- **D4 Mutation proof (not committed).** Mutation mA: in the `Failure(e)` branch replace `abandon(RenderResult.Errored)`
  with `observe(id, RenderResult.Errored)` (observer still notified, claim not released). Run the full spec file: the new
  test must be red on `started = false`; record transcript. Also record the OLD test (main's version) green under mA, as
  the evidence that the original test was blind (the "red first" for a test-only change: the defect is in the test).
  Revert the mutation and confirm `git diff` of `backend/src/main` is empty.
- **D5 Verification.** Lane-private DB (`helio_hel1916`, JDBC `DATABASE_URL`), `sbt -J-Xmx3g` with `nice -n 19`,
  `testOnly com.helio.services.insights.InsightRefreshGrantRecheckSpec` (full file), then the other insight spec files.

## Risks / Trade-offs

- [The observer promise from the first attempt is reused] -> `observed.remove` before the second refresh, as today.
- [A later refactor moves the release out of `abandon`] -> the test asserts behaviour (`started = true`), not the helper.
