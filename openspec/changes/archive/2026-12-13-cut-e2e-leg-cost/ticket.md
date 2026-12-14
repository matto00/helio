# HEL-2093: Cut e2e per-leg cost so every leg finishes under 20 minutes on EPYC 7763 runners

## Description

Found while delivering HEL-2087. The owner accepted these gaps on 2026-12-12.

HEL-2087 moved the e2e CI job from 8 legs to 12. On every CPU class it measured except the AMD EPYC 7763, the slowest
leg is now 1046 s or less. Two targets in the e2e-ci-sharding spec are still not met:

* **The 20-minute line on the 7763.** Leg 1 ran over 1200 s in 3 of 5 runs: 1271 s, 1203 s and 1245 s.
* **Shard balance.** The spec allows at most 15 s between legs; the gap after HEL-2087 is 299.2 s.

HEL-2087's profile found no cut that keeps every test's intent. The likeliest lever is in
`e2e/hel1578-home-changed-dot.spec.ts`, which waits through two 62-second per-user rate windows (124 s). Those waits
are load-bearing today. A test-only way to reset the rate limiter, unreachable in production, would remove them.

## Acceptance Criteria

* Leg 1, and every other leg, finishes under 1200 s on a 7763 runner across at least 5 counting CI attempts. Report it
  per CPU class, with the raw leg times.
* Shard balance is back within the spec's line, or the spec is changed with the owner's agreement and the reason
  stated.
* Every e2e test keeps its intent. Any rate-limiter reset is test-only, and a test proves it cannot be reached in
  production.
* The 25-minute job timeout stays.

## Agent notes

HEL-2087 evidence: `openspec/changes/archive/2026-12-11-restore-e2e-ci-headroom/measurements.md` and `profile.md`, and
`.concertino/runs/HEL-2087/evidence/`. The specs that ran furthest over their weights were `hel2029-backgrounds-pinned`
(349 s vs 278 s), `hel1668-schema-panel-copy` (184 s vs 141 s) and `hel1632-live-output` (166 s vs 119 s).

## Driver brief (binding constraints for this run)

- Every driver statement is a claim to verify. Measure before choosing a lever.
- A rate-limiter reset (or other test hook) must be unreachable in production, proven by a test, and must not weaken
  the rate-limit tests' intent. Security-sensitive: review it as a security change.
- CI measurement: pushes of the PR branch are the measurements; never `gh run rerun` to collect samples (C11 allows one
  rerun for an unlisted failure only). If more counting attempts are needed than pushes give, escalate with numbers.
  Report raw leg times per CPU class.
- If the 15 s balance line cannot be met, escalate the spec change to the owner with the reason; never edit the spec's
  line unilaterally.
- If `e2e/shard-weights.tsv` is regenerated, say how and from which runs.
- The 25-minute job timeout stays. Leg count is an owner decision.
- Coordination: HEL-2097 and HEL-2109 (hel1819 live-region flake, a leg-1 spec) run in other lanes. Merge main before
  the final gate.
- Fix-in-PR: a file this PR creates or grows past ~400 lines is split in this PR.
