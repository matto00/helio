## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed commit: c657afb91729979d09f59f3b011a109c30df451f (base 33b8fb18a, resolved live).

The code is sound and passes everything I ran. The FAIL is for one false statement in the root-cause evidence (AC 1).

### Phase 1: Spec Review — FAIL
- **AC 1, evidence does not support the sentence that rules out H4 and H5.** design.md, "Confirmed root cause", says
  "Every thread dump shows the request thread RUNNABLE, never BLOCKED or waiting on the database". The raw log
  (`.concertino/scratch/HEL-2251/dump-cpu0.log`) holds 8 dumps. `probe-stats-and-stacks.txt` holds 7: it goes
  1, 2, 3, 4, 5, 6, 8, with no note that 7 is missing.
  - Dump 7 (raw lines 2287-2592, `creating=true`) is the exception. `default-dispatcher-5`, the request thread of
    dumps 1-6, is TIMED_WAITING in `ForkJoinPool.awaitWork`, and every other default-dispatcher thread is parked. The
    request is at the Slick hop.
  - Dump 8, which is included, is `creating=false`: not taken during the create. The excerpt drops that flag.
  - The conclusion itself survives. In dump 7 `AsyncExecutor.default-2` is RUNNABLE inside `URLClassLoader.defineClass`:
    the DB worker is loading classes, not waiting on Postgres or a lock. No dump has a BLOCKED socket-system thread. So
    dump 7 supports the cold-start cause, but it has to be shown and described, not left out.
- AC 2 met: 5/5 red at CPU set `0` with the CI signature; committed red is byte-identical to the runner's log.
- AC 3 met: no hang; the fix is in the spec and its harness. `backend/src/main` has no difference from origin/main.
- AC 4 met: executor 5/5 and 16/16; mine 3/3 under the same reproduction.
- AC 5 met: see my own mutation run below.
- AC 6 met: 149 and 122 lines; no migration.
- CI logs checked: ConverseRequestTimeoutSpec is the first suite header (lines 626 / 620), DraftSaveRaceSpec about 3 s
  later, create timed out at 09:29:00.272 / 16:01:30.334, next model hop 1.39 s / 1.19 s after. Shard derivation agrees.
- C1 met (G1, 4 processors, affinity `0` recorded on the forks). C2 met: the verdict table recomputed from the 16 raw
  rows matches exactly (888/774, 753/632, 57/730, 40/515, 31), as do the ex1 median/max split and 2704-3912 ms.
- Number mismatches with the cited files: "67-139 ms at `0-3`" is 67-138 in `probe-timings.txt` (66-143 with the
  second fork). "2454-3360 ms" for the 16 first-round cold creates is right in the scratch logs, but the committed
  `margins-cpu0.txt` does not show its lower end (it pools all setup POSTs).

**The rescale to 4/6/10 s:** honestly justified. The spec tests an ordering, all three stand-ins and every dependent bound
move together, the setup binding and priming stay, and the slow run (1507 / 1654 ms) is stated as not reproduced, cause
unknown, not proven, in design.md and in the commit message. 16 clean runs are weak evidence against a 1-in-16 event
(about 36% likely by chance), so that wording must stay.

**No committed test goes red if the setup binding is dropped at 4 s:** accepted. It is disclosed, it was red 5/5 at 2 s,
and the doc comments on `newConversation` and `setupBinding` say why it exists. A timing assertion to guard it would be a new flake.

### Phase 2: Code Review — PASS
My own runs at c657afb91:
- Spec alone: 4/4. With DraftSaveRaceSpec, two forks, CPU set `0`: 3 of 3 runs green, 154/154 each.
- Mutation (converse-only `withRequestTimeout` removed; whole-file rewrite that also dropped comments and the then-unused
  response builder): ex1 red, `503 was not equal to 200` with the timeout logged on `/converse`, not the create; ex2 and
  ex3 red; ex4 green. Reverted, `git diff HEAD` empty, spec 4/4 again.
- `check:scala-quality`, `check:openspec`, `check:test-temp-dir-hygiene`, `check:schemas`, `check:spec-structure`,
  `check:no-credential-leak`, `format:check`: all exit 0.
- NOT run: full `sbt testFull`. The harness has one consumer, this spec; test sources compile. CI is the full run.
- `git commit -n` is disclosed with its reason in every commit that used it.

Issues: none blocking.

### Phase 3: UI Review — N/A
No trigger path changed.

### Overall: FAIL

### Change Requests
1. `probe-stats-and-stacks.txt`: add dump 7 verbatim from the raw log (at least the `default-dispatcher-*` and
   `AsyncExecutor.default-2` stacks), and keep each dump's `creating=true/false` flag so dump 8 reads as taken after the create.
2. design.md, "Where the time goes": replace "Every thread dump shows the request thread RUNNABLE..." with what the dumps
   show: 1-6 have the request thread RUNNABLE in class loading / route construction; in 7 the dispatcher is idle and the
   Slick worker is RUNNABLE loading a class; 8 is after the create; none shows a BLOCKED thread or a Postgres wait.
   Keep the H4/H5 conclusion only as strong as that sample supports.
3. design.md: correct "67-139 ms" to 67-138, and give 2454-3360 a committed source (add the 16 values to `margins-cpu0.txt`).

No code change is requested.

### Non-blocking Suggestions
- `ConverseRequestTimeoutSpec.scala` class doc: "a starved CI core's own request handling leaves at least half of each window
  unused" was measured on this desktop pinned to one CPU, not on CI. Say "one shared desktop core".
