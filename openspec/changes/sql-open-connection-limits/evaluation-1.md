## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed at `79c78f90095c66ef619fd643af4f3a101a3abb18` against `d398d6561` (origin/main, resolved live).
My own runs are in `.concertino/runs/HEL-2264/evidence/eval1/` in the main checkout.

### Phase 1: Spec Review — PASS
Issues: none

- AC1: every step in design D3 is wrapped; the limit closes the raw sockets, then aborts. An expired step cannot be reused: a failed
  setup poisons the connection, an expired return reset is not given back, an expired borrow reset is replaced. I found no step on an open
  source connection that is left without a limit (all pool closes go through `SqlDriverCall.close`).
- AC2: the close step runs after FINISHED, and `cleanup` keeps the outcome. AC3: `readyToBorrow` returns false on an expiry.
- AC4: `SqlConnectionProbe` uses one deadline for connect, query and cleanup. AC5: `SqlRowReader.read` is outside every step.
- C1: the diff in the egress code changes only which holder receives a socket; the address loop, port check, predicate and refusals are
  unchanged, and no existing spec file is edited (only the fixture `FakeMysqlServer` gains a defaulted option).
- C2, C3: no step around the query; no socket or driver timeout is added, and the probe's query timeout is removed.
- C4: the step body runs on the calling thread, so the claim is settled only after the driver returned.
- C5 to C8: nothing found against them. The P6 local line is not in the diff.

### Phase 2: Code Review — PASS
Issues: none blocking

| Check | Result |
| --- | --- |
| Five new specs, my run (`new.txt`) | 35 of 35 passed, 51.5 s of test run (53 s elapsed) |
| Existing SQL and guard specs plus the wire spec, my run (`existing.txt`) | 43 suites, 945 passed, 0 failed, 2 canceled (gated) |
| After my mutations were undone (`reverted.txt`, with `SqlConnectorSpec`) | 33 of 33 passed |
| Executor's seven shards, files read, not run again | 1450 suites, 15612 passed, 0 failed, 26 canceled, all `exit=0`, run after the last code commit |
| Scala quality, temp dir hygiene, openspec, spec structure, `openspec validate --strict` | pass |

`red-run/red.txt`: 15 of 15 failed. All 23 saved mutation diffs match their names, and the failed counts match the index.

Mutations I applied (all undone, tree clean):

| Mutation | Result |
| --- | --- |
| m1: the query moved inside the setup step | red, 3 of 5 |
| m2: `kill` without the raw close | red, 2 of 9 |
| m3 (new): borrow reset at the full step limit instead of half | red, 1 of 16 |
| m4 (new): borrow reset not capped by what the opening deadline has left | **survived**, 39 of 39 passed |

### Phase 3: UI Review — N/A
No trigger path changed (no `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**`).

### Overall: PASS

### Non-blocking Suggestions
1. m4 above: `min deadline.leftNanos.nanos` in `SqlPooledAccess.scala:62` is correct but no spec covers it. Without it, a slow host lookup
   followed by a silent idle connection would run past the limit for opening. A case with a lookup that uses most of the
   limit, then `silenceOpen()` and `silenceNew()`, would cover it.
2. `SqlConnectionProbe.scala:27`: `left` can be below zero, so a connection test that ran out of time also logs, for example,
   "SQL cleanup step stopped at its limit (-1879190 nanoseconds)" (seen in `new.txt`). Clamp it at zero, or log the total limit.
3. `connectors/README.md:112`: the `sql` file list does not name `SqlOpenConnection`.
4. `FakeMysqlServer.scala`: missing space in `login.isDefined &&(sql.endsWith`.
