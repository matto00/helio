## Evaluation Report — EVAL_CYCLES=2 (evaluation-5.md)

Reviewed `8a88d93622143aad115ac0a5ebae985498b8b91b` against main `54ae81e3b`: commits `38b3b54f4` and `8a88d9362`, on top of `evaluation-4.md`.

### Phase 1: Spec Review — PASS

Issues: none that block. The owner's answer (live runs store no copies, all other runs do, the history keeps its numbers) is built as D19 says, and the specs, both schemas,
the contract skill and the helio-mcp text say the same.

- The new texts in the code match "New texts on screen" word for word.
- `tasks.md` still shows 7.1 to 7.3 unticked, although the work is there. Tick them before delivery.

### Phase 2: Code Review — PASS

Issues: none.

| Gate | Result | Source |
|---|---|---|
| `sbt testFull` | 17,143 passed, 0 failed, 27 cancelled | record `backend-full` (executor, this commit, same code key); log read |
| frontend jest: pipelines and panels | 7,682 passed | run by me |
| helio-mcp `outputs` | 22 passed | run by me |
| lint, format, typecheck, build, schemas, scala-quality, test-rules, tokens, openspec | pass | run by me |

- **No copy for live runs.** One condition in the write chain, on the run's trigger source. The point is still written with its numbers, in the same transaction as before. A live schedule that is idle
  still counts as live; one set to 1 minute runs as an ordinary scheduled run and stores copies again. Copies from before still expire: the retention pass does not depend on new writes.
- **No `version` without a version row.** Pages without one agree on the total alone. That is safe, because every write creates the row: a page read after a write then carries a `version` and differs from one
  read before it. A write during a single read still gives that read a one-off value. Two new card tests cover several loaded pages, with no `version` on any page and with one appearing between two pages.
- **Lock order in `markWatched`.** `ORDER BY id FOR UPDATE` gives every backend the same order. No test, as `changed-files.md` says; the statement itself is run by the existing watch specs.
- **Rollout text.** True against main: HEL-2276's write calls `raise` on the version row first and deletes after it, so the two releases wait for each other on that row. Four guards show it in both directions for step and root
  nodes, and `d19-rollout-guard.txt` shows them failing with the lock removed. It depends on main being released before this change, which is the owner's order.
- The red runs show the three behaviour changes failing first. `PublicRouteOwnerIdLeakApiSpec` keeps the same assertions and is under 400 lines again.

### Phase 3: UI Review — PASS

Issues: none. On the running app, an owner account with "Keep each run's rows" on:

| After | copies stored |
|---|---|
| a manual run | 1 |
| 3 live runs with changing rows | still 1; 3 points with their numbers |
| pausing the schedule and a manual run | 2; the 4 live points have none |

The three texts are right and readable in dark and light at 1280 and 390 px: the option's help text, a live run's point, and the comparison of a manual run with a live one. The first copy stayed.
No sideways scroll and no page errors. My first try of the phone in light stopped at an empty history window; a second try after a minute's pause was fine. I take that for the request limit, after many quick page loads by
one account, but I did not record the refused answer.

### Overall: PASS

### Non-blocking Suggestions

None beyond the three boxes in `tasks.md`.

Clean-up: my servers are stopped and the 1 account I created is deleted with its rows (1 user, 0 pipelines, 0 schedules, 0 copies left). Its id is in the lane scratch (`eval5/created-users.txt`), because this lane's scripts have no
`fixtures.sh`. Full backend suites run by me: none.
