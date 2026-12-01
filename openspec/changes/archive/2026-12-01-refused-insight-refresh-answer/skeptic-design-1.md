## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 790fe00d66e92e196b963a2f8d52114c40564de3 (change dir untracked, artifacts only).

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` READY, branch `bug/refused-insight-refresh-response/HEL-1897`.
- **Design context matches the code.** `InsightRenderService.refresh` (lines 108-116) answers
  `Right(InsightRefreshAccepted(id, started))` from the `inFlight` claim alone. `startRender` (172-187) runs
  `renderGuarded` un-awaited. `renderGuarded` (189-203) calls `pipelineRepo.currentWriteAccessInternal` and returns
  `RenderResult.Refused` with no row, charge or send when `!access.mayWrite`. The defect is real: a refusal there cannot
  reach the HTTP answer.
- **The ADT supports D2's mapping.** `PipelineWriteAccess.scala:14-19` has `Owner | Editor | Viewer | NoAccess | PipelineGone`,
  so Viewer -> 403 and NoAccess/PipelineGone -> 404 can be told apart. The admission answers the design reuses are the
  live ones: `InsightAccess.resolve` -> `NotFound("Output not found")`; `refresh` viewer ->
  `Forbidden("Only the pipeline owner or an editor can refresh an insight")`.
- **The route needs no change.** `OutputRoutes.scala:186` uses
  `ServiceResponse.run(wiring.service.refresh(...))(a => Accepted -> ...)`, so a `Left` already maps to 403/404.
- **Option (b) needs no product call.** The 403 and 404 are already documented outcomes for this route (main spec
  `Manual refresh` requirement, lines 85-97). The `Manual refresh` text "respond 202 ... without waiting on the model"
  stays true, because the design waits for one DB read and never for the model. The only requirement sentence that
  changes is HEL-1882's "The `202` response SHALL be unchanged", and the ticket offers (b) as an option. Rejecting (a)
  is justified: a new attempt status would need a role-shaping rule for viewers.
- **No new gap between check and render.** Today the check's `flatMap` starts `renderAuthorised`. D2 starts it from
  the same continuation, so there is no second check and no added window. The check keeps its position before every
  attempt row (`noSend`/`write` live in `renderAuthorised`/`proceed`), before `quotaGate.checkAndIncrement`, and before
  `send`.
- **Automatic triggers are untouched.** `renderForRun` and `runCandidates` call `startRender` with no `requester`, and
  D2 keeps the `None` path.
- **The race harness still applies.** `InsightRefreshGrantRecheckSpec` commits its revoke or downgrade inside the
  delegating `AccessChecker.requireAccess`, after the role was read and before `refresh` maps. Under D2 the awaited
  `currentWriteAccessInternal` then sees the change, so the four race cases can assert the `Left` answers. They are red
  on main, which asserts `Right(... started = true)` at line 81.
- **The failed-re-check case (D3) is testable.** `PipelineRepository` is a non-final `class` (line 15), so a test can
  override `currentWriteAccessInternal` to fail.
- **The client is unaffected.** `useInsightRefresh.ts` catches a failed post and calls `setFailed(true)` (lines 55-57).
  `useAskPin` calls `refreshOutputInsight(...).catch(() => undefined)`. Neither changes shape.
- **The spec delta is valid.** The MODIFIED requirement name matches the main spec's line 108 exactly. It keeps both
  existing scenarios, splitting revoke and downgrade, and adds the 404/403 answers.
- **Scope and acceptance criteria are covered.** Red-first plus mutations (tasks 1.x, 3.1), ordering kept (D2), role
  shaping unchanged (non-goal, no read-path edits), contract text (D4 / task 2.3), seam test correctly not needed since
  the body shape is unchanged, and no migration. There are no placeholders, TODOs or contradictions between proposal,
  design and tasks.

### Verdict: CONFIRM

### Non-blocking notes

1. **Mutation (4) is ambiguous under the new structure.** "Move the check after the quota charge" is hard to apply once
   the check gates the response. A more direct mutation is: in the refused branch, answer `Left` but still start
   `renderAuthorised`. That must go red on sends, rows and charge. Run that one in addition to, or instead of, (4).
2. **Release `inFlight` and fire the observer before the `refresh` future completes on a refusal.** Otherwise the
   1.2 "a following owner refresh starts a render" case can race the release, and pass or fail by timing. Assert it
   deterministically: the second refresh returns `started = true`.
3. **The spec delta does not cover D3.** It has no scenario for "re-check DB failure -> error, not 202". Consider
   adding one so the requirement records what the test enforces.
4. **One residual is accepted but undocumented.** The `started = false` path skips the re-check, so a requester who
   just lost access still gets `202 {started: false}` when another render is in flight. That answer is truthful (a
   render is in flight) and admission ran. Optionally mention it in design Risks.
5. **Route comment wording.** The comment at `OutputRoutes.scala:175-177` ("answers 202 without waiting on the model")
   stays accurate. If it is touched, note that the 403/404 can also come from the render-start check.
