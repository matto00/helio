# HEL-2004: SourceRowsDeadlockSpec flakes in CI

## Description

Owner ruling 2026-12-06: file it.

On PR matto00/helio#1394 (HEL-1863), CI job backend (3) failed once, then passed when re-run. The failing job was
146327100179 in run 47726880623. The failure:

```
SourceRowsDeadlockSpec:
Readers whose combined growth passes the capacity
- should stall on the round-1 design (a waiting grow), finishing only after the wait bound: the red the new design removes *** FAILED ***
  results=Vector(true, true, true, true) ms=2: 0 was not greater than or equal to 1 (SourceRowsDeadlockSpec.scala:50)
```

The spec came in with HEL-1987, and HEL-1863's diff touches nothing it exercises. The assertion relies on wall-clock
timing: it expects the round-1 design to stall until the wait bound, but on a CI runner the readers finished in about
2 ms. (Driver brief: the same case also failed on PR #1395, HEL-1996, e.g. job 146347867354. Verified by the
orchestrator with `gh api`: it also failed on MAIN at 249b43f64, run 47738079856, job backend (3) 146362716059, with
`results=Vector(true, true, true, true) ms=15`, so the failure is not only sub-millisecond timing: the probe must
explain an all-`true` outcome at 15 ms as well.)

## Acceptance criteria

- [ ] The spec is deterministic. It drives the stall with a controlled clock or an explicit latch or barrier, not
  elapsed milliseconds, so it cannot pass or fail on runner speed.
- [ ] It still fails against the round-1 (waiting-grow) design and passes on the shipped design (mutation check
  recorded).
- [ ] The full spec file is run repeatedly (for example 50 iterations) with zero failures, and that evidence is
  recorded.

## Driver brief additions (binding for this run)

- Test-only unless the probe shows otherwise. Probe WHY the case can finish in ~2 ms before fixing (systematic-debugging
  law). If the shipped pool code (SourceReadLimits / WeightedReadPool / SourceRowsPool) is implicated, STOP and escalate:
  that is a product defect, not a flake.
- Run the full spec file at least 50 times sequentially under `nice -n 19`, and again under CPU contention (HEL-1850's
  method), zero failures; record both. Also run the sibling SourceRows* specs.
- Do not touch ApiRoutesCorsExposeRunGuardSpec (HEL-1993, next run). Avoid the SQL connect path, SqlPoolRegistry, SQL
  source config (HEL-1864) and the assistant tool executor / system prompt (HEL-1862).

origin_kind: followup
origin_ticket: HEL-1863
