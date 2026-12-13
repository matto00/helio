## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed HEAD db6bf22f6cbcc7a12009e7c09642e990a82f7b97. The change dir is untracked, so I read the artifacts from disk.
Spawn-cwd guard: READY. I read the lane constraints in full.

### What I verified (with evidence)

- **Diagnosis, re-checked fresh on the failure-1 artifact.** `trace1/2-trace.network`: the record for
  `POST /api/panels/9ba6c8b5-.../submit` carries `"status":429`. The file holds 6 `"status":429` entries in total.
  `ci-150819314394.txt:2145` shows `Received string: ""` for the status-region assertion. This matches rounds 1 and 2.
- **Round-2 Change Request 1 (cleanup contract) is addressed.**
  - D5 now reads one way only. The seeding helper returns everything it created. Cleanup deletes the dashboard, then
    the pipeline, then the sources. Every cleanup call is asserted 2xx.
  - Task 3.2 matches D5 and keeps the mutation check.
  - The Context paragraph now says the 409 and the pipeline leak happen on every run, whatever the rate limit does.
- **D5's delete order works against the backend.**
  - `DELETE /api/pipelines/:id` exists (`PipelineRoutes.scala:130`, `runNoContent`, owner-only, `PipelineService.scala:140`).
  - `outputs.pipeline_id` is `ON DELETE CASCADE` (`V94__outputs_model.sql:208`). Steps, runs and roots cascade the
    same way (V23, V24, V98).
  - So once the dashboard (with its form and output panels) and then the pipeline are gone, no reference remains for
    `DataSourceDeleteOps.delete`'s `findReferences` precheck (lines 31-42). All three source deletes can therefore
    return 2xx, and asserting 2xx on every cleanup call is achievable.
- **Round-2 non-blocking notes are all taken up.**
  - The proposal now says 125 requests and 7 loads, matching the design.
  - The duplicate schema fetch is now part of task 5.1's PR notes.
  - Task 4.1 names its load: none, plus one run under a named, `nice`d CPU load that is stopped by exact PID.
  - D4 names the measurer's dashboard owner: a seeding-only owner that drives no page, which keeps the heights table
    comparable.
- **Round-1 requirements still hold.** D4 and constraint C2 make the guard per principal, attached before seeding and
  kept through cleanup. D4 makes the live-region principal own its dashboard and form. D2 and C1 take the red from the
  unmodified layout's natural traffic. Task 5.1 covers AC4.
- **Budget arithmetic for the planned layout (my count, from the current spec).** Seeding is about 15 calls (3 sources,
  pipeline, output, run, dashboard, 7 panels, grant), and a load is about 17 requests:
  - Each theme gap principal: about 15 + 3 × 17 + 5 cleanup ≈ 71.
  - Live-region principal: about 15 + 17 + 1 submit + 5 ≈ 38. The route-fulfilled submit is uncharged.
  - Measurer: about 51 + 1.
  - Seeding-only owner: about 20.

  Every principal is under `MAX_WINDOW_TARGET` = 90 (`apiRequestCounter.ts:12`). `attachContextApiCounter`
  (line 135) and `markFulfilled` exist as the design assumes. Registration is recorded as uncharged (line 117).
- **No test relaxation.** D6 rules out timeout increases. The rate limit is not touched. The plan adds strictness: a
  2xx assertion on the submit, registered before the click; per-principal zero-429 guards; and asserted cleanup.
- **Placeholders and contradictions.** I found no TODO or TBD. The proposal, design and tasks agree. The scope matches
  the ACs and goes no further. No contract or schema change is needed (`skip_specs` applies to a test-only change).

### Verdict: CONFIRM

### Non-blocking notes

- D3 says to re-check product behaviour "on the local red". The guard red is a count over the target (90), not
  necessarily a 429 on the submit, so a local run may never produce a refused submit to inspect. If no natural local
  run 429s the submit, do the D3 re-check on the supplementary induced burn instead, and say which one was used. That
  run also shows AC1's empty status region locally, not only in the CI trace.
- Assert the guard so a failure is reported against the run, for example in afterAll or a final step. Its message
  should name each principal with its `line()` / `describe()` output, so the red `.txt` shows which principal went
  over budget.
- Failures 2-4 are still unverified by anyone, and task 1.1 correctly makes them a stop-the-work probe. Keep that
  ordering: no fix until `probe-ci.txt` names all four.
