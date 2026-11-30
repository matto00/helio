## Standing Constraints

- [C1] Scope is the dashboard grant predicate, the race harness and D1-D6 only; D7/D8/D9 are HEL-1898 (out of scope, referenced in the PR, never re-raised).
- [C2] D1 panel PATCH may collapse into one transaction (race-only change, owner-approved); any non-race behaviour change is escalated with options before it is built.
- [C3] For every covered path that takes a lock (D3–D6), lock placement is proven by a NOWAIT lock probe in its race tests (SQLSTATE 55P03), never by review alone; racers always run on the superuser connection, never the write's pool.

## 1. GUARDs first (green on main, before any production change)

- [x] 1.1 Pin today's admission answers for D1–D6 through the real routes: for an editor whose grant was revoked first or downgraded to viewer first, on a private and on a public dashboard, record the status and body; also cover an owner happy path and an unchanged-editor happy path per route. Verify: the new GUARD tests are green on unmodified main.
- [x] 1.2 Write the D1 single-transaction equivalence GUARDs from design D-5 (valid title + invalid config; three-field happy path). Verify: green on main, with the observed title outcome recorded. If main commits the title before the 400, STOP and escalate (C2).

## 2. Harness and red race tests

- [x] 2.1 Add the `DashboardWriteGuard` trait, `DashboardWriteSite`, a no-op `Enforced` stub (returns `()`), and the constructor parameters (default `Enforced`) on `PanelRepository` and `DashboardRepository`. Place the guard CALLS at the D-3 positions for D1–D6, including D1's single transaction; behind the no-op stub they change no behaviour. Add test-support `RaceDashboardGuard` (arm with an optional NOWAIT lock probe, `fired` flag, racers on `superDb`). Verify: `sbt compile` and `Test/compile` pass, and the D-5/1.1 GUARDs are still green.
- [x] 2.2 Write the red race tests per design D-6: revoke and downgrade for D1–D6, the D1 three-field test, and the patch-set inheritance spec. Each asserts the racer fired and that nothing was written. Also write the public-dashboard revoke race tests (D1–D4) and the lock probes (D3–D6). Verify: run them; every race test is red because the racer FIRED and the write still landed (the bug-shaped red; the probes already pass); no test is red from a compile or fixture error. Commit the red output as `.concertino/runs/HEL-1889/evidence/red-run.txt` (and in the worktree as .txt) BEFORE task 3.

## 3. Implementation

- [x] 3.1 Add `DashboardWriteAccess` (D-1) and the `DashboardWriteAccessRevoked` exception; point `DashboardWriteGuard.Enforced` at it. Verify: compile.
- [x] 3.2 Remove repository methods left with zero callers by the D1 `applyPatch` move (2.1). Verify: grep shows no caller, and compile passes.
- [x] 3.3 Confirm each guard's position against design D-3 (after the lock, before the first write). Verify: the lock probes pass for D3–D6.
- [x] 3.4 Map `DashboardWriteAccessRevoked` (including `NoAccessPublic`) in `PanelService` / `PanelLifecycleWrites` / `PanelBatchWrites` (before its catch-all recover) / `DashboardContentsService`, exactly as in design D-4. Verify: every race test, public ones included, is green with the exact `ServiceError`, and the GUARD route bodies are unchanged.
- [x] 3.5 Pass `DashboardWriteGuard.Enforced` explicitly at the production construction in `Main.scala` (lines ~131-132). Verify: grep for `new PanelRepository(`/`new DashboardRepository(` under `backend/src/main` shows only Main.scala, with the explicit argument; every other construction (tests) uses the default.

## 4. Mutations and full runs

- [x] 4.1 Run mutations M1–M6 (design D-6), one at a time, each reverted after use. Verify: the stated tests go red. Record each as `.concertino/runs/HEL-1889/evidence/mutations/M<n>.txt`.
- [x] 4.2 Run the full spec files listed in design D-6, including `ExistenceNotLeakedRoutesSpec`, in shards that finish under the Bash timeout, on the lane DB. Verify: all green. Save the transcripts to evidence.
- [x] 4.3 Record the patch-set refusal outcomes (`.concertino/runs/HEL-1889/evidence/patchset-refusal-outcomes.txt`). Verify: the file states what apply/rollback/undo return under a mid-request revoke.
