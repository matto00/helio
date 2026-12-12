# HEL-2087: Restore e2e CI headroom: legs average ~20 min against a 25-min timeout

## Description

The 8 e2e legs are balanced (HEL-2074 regenerated the shard weights), but the average leg is already about 20 minutes, and the job timeout is 25. On slower runner CPUs (AMD EPYC 7763 measured about 1.4x slower than Intel Xeon 6975P-C for the same leg), legs hit the timeout with no failing test.

On 2026-12-11 main needed a rerun for 3 legs on the HEL-2076 merge, and HEL-2074's own PR leg 4 timed out twice with 161–163 of 170 tests passed. The e2e-ci-sharding spec's "legs keep headroom" requirement (a 20-minute line) is not met.

The lever is leg count or per-leg cost, not the timeout. Adding legs is an owner decision under that spec.

## Acceptance criteria

- [ ] Measure leg times across the runner CPU classes CI actually gets, not only within one run.
- [ ] Choose and implement more legs and/or lower per-leg cost (slow specs, setup per leg), with before and after timings.
- [ ] On the slowest runner class seen, the slowest leg is at or under the spec's headroom line.

Evidence: HEL-2074's runner analysis, under the HEL-2074 run evidence (`.concertino/runs/HEL-2074/evidence/`).

## Driver brief (2026-12-11, claims to verify)

- Owner ruling 2026-12-11: the lever is leg count and/or per-leg cost, never the 25-min timeout. Any change to the leg
  count is an owner decision: measure first, then escalate the leg-count choice with numbers.
- Measure across runner CPU classes using each leg's runner record; report per-leg time by CPU class and the share of
  runs on each class.
- Per-leg cost: profile setup per leg and the slowest specs. A cut that keeps every test and its intent is in scope;
  weakening or deleting a test is not.
- Regenerating weights is allowed; alone it cannot restore headroom (HEL-2074).
- Acceptance: on the slowest runner class seen, the slowest leg is at or under the spec's headroom line; before/after
  leg tables for both CPU classes.
- Do not edit the frontend or frontend-jest jobs (HEL-2086 lane). Merge main before the final gate.

## Coordinator message after the ruling (2026-12-11)

The owner ruling `legs-12` is recorded in `.concertino/runs/HEL-2087/events.jsonl` (`escalation.answered`). The
coordinator's accompanying instructions (claims and lane direction, not owner authority by themselves): go to 12 legs
and regenerate the shard weights for 12; profile setup and the slowest specs, and cut cost only where every test keeps
its intent; keep the 25-min timeout; update the e2e-ci-sharding spec and every repo site that states the leg count;
prove on PR CI that the slowest leg is under 20 min, per CPU class; if the PR runs land no 7763 leg, say so and do not
claim the 7763 projection as measured; do not edit the frontend or frontend-jest jobs.

## Planning measurement

`.concertino/runs/HEL-2087/evidence/.concertino/scratch/HEL-2087/planning-measurement.md` (25 main runs, 264 legs,
per CPU class).
