## Evaluation Report — Cycle 4 (evaluation-4.md)

Reviewed head: `e020e8cac5afba3a01c5e1e0920bc6741ad76f87`. The delta since my cycle 3 PASS on `c88ca3aa3` is one commit,
e020e8cac. Evaluator evidence for this cycle is in `.concertino/runs/HEL-2093/evidence/eval1/`:
`c4-jobs-49167704578.tsv` and `cpu-49167704578/identity-<n>.txt`.

### Scope of the delta
`git diff --stat c88ca3aa3 e020e8cac` touches 5 files:
- `measurements.md`, +12 lines.
- The `e2e-ci-sharding` spec delivery note, +3/-1.
- Three committed reports: `evaluation-3.md`, `skeptic-final-3.md`, `skeptic-final-4.md`.

There is no code, test, weights or config change. The committed `evaluation-3.md` is byte-identical to its durable copy.

### Owner ruling
`events.jsonl` line 61 is `escalation.answered`, role orchestrator, `answer: accept-and-deliver`,
`answer_source: human`, escalation `HEL-2093-1797199655370-296404`. That escalation, raised on line 59, is the
1319 s 7763 leg of run 49167704578. Line 62 repeats the same answer through the dashboard. The citation is correct.

### Phase 1: Spec Review — FAIL
I checked the new numbers against the GitHub API, run 49167704578 (`jobs?filter=latest`). The run is attempt 1, all
26 jobs succeeded. CPU models come from each leg's `e2e-runner-shard-<n>/identity.txt`.

| leg | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 9 | 10 | 11 | 12 | 13 | 14 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| job s | 765 | 886 | 752 | 1043 | **1319** | 762 | 1026 | 717 | 803 | 1078 | 768 | 1087 | 1074 | 1086 |
| CPU | 6975P-C | 9V74 | 6975P-C | 8573C | **7763** | 6975P-C | **7763** | 6975P-C | 6975P-C | **7763** | 9V45 | **7763** | **7763** | 8370C |

These figures are correct:
- All 14 raw job walls.
- The mean leg: 13166 / 14 = 940.4 s.
- 1319 s is 119 s over 1200 s and 1.40x the mean leg.
- It is 181 s under the 1500 s timeout.

This claim is wrong: `measurements.md:310` says "The other 7763 leg of the run (leg 10) took 1078 s". The run had
**five** 7763 legs: 5 (1319 s), 7 (1026 s), 10 (1078 s), 12 (1087 s) and 13 (1074 s). The error was copied from
`skeptic-final-4.md:78-79`. The spec delivery note does not repeat it.

The record also omits that leg 14 drew a Xeon 8370C, a class the five counting attempts never saw, which ran 1086 s.
Mentioning it is optional; the per-class requirement asks for the slowest class, which is still the 7763.

`npx openspec validate cut-e2e-leg-cost --type change --strict` reports the change is valid.

### Phase 2: Code Review — PASS
The delta is docs only. `format:check` exits 0 and `check:openspec` is clean. The cycle 3 code verification stands
unchanged.

### Phase 3: UI Review — N/A
No trigger matches.

### CI
- **e020e8cac:** run 49172184107 was queued at review time.
- **c88ca3aa3:** run 49167704578 completed success.
- Nothing was rerun.

### Overall: FAIL

### Change Requests
1. `openspec/changes/cut-e2e-leg-cost/measurements.md:310`: replace "The other 7763 leg of the run (leg 10) took 1078 s."
   with "The run's other four 7763 legs (7, 10, 12, 13) took 1026, 1078, 1087 and 1074 s; leg 14 drew a Xeon 8370C
   (1086 s)." Change nothing else; every other added figure is correct.

### Critical Path
This is cycle 4, past `EXECUTION_CYCLES: 3`. The only remaining defect is the one-sentence correction above. It is
docs only and needs no code, CI measurement or owner ruling. After it, the change is ready on a green CI run.

Recommendation for the human: allow the one-line correction, then deliver. Both accept-and-deliver rulings are already
recorded. The weights refresh is the standalone follow-up HEL-2131.
