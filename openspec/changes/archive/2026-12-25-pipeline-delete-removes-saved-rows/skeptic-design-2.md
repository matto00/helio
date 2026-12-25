## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 20e0bbe360ca8c9fa855b3bf297072a3f6aa7034 (planning artifacts uncommitted). I read the code; I ran no tests and no
database probe in this round. The RLS results below that need a live database are round 1's, not re-run.

### What I verified (with evidence)

- **Delete sites.** `git grep` for raw `DELETE FROM pipelines` in `backend/src/main`, `e2e`, `scripts`: one hit, a comment in V99.
  Slick deletes on a `PipelineTable` query: `PipelineWriteOps.scala:226` and `WorkspaceTeardownRepository.scala:164`, no other.
  All six service-level callers use `PipelineService.delete`, which calls `PipelineRepository.delete` (`PipelineService.scala:148`).
  `PatchSetApplyForward` and `ProposalCreateOps` are now named in design.md.
- **D1/D2 against the code.** Both sites run in one `withUserContext` transaction after the panel lock (and lock (3) in the
  teardown). `node_snapshots_delete` uses `helio_can_access_pipeline` (V94:318), so rows must go before the pipeline, as planned.
  `runGuardAction` (`PipelineRunLifecycleOps.scala:86`) takes the pipeline row `FOR KEY SHARE` first, which conflicts with
  `FOR UPDATE`. No code in `backend/src/main` sets a transaction isolation level on these paths.
- **D3.** `PipelineRunBackfill.scala:176` passes `requireAction` as the transaction's first action, a plain read. Replacing it with
  a locked variant is enough: after the wait, `currentAction` is a new statement, finds no row and yields `PipelineGone`.
- **Race mutations can show leftover rows.** With the real backfill parked in its open transaction and no `FOR KEY SHARE`, the
  delete does not wait and does not see the uncommitted rows, so they stay after both commit. With no `FOR UPDATE`, the run's rows
  commit while the pipeline `DELETE` waits, after the snapshot delete ran. Both end in a non-zero count, as C1 requires.
- **Neighbouring tables.** The foreign keys claimed for V24, V84, V94, V115, V116 and V145 exist with `ON DELETE CASCADE`.
- **Dev tools.** `node_snapshots` has no foreign key, so it cannot trip `sql.cjs`'s table list; the delete point after `OWNERSHIP`
  and before the root delete exists. `sql.cjs` runs at REPEATABLE READ, as the design now says.
- **Scope.** No migration, nothing that deletes rows already left behind (D7 and task 4.4 say so), all five criteria have tasks.
  `openspec validate --strict`: valid, exit 0.

### Stated selection criterion

none stated (D1 lists refused alternatives with a reason each, but names no single criterion)

### Prior change requests

- skeptic-design-1.md #1: "**The "no owner filter" mutation (task 2.4) cannot turn a grantee test red as planned (task 1.1, design D1).**"
  - "`FOR UPDATE` also applies the owner-only `pipelines_update` policy (V39:87; V137's own header says the same). Under the app role a
    grantee locks 0 rows with or without the filter (probe above)." — RESOLVED (design.md Context, fourth and fifth facts)
  - "`PipelineWriteOps.delete` also checks ownership before it reaches the helper, so a test through that method never gets there."
    — RESOLVED (task 1.1: "Also call the helper directly")
  - "Revise the design fact "RLS does not limit a snapshot delete to the owner; the helper must", to say that step 1's lock is
    already owner-only under RLS and the explicit filter is a second layer." — RESOLVED (design.md: "using only the LOCKED ids; the
    explicit owner filter is a second layer")
  - "Plan the proof so it can fail. (a) Call the helper directly as a grantee under the app role, with the mutation "steps 2 and 3
    use the input ids instead of the locked ids": the probe shows that one deletes the rows. (b) For the filter itself, call the
    helper directly on a connection that bypasses RLS with a non-owner id, or drop that mutation and record it as equivalent."
    — RESOLVED (tasks 1.1 and 2.4 contain both (a) and (b))
- skeptic-design-1.md #2: "**The backfill race can go red for the wrong reason (tasks 1.2, 1.3, 2.4).**"
  - "On main, and under the "no `FOR KEY SHARE`" mutation, the backfill takes no pipeline lock, so the expected lock wait never
    happens. `LockRaceSupport.awaitLockWaitOf` then throws "never waited on a lock: the interleave did not form" after 20 s. That is
    red, but it shows no leftover row." — RESOLVED (task 1.2: a missing lock cannot fail the test that way)
  - "State in tasks.md that the driver goes on when the second side either waits or completes, and that each race test's deciding
    assertion is the `node_snapshots` count after both sides finish. The committed red and mutation output must show that count. The
    lock wait may be a separate assertion after it." — RESOLVED (tasks 1.2, 1.3, 2.4 and constraint C1)
- skeptic-design-1.md #3: "**The guard spec (task 2.3) is not shown to fail.**"
  - "One of the two existing sites is `owned.delete` on a `val`, so a text search for `pipelinesTable...delete` or `DELETE FROM
    pipelines` misses it and the guard would pass without guarding." — RESOLVED (design.md Risks, form (b), names `owned.delete`)
  - "State what the guard matches, and add to task 2.4 that it goes red on both forms that exist today (`owned.delete` in
    `PipelineWriteOps`, `pipelinesTable.filter(...).delete` in the teardown) and on a raw SQL `DELETE FROM pipelines`." — RESOLVED
    (design.md Risks lists the forms and the self-test over text; task 2.4 requires all three hits)

### Criterion drift

Unchanged: round 1 recorded "none stated", and none is stated now. The approach (D1 to D4) is the same.

### Verdict: CONFIRM

### Non-blocking notes

- **Guard scanner, base handle.** `owned` is a `val` in `PipelineWriteOps.scala`, but it starts at `pipelinesTable`, which is declared in
  `PipelineRepository.scala:22`. A scanner that finds handles only by a `TableQuery[...PipelineTable]` in the same file misses it.
  Collect handle names over all sources, or treat `pipelinesTable` as a known handle. Match every current spelling:
  `PipelineDraftWrites.scala:67` names its handle `pipelines`. Task 2.4 would expose a miss.
- **`userCleanupCore.cjs` lock order.** Locking the pipelines before the owned tables inverts the app's order (panels, dashboards, then
  pipelines), so it can deadlock with a concurrent app delete by the same throwaway user. The whole cleanup would roll back with an
  error, so nothing is lost silently. Placing the lock and the snapshot delete just before the `pipelines` entry avoids it.
- **`dataset_rows`.** A pipeline can write rows into a dataset. They belong to the dataset and outlive the pipeline by design. Add a
  line to the neighbouring-tables table, since criterion 3 asks about copies of rows. `resource_folder_assignments` (V158),
  `pipeline_schedules` (V62) and `pipeline_auto_run_debounce` (V110) cascade and hold no rows of data; one line is enough.
- In the late-write test for "delete first", pause the delete after its last statement and before its commit. Pausing between steps 1
  and 2 lets step 2 clean up an unguarded backfill's rows, so the "no `FOR KEY SHARE`" mutation would not go red in that order.
