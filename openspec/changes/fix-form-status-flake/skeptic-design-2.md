## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed HEAD db6bf22f6cbcc7a12009e7c09642e990a82f7b97 (the change dir is untracked; artifacts read from disk).
Spawn-cwd guard: READY.

### What I verified (with evidence)

- **The diagnosis still holds on the failure-1 artifact.** The trace network files under
  `.concertino/scratch/HEL-2109/trace1/` contain `POST /api/panels/9ba6c8b5-.../submit` (in `0-trace.network` and
  `2-trace.network`), and `2-trace.network` has 6 `"status":429` entries. This matches round 1's detailed reading
  (submit refused with `429`, `Retry-After: 19`, and the afterAll DELETEs also refused).
- **Failures 2-4 are still unverified.** `ci-150886537532.txt` holds only "run 49053094522 is still in progress".
  D1 and task 1.1 correctly make these a probe step that stops the work.
- **The guard machinery exists as the design describes.** `e2e/support/apiRequestCounter.ts` exports
  `MAX_WINDOW_TARGET = 90` (line 12) and `attachContextApiCounter` (line 135). The helper has `markFulfilled` and
  records `auth/register` as uncharged. Its `maxSlidingWindow` is stricter than the backend's fixed window, which is
  the right direction for a guard.
- **Round-1 change requests:**
  1. Per-principal guard: addressed (D4, tasks 3.1/4.1, standing constraint C2). On the current spec layout
     (`e2e/hel1819-form-live-region-gap.spec.ts`), one principal per page-driving test comes to about
     15 seeding + 51 (3 loads) + 4 cleanup ≈ 70 for each gap test. The live-region test comes to ≈ 37, and the
     measurer to ≈ 51. All are under 90.
  2. Identity of the fresh principal: addressed (D4: the live-region principal owns its dashboard and form, so the
     owner-submit semantics are kept, and the measurer stays an editor grantee).
  3. Red from natural traffic: addressed (D2, task 2.1, standing constraint C1).
  4. Cleanup covered: partly addressed. D5 and task 3.2 exist, but see Change Request 1.
  5. AC4 task: addressed (task 5.1).
- **Cleanup ground truth (new finding).** The spec's afterAll (lines 130-135) deletes the dashboard and then the
  three data sources. It never deletes the pipeline created at line 91, whose only root is `chartSource`.
  `DataSourceDeleteOps.delete` (`backend/.../services/sources/DataSourceDeleteOps.scala:31-42`) refuses any source
  that has references (`findReferences` not empty → `DataSourceDeleteError.conflict`). `DataSourceRoutes.completeDelete`
  renders that as a structured `409` (`ServiceError.Conflict` → `StatusCodes.Conflict`, `ServiceResponse.scala:142`).
  So the chart-source delete fails with `409` on **every** run, whatever the rate limit does. The pipeline and its
  Output are leaked on every run too. The design's Context says the leak is caused by the 429s. That is only
  partly true.
- **No relaxation of the test.** D6 rules out timeout increases. The rate limit is not touched. The 2xx assertion
  on the submit response is registered before the click. The geometry assertions are unchanged.

### Verdict: REFUTE

One targeted revision. Everything else is sound.

### Change Requests

1. **D5 / task 3.2: make the cleanup contract unambiguous and match ground truth.** As written, D5 can be built two
   ways: "the status of each cleanup call is asserted" or "at least logged with a failing assertion on 429". The
   two give different results:
   - If every cleanup call is asserted 2xx, the green run fails at once. The chart-source `DELETE` is a `409` on
     every run, because the seeded pipeline still references it (`DataSourceDeleteOps.scala:36-38`).
   - If the run fails only on 429, the `409` and the unconditional pipeline/Output leak stay hidden. That is the
     exact invisible-residue problem D5 exists to fix. This change also multiplies seeding by the number of new
     principals (about 4 dashboards, 4 pipelines and 12 sources per run).

   Revise D5 and task 3.2 to say three things:
   - The shared seeding helper returns everything it created, and cleanup deletes all of it in dependency order:
     dashboard, then pipeline (`DELETE /api/pipelines/:id`, which removes its Outputs), then the sources.
   - Every cleanup call is asserted to succeed (2xx).
   - Correct the Context sentence that attributes the leak only to the 429s.

   The task 3.2 mutation (a forced refusal fails the assertion) stays as specified.

### Non-blocking notes

- proposal.md still says "122 `/api` requests" and "six `openStack` page loads". design.md says 125 and 7, which
  match my round-1 count. Align the proposal with the design.
- Design Risks says the duplicate schema fetch is "raised as follow-up triage", but no task raises it. Add it to
  task 5.1's PR notes, or have the orchestrator raise it via ESCALATION follow-up triage, so it is not lost.
- Task 4.1 says "under the same load used for red", but task 2.1 names no load (the guard red needs none). Name the
  load, for example a stated `stress`/`nice` setup or none, so the N/N green rate can be compared.
- The measurer's dashboard needs an owner. D4 implies a seeding-only owner principal but does not name it. Either
  choice fits the budget. State which one, so the per-kind heights table stays comparable with earlier
  `heights-before/after.json` runs.
