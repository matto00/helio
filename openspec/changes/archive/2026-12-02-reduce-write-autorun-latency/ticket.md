# HEL-1167: Reduce write→auto-run latency (up to ~35s worst case in prod)

## Description

origin_kind: followup
origin_ticket: HEL-1093

HEL-1093 (merged `e75302e7`, PR #689, V110) fires debounced auto-runs from the existing `PipelineSchedulerService` tick. **Measured worst-case latency from the last dataset write to the run being submitted is ~35s in prod**: `DATASET_WRITE_DEBOUNCE_SECONDS` (default 5) plus up to `SCHEDULER_TICK_INTERVAL_SECONDS` (default 30). Run execution and the HEL-1094 SSE refresh come on top of that.

The owner ruled "DB-backed debounce fired by the existing scheduler tick" before this number was known. On 2026-09-23 the owner accepted it for this batch and asked for this follow-up, to be revisited once HEL-1094/1095 show how it feels in the UI.

## Options to evaluate

* Shorten or make adaptive the tick, but only for the debounce claim, without changing scheduled-pipeline cadence (a global tick change was explicitly ruled out).
* Fire at the debounce deadline directly, e.g. a per-instance timer that attempts the SAME atomic DB claim, so cross-instance exclusivity is preserved and the tick remains the backstop.
* Revisit the 5s debounce default.

## Acceptance criteria

* p95 write→run-submission latency in a prod-like config is measured and meets a target the owner sets.
* The HEL-1093 guarantees still hold: ten writes in two seconds give exactly one run, including across two instances sharing one DB, and every auto-run still enters through `PipelineRunService.submit`.

## Driver constraints (binding for this run)

* Measure the baseline (p50/p95/max, method and sample count stated) before designing; the owner sets the target via escalation.
* No global tick cadence change for scheduled pipelines; every auto-run still enters `PipelineRunService.submit`; the guards are never bypassed.
* Exactly-one-run across two instances is proven with two real backend processes on the lane DB (not a mock), plus mutations (e.g. drop the atomic claim -> two runs).
* Red first: a latency test or measurement that fails against the target before the change, committed before implementation.
* No blocking in actor paths, no Thread.sleep timers. Every file the change grows stays under ~400 lines.
* CLAUDE.md env-var table: update the DATASET_WRITE_DEBOUNCE_SECONDS row and add any new variable.
