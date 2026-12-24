## Context

- Failing example: `ConverseRequestTimeoutSpec` (`backend/src/test/scala/com/helio/api/routes/assistant/`, 128 lines,
  HEL-2038) "a converse turn longer than Pekko's default request-timeout but inside the converse timeout should answer
  200 with the reply". It is the spec's FIRST example. Its first HTTP call after `bindApi` is
  `ConverseSocketHarness.newConversation` (`POST /api/assistant-conversations`, body `{}`), which `.json`-parses the
  reply with no status check. Both CI failures log `Request timeout encountered for request [POST
  /api/assistant-conversations Strict(2 bytes)]` right before the failure: the create, not the 4 s converse turn, ran
  past the spec's `pekko.http.server.request-timeout = 2s` (`serverConfigOverrides`).
- CI backend shape (`.github/workflows/ci.yml` ~L428-437, `backend/build.sbt` ~L109-240): 4 shard legs,
  `HELIO_TEST_SHARD_INDEX`, `HEL924_TEST_GROUP_COUNT=4`, `HEL924_TEST_GROUP_CONCURRENCY=2`. Each leg selects its suites
  by `backend/project/test-suite-weights.tsv` (`TestShards.select` / `groupWithinShard`), forks 4 JVM groups, runs 2
  groups at a time; `Test / testForkedParallel := false`, so suites inside one group run sequentially.
- What the saved CI logs show (read 2026-12-23, both failing runs, same picture):
  - `ConverseRequestTimeoutSpec:` is the first suite header of the run (log lines 626 / 620) and no other suite ran
    before it: it is the FIRST suite of a freshly forked JVM. `DraftSaveRaceSpec` starts about 3 s later in the other
    fork of the pair and is the only thing running beside it.
  - Each suite starts its OWN embedded Postgres; the suites share neither a JVM nor a database server, only the runner's
    4 vCPUs.
  - The same request then succeeds in the same JVM: the second example's create plus its converse reach the model hop
    1.2 to 1.4 s after the timeout. The server was slow once, on its first request, not stuck.

## Goals / Non-Goals

**Goals:** a probe-confirmed cause for the >2 s create; a local red in CI's shape (or evidence why not); a fix at
the cause; repeated greens; a mutation proving the example still guards the converse-only timeout raise.

**Non-Goals:** raising the spec's scaled-down default on its own, in place of a fix at the cause (Decision 3's third
remedy does rescale all three stand-ins, with the setup binding and priming kept); production changes (escalate first);
CI shard weights; other lanes' files (FeatureFlagSheetsRoutesSpec / PR #1569, HEL-2234, HEL-568 sources package,
HEL-2249).

## Decisions

1. **Locate the time before touching anything.** Candidate causes and the probe that decides each:
   - H1 (leading, from the CI logs) cold first request: class loading, JIT, first Slick/Hikari use and route-tree
     evaluation in a JVM that has served no request, on few CPUs. Probe: `callApi`'s `elapsedMs` for the first and
     second create, in a fresh JVM (this spec alone), at several CPU allowances (Decision 2). Predictions that can fail:
     the first create is many times the second; its time grows as CPUs shrink; and it drops to the second create's level
     when an unmeasured request has run first in the same JVM, with CPUs held constant. Try two different unmeasured
     requests: another create, and `GET /api/assistant-conversations`, which separates generic JVM/Pekko/Slick cold start
     from the create's own path.
     In the same runs also time the failing example's own converse: its overhead (elapsed minus the 4 s model delay) and
     its time to the `withRequestTimeout` raise (`AssistantConversationRoutes.scala:300`; the tier guard and default-model
     lookup before it still run under the 2 s default). A temporary log line, never committed, is enough for the latter.
     To say where the time goes, take a few thread dumps (`jcmd <pid> Thread.print`, exact PID) or a
     `-Xlog:class+load`/JFR record during the first create.
   - H2 CPU contention from the concurrent fork: the same measurement with `DraftSaveRaceSpec` in a second fork beside
     it, against alone, at the same CPU allowance. H1 and H2 can both contribute; report the numbers for each.
   - H3 state leaked by an earlier suite in the same JVM (the driver's FeatureFlagSheetsRoutesSpec lead): the logs show
     no earlier suite. Confirm by deriving the group order from TestShards; no bisect unless that contradicts the logs.
   - H4 a DB wait: the spec's embedded Postgres serves only this suite, so there is no foreign lock holder. Rule in or
     out from the thread dumps taken for H1.
   - H5 a production path that can block (blocking call on a dispatcher, unbounded wait): if the dumps show one, STOP
     and escalate. A cold first request is not H5: production's request-timeout is 20 s.
2. **Reproduction within the desktop's caps.** CI has 4 vCPUs shared by 2 forks; this desktop has 12 faster threads, so
   the unmodified run will probably pass. Reproduce the starvation by REMOVING CPU, not by adding load: run sbt (and so
   its forks) under `taskset -c` with a small CPU set, with CI's group settings (`HEL924_TEST_GROUP_CONCURRENCY=2`, the
   two suites placed in different forks), stepping the set down until the create passes 2 s, and record the time at each
   step. `taskset` restricts and never exceeds the lane's cap. `nice -n 19 sbt -J-Xmx3g`, `HELIO_TEST_JVM_XMX=2g`, at
   most 2 forks. Rules for every step:
   - Only CPU time may vary. A smaller affinity also makes the JVM pick another GC (SerialGC at 1 CPU), fewer compiler
     threads and smaller default pools, so pin the JVMs to CI's shape with
     `JDK_JAVA_OPTIONS=-XX:ActiveProcessorCount=4` on the command line (inherited by the forks; no build edit). Confirm it
     in the fork (`jcmd <pid> VM.flags`: G1, processor count 4). A step where the shape differs decides nothing.
   - Name exact CPU ids. CPUs 0 and 6 are two threads of one core. Suggested steps: `0-3`, `0,1`, `0,6`, `0`.
   - Confirm the affinity reached the forked test JVM (`taskset -cp <fork pid>`), and use the in-process form from
     MISTAKES.md: `nice -n 19 sbt -J-Xmx3g -batch -Dsbt.server.autostart=false "testOnly ..."`.
   - Compile before restricting. Run each step at least 3 times; record every value and the load average beside it.
   The red has to be the CI failure (Pekko's timeout on the create), and the report states plainly that
   the CPU set, not CI's hardware, made it red. The suites use embedded Postgres; the lane DB is not involved.
3. **Fix at the cause, in the narrowest place.** If H1/H2 are confirmed, the defect is that the spec's SETUP request
   runs under a budget meant only for the requests it measures. Preferred fix: setup calls (`newConversation`) go
   through a second binding of the same route whose `ServerSettings` request-timeout is 20 s, production's value
   (client `Await`s on setup calls must be longer than that; unbound in `afterAll`), so no setup call can be cut at 2 s;
   the measured calls stay on the 2 s binding. That removes the race for the setup calls. It does not by itself settle the
   calls that stay on the 2 s binding.
   **Margin rule for those** (the failing example's own converse first of all, then the other examples' converses,
   `awaitLanded`'s GETs and the 8000 / 3500 ms upper bounds): at the CPU set that turned the create red, the worst
   observed overhead must leave at least half of the call's allowance (1 s of the 2 s between the 4 s model delay and the
   6 s converse timeout; 1 s of the 2 s default for a call or a pre-raise prefix under it). `awaitLanded` is setup-like
   polling, so it moves to the setup binding outright. If a margin is thinner, the allowed remedies are, in order: prime
   that path once in `beforeAll` through the setup binding (a 0 s model reply), then re-measure; and only if that is still
   short, change the 4 s / 6 s spacing with the numbers cited, keeping `2 s default < model delay < converse timeout`.
   **Third remedy, added after execution measured the first two short: rescale all three stand-ins together, from
   2 s / 4 s / 6 s to 4 s / 6 s / 10 s** (Pekko default / ex1 model delay / converse timeout). It was first rejected as
   "raising what the spec measures"; the measurement changes that. The spec measures an ordering (default < model delay <
   converse timeout, the raise on converse only), not the number 2; production's values are 20 s and 270 s and the
   scaled ones were picked without a cost in mind. The cost is now measured: with setup moved off and the path primed,
   ex1 needed up to 1507 ms before the raise and 1654 ms of overhead at CPU set `0`. In 15 of 16 runs that was at most
   704 and 822 ms (how an ordinary run divides was measured after the rescale, below). In the one slow run, 1507 of the 1654 ms fell before the
   raise and its split is UNKNOWN: that run had no server-side log. The re-measurement below exists to settle it.
   Both allowances become 4 s, so both worst cases leave more than half. Spacing alone cannot do
   this, because the part before the raise runs under the default. This does not stand in for the fix: the cold create
   (up to 3381 ms) would still use most of a 4 s budget, so the setup binding and priming stay.
   The dependent values move with it, each keeping its old relation: the two "outlasts the converse timeout" model
   delays 8 s to 12 s; ex2's elapsed bounds 5500-8000 ms to 9500-12000 ms; ex4's `/ask` model delay 4 s to 8 s and its
   bounds 1500-3500 ms to 3500-5500 ms. The spec gets about 12 s longer.
   The margins are then re-measured (same rules, 16 runs), and EVERY run logs, for each measured converse, client send,
   server receipt, end of the tier guard and model lookup, the raise, GC pauses and the JVM's process CPU time (temporary
   probes, never committed). The outcome decides:
   - a slow run (over 1000 ms before the raise) recurs and its split shows CPU starvation, class loading or GC: write the
     split here; the raise is justified by it if the margin rule holds;
   - one recurs and its split points at a wait or a lock instead: that is H5, STOP and escalate;
   - none recurs and the margin rule holds: accept, and write "not reproduced, cause unknown, not proven": the 4 s
     rests on the ordinary measured cost plus that one unexplained reading (1507 and 1654 of 4000 ms);
   - any margin is short even after the rescale: STOP and escalate. No further widening.
   Rejected: accepting the 1-in-16 thin margin because CPU set `0` is harsher than CI (CI's own create also passed 2 s,
   so CI is not far from it); raising the default without the setup binding (the race stays);
   warm-up-and-retry on the 2 s binding (still a race, only a smaller one). If the probe picks H3 or something else, the
   fix goes there instead and this decision is rewritten.
   Every example gets a stated verdict (measured worst case against its allowance) in this file.
   `newConversation` and `awaitLanded` also fail with the status and body when the reply is not 200, so a future timeout
   reads as one.
4. **Mutation.** With the converse-only request-timeout raise removed from production wiring (locally, uncommitted),
   "answer 200 with the reply" must go red, and for that reason (a 503 on the converse, not on the create). The run's
   raw output is committed as evidence. A second mutation shows the setup binding is what helps, in two parts:
   - at the original 2 s scale (commit a239364d3), setup sent back to the measured binding is red 5 of 5, like the
     original red. That evidence stays, labelled with its commit and scale;
   - at the final 4 s scale the same mutation stays GREEN: the 16 cold creates measured at CPU set `0` took 2454-3360 ms.
     It is judged by the margin rule instead: the cold create then uses more than half of the 4 s default, which the rule
     forbids. Say plainly that the suite would not go red on it here.

## Confirmed root cause (execution, 2026-12-23)

**Cause:** the spec's first request, a setup `POST /api/assistant-conversations`, is served cold under the scaled-down
2 s request-timeout, by a forked JVM that gets only part of a CPU because the second fork is running beside it (H1 and
H2 together). Test-side only: no hang, no lock, no DB wait, no production change.

**CI log check (1.1, 1.2).** Both failing runs: `ConverseRequestTimeoutSpec:` is the first suite header,
`DraftSaveRaceSpec:` follows about 3 s later. TestShards (shard 1 of 4, 4 groups, 339 of 1348 suites) puts each at
position 0 of its own group (groups 3 and 2), so no earlier suite ran in that JVM (H3 ruled out). The bind itself is not
logged; the create started about 2 s before the timeout line.

**Timings (1.3, 1.4)**, `probe-timings.txt`. Shape in every fork: G1, 4 processors, `CICompilerCount` 3, 2 g heap,
affinity as named (C1). Temporary probes, request-timeout raised to 60 s so nothing was cut; all reverted.
First create / first converse overhead (elapsed minus the 4 s model delay) / time to the raise, ms, 3 runs each:

| CPU set | this spec alone | with `DraftSaveRaceSpec` in a second fork |
| ------- | --------------- | ----------------------------------------- |
| `0-3`   | 743-860 / 315-379 / 81-90      | 864-969 / 322-429 / 81-124       |
| `0,1`   | 961-1013 / 390-421 / 96-112    | 1320-1476 / 574-762 / 154-279    |
| `0,6`   | 899-1001 / 348-365 / 90-108    | 1545-1902 / 532-880 / 175-208    |
| `0`     | 987-1190 / 392-471 / 126-139   | **2304-3381** / 1540-1866 / 425-664 |

Later creates in the same JVM are a small fraction of the first (e.g. 67-138 ms at `0-3`, this spec alone). At `0` with contention, an
unmeasured request first brings the first measured create down: after `GET /api/assistant-conversations` 532-860 ms,
after another create 543-877 ms (from 2304-3381 ms cold). The GET alone does it, so this is generic cold start, not the
create's own path. It does NOT bring the converse path down (overhead still 1343-2043 ms).

**Where the time goes** (`probe-stats-and-stacks.txt`, two runs separate from the timing runs). Run A, first create at
`0` with contention: 2.9 s wall, 1.33 s of process CPU, 1714 classes loaded, against +1 class and 0.17 s CPU for the
second create. Run B took 8 thread dumps, 400 ms apart, 7 of them during the create:

- Dumps 1-6: the request's dispatcher thread is RUNNABLE, loading classes or constructing the route classes and their
  spray formats. The database workers are idle.
- Dump 7: every default-dispatcher thread is parked, and the only running work is a database worker
  (`AsyncExecutor.default-2`), RUNNABLE while loading a class from a jar. The 14 captured frames do not show which query
  asked for it.
- Dump 8 was taken after the create returned (`creating=false`).

No dump holds a BLOCKED thread or a thread in a socket read or Postgres driver frame. So H4 (a database wait) and H5 (a
blocking production call) are ruled out as far as 7 samples of one run can: a wait shorter than the sampling interval
would not show, and Postgres's own processes were not sampled. The create also returned, so nothing was unbounded. (The
first committed excerpt left dump 7 out without saying so; `omission-check.txt` records the comparison of every excerpt
with its raw log.)

`ApiRoutesTree` builds that tree inside the authentication directive, so on every request; cold, that includes all the
class loading. It is bounded CPU work under a 20 s production timeout, not a hang. (How much of a WARM request it costs
was not measured; noted for triage, not changed here.)

**Red (2.1):** unmodified code, the two suites in CI's two forks, CPU set `0`: 5 of 5 runs red with the CI failure
(`red-cpu0-run1.txt`, `red-cpu0-ratio.txt`). The CPU set, not CI's hardware, made it red. CI's vCPUs are slower than
this desktop's cores, which is consistent with the same spec failing there on 4 of them; that last step is inference.

## Fix and margin verdicts (execution)

Raw logs named below without a path are in this directory; `*-run1.txt` logs of green and setup-mutation runs are in
`/home/matt/Development/helio/.concertino/runs/HEL-2251/evidence/`.

**Fix:** `newConversation` and `awaitLanded` go through a second binding of the same route with a 20 s request-timeout,
and `beforeAll` primes the converse path once through it (0 s model reply). Priming is Decision 3's first remedy,
needed on the numbers above: at CPU set `0` the first converse's overhead was 1343-2043 ms after another request had
run, against a 1 s limit. A setup reply that is not the expected status now fails with the status and body (201 for the
create, 200 for the GET and the priming converse; the plan said "not 200", but the create answers 201).

**First round, at 2 s / 4 s / 6 s (commit a239364d3).** 16 runs at CPU set `0` (`margins-cpu0.txt`): ex1 left less than
half of its allowance in 1 of 16 (1654 ms overhead and 1507 ms to the raise, of 2000 each; the other 15 at most 822 and
704). That run has no server-side log, so where its time went is unknown. This led to Decision 3's third remedy.

**Verdicts at 4 s / 6 s / 10 s (final code)**, CPU set `0`, two forks, 16 runs (`split-cpu0-rescaled.txt`).
"Overhead" is client elapsed minus the model delay or the timeout that answers; "to raise" is client send to
`withRequestTimeout`. Pekko counts its timeouts from server receipt, so the client figures are upper bounds. The
temporary probes' own cost is inside every figure.

| Request (scaled-default binding) | Worst overhead / allowance | Worst to raise / 4 s | Verdict |
| --- | --- | --- | --- |
| ex1 converse, 6 s model, 10 s timeout | 888 / 4000 | 774 | met |
| ex2 quick converse, 0 s model | 753 / 10000 | 632 | met |
| ex2 slow converse, 12000 ms bound (2 s allowance) | 57 / 2000 | 730 | met |
| ex3 slow converse | 40 / no elapsed bound | 515 | met |
| ex4 `/ask`, 5500 ms bound (1.5 s allowance) | 31 / 1500 | n/a | met |

**Outcome rule applied: no slow run recurred** (none of 16 passed 1000 ms before the raise; the maximum was 774) **and the
margin rule holds: accepted. The slow run was not reproduced, its cause is unknown, and the 4 s is not proven.** It rests
on the ordinary measured cost plus that one unexplained reading (1507 and 1654, both under half of 4000).

Not in that table: the priming converse took at most 2272 ms of its 10000, a setup GET at most 571 ms of 20000. One
pilot run with a costlier probe is not among the 16 (its cold create read 4193 ms on the 20 s binding); nor is one first
pilot at `0-3` for the timing table above.

**Where an ordinary ex1 run's time before the raise goes** (median / max, ms). Nearly all of it is between server receipt
and the end of the tier guard: wall 416 / 692, of which the JVM was on a CPU 141 / 285, GC 0 / 106, Postgres on a CPU
7 / 26. The JVM's threads together spent 554 / 1391 ms queued for a CPU (a sum over threads, so it can exceed wall) and
the Postgres processes 41 / 145. After the guard: model lookup 36 / 118, to the raise 5 / 15. So an ordinary run shows no
database wait; it shows a JVM queued for the one CPU it shares. The other fork's CPU use was not measured. This says
nothing about the unexplained slow run.

**The setup binding.** Setup sent back to the scaled-default binding at the 4 s scale stays green, 5 of 5, as planned
(`green-and-mutation-ratios-4s.txt`), so **no committed test turns red if a later edit drops the setup binding here**.
By the margin rule it fails: the cold create took 2583-3159 ms in those runs, and 2704-3912 ms in the 16 instrumented
runs, all over half of the 4 s default (the worst 88 ms short of it). At the 2 s scale the same mutation was red 5 of 5
(commit a239364d3, `green-and-mutation-ratios.txt`, evidence `mutation-setup-2s-run1.txt`).

**Results on the final code.** Fixed spec under the red reproduction: 5 of 5 green (evidence `green4s-cpu0-run1.txt`,
ratio in `green-and-mutation-ratios-4s.txt`); the 16 instrumented runs were also green. Converse-only raise removed: ex1
red with a 503 on the converse, not on the create; ex2 and ex3 red too, ex4 green (`mutation4s-raise-removed.txt`; the
2 s-scale run is `mutation-raise-removed.txt`). Priming and setup calls stay on the 20 s binding. The spec is about 12 s
longer; its entry in `test-suite-weights.tsv` is left to the next regeneration.

**For triage, not changed here:** `ApiRoutesTree` constructs the route classes and their JSON formats inside the
authentication directive, so on every request.

## Risks / Trade-offs

- A desktop may not reproduce a CI-runner timing defect. Mitigation: the CPU-set sweep gives a curve, not one lucky
  red; state its limits. PR CI's own backend (1) leg is the first real measurement.
- The setup binding warms the JVM before the measured calls. That is acceptable: the spec measures which timeout
  applies to which route, not cold-start latency. The measured cold-start number is recorded here so it is not hidden.

## Planner Notes

- Self-approved: `skip_specs: true` (test-only). A production defect would change scope and is escalated, not built.
- The ticket title names `DraftSaveRaceSpec`; corrected in ticket.md with the CI "Failed tests:" evidence.
- `premise-validation.md` says both suites ran on threads of one JVM. That is wrong: `testForkedParallel` is false and
  the two suites are in different forks.
