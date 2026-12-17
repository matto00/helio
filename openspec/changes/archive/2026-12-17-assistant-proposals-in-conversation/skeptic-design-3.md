## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD 6779ed8015d6d8b035f75ccfc173416c0de40fb0 (the planning artifacts are untracked in the change dir).
Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=feature/assistant-proposals-in-conversation/HEL-2043`.

### What I verified (with evidence)

- **Round-2 CR1 (patch stale / already-applied).** The revision is in D2a (patch bullet), D8 and D9, and the spec has new
  scenarios "A stale patch set records nothing and offers a re-preview" and "A patch set already applied elsewhere is final".
  - **Can `checkStale` run before the claim and write nothing?** Yes.
    - `PatchSetApplyService.apply` (`PatchSetApplyService.scala:84-97`) does three things in order: the proposalId UUID guard, then `PatchSetApplyResolvers.resolveAll`, then the private `staleTargets`. Only after that does it call `PatchSetApplyOnce.run`.
    - `resolveAll` (`PatchSetApplyResolvers.scala:42-67`) is pre-validation only.
    - `context` is `buildUncharged`, so the pipeline-create resolver skips its live fetch (`PatchSetPipelineResolvers.scala:160-163`).
    - `PatchSetTargetFingerprint.forEdit` is read-only. A grep for create/insert/update/delete/replace calls across `*Resolvers.scala` and `PatchSetTargetFingerprint.scala` returns no hits.
    - So a public `checkStale(patchSet, user): Future[Either[ServiceError, Vector[StaleTarget]]]` is the same code that `apply` runs first. Exposing it is clean: the file is 325 lines.
  - **Is the 409 body reusable?** Yes. `ServiceError.PatchSetStale(staleTargets, message, ...)` maps to 409 `PATCH_SET_STALE` with `staleTargets` (`ServiceResponse.scala:94,127,146`). `PatchSetAlreadyApplied` maps to 409 `PATCH_SET_ALREADY_APPLIED` (`ServiceResponse.scala:107-121`). Both exist today.
  - **Is already-applied correctly terminal?** Yes. `PatchSetApplyOnce.run` (`PatchSetApplyOnce.scala:38-39`) returns `PatchSetAlreadyApplied` when the claim fails. D2a now classifies it as terminal and excludes it from the retryable `Left` rule.
- **Round-2 CR2 (link for a patch-set pipeline create).** `PatchSetApplyForward.scala:88` returns `newId = Some(summary.id)` for the pipeline create. `EditOutcome.newId` exists (`PatchSetApplyProtocol.scala:32-38`). D4 maps it, and the spec adds the scenario "A patch set that creates a pipeline links to it". Verified.
- **Folded notes.**
  - `frontend/src/test/envMock.ts:7` sets `IS_DEV = false`, as D10 states.
  - The hel1585 tour visits `/proposals/review` at `e2e/support/hel1585-document-never-scrolls.ts:67-69`. D10 omits the `e2e/support/` directory; that is a nit.
  - V159 is free on `origin/main` (`git ls-tree origin/main backend/src/main/resources/db/migration/ | grep -c V159` → 0).
- **Combined boundary and repeated ids.** These are now stated in D2 step 1, D2a and D8 ("one rule, both sides"). They are consistent with the spec.
- **New contradiction check.** I read the new patch ordering against D2 and the spec requirement "Applying records the outcome on the conversation exactly once". I found one contradiction (CR1 below).

### Verdict: REFUTE

### Change Requests

1. **The new pre-claim `checkStale` can hide a recorded outcome, which contradicts the spec (D2 step 1/2, D2a patch bullet, spec "Applying records the outcome ... exactly once").**
   - **Where the check sits.** D2a puts the patch resolve and stale check after D2 step 1 and before the claim. Step 1 checks only "replaced". An existing outcome is detected only by the claim in step 2.
   - **The failure case.**
     - Tab A applies a patch set. Its own writes change the targets' editable state.
     - Tab B still shows the undecided card, because it polls only while `applying`. Tab B clicks Apply.
     - Tab B's `checkStale` now finds the fingerprints stale and answers `409 PATCH_SET_STALE`. It never reaches the claim, which would have answered 409 with the `applied` outcome.
     - The same happens when the second request lands after the first apply's first write.
   - **Consequences.**
     - The spec requirement "SHALL answer 409 with the current outcome ... when an outcome exists that is not a retryable failure" is false for patch sets.
     - The scenario "Double click and a second tab apply once ... the other request answers 409 carrying the outcome" is also false for patch sets.
     - The newest card offers "Re-preview" on a proposal that is already applied. The re-preview of an applied set can itself fail: for example, a delete edit's target is already gone, so `resolveAll` gives a 404. The user then never sees "Applied" until a reload.
   - **A related ambiguity.** The plan does not say what `checkStale` returning a resolve `Left` (404/403/400) does. It could be answered raw with nothing recorded, or it could fall through to the claim and be recorded as a retryable `failed`.
   - **Required revision.**
     - In D2, after the step-1 checks and before the patch `checkStale`, read the existing outcome. If one exists and is not a retryable `failed`, answer 409 with it, exactly as the claim would. The claim stays the authoritative race guard; this read is only a pre-check.
     - Say that a resolve `Left` from `checkStale` falls through to claim, apply and the D2a classification. Alternatively, state the other choice explicitly and add it to the spec.
     - Add a backend case: a patch set already `applied`, then a second apply that carries the original (now stale) fingerprints, answers 409 with the `applied` outcome and not `PATCH_SET_STALE`.
     - Add the matching mutation: move the existing-outcome read after `checkStale`, so the case goes red.

### Non-blocking notes

- D10 cites `hel1585-document-never-scrolls.ts:67-69`; the file is `e2e/support/hel1585-document-never-scrolls.ts`.
- D2a: `checkStale` must keep `apply`'s order, which is the proposalId UUID guard, then resolve, then stale. After D3's server-side proposalId replacement the guard can never fire, but say so so `checkStale` is not written without it.
- `checkStale` plus `apply` runs `resolveAll` twice per patch apply. That is acceptable because the patch apply context is uncharged (no live fetch), but state it.
- Everything else from rounds 1 and 2 is resolved. Apart from CR1, the plan is implementable as written.
