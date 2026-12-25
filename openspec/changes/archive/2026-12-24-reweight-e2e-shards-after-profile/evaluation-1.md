## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit `2e5005e81bcbaf6e6f9d37ec1b89d6ee3b06496b` against live base
`c150c80cd8b7e280230e60391283bfe1d7315e38`. The diff is `e2e/shard-weights.tsv` plus files in the change directory.

### Phase 1: Spec Review — PASS

Issues: none.

- After-profile: per-leg median and maximum (job and step) for set A (5 consecutive runs) and set B (13 runs), next to
  HEL-2131's before columns, which match its archived `profile.md`. Measured imbalance, per-CPU table, slowest leg with
  its CPU and leg factor are present, as `e2e-ci-sharding` asks.
- Weights: made by the documented command from 44 runs; 0 specs on the default; planned spread 3 s (limit 15 s).
- Evidence names all 44 runs used and the 36 not used.
- The 20-minute line is reported as not met. Leg count and time limit are not changed. That matches the scope.
- Tasks 3.2 and 3.3 are open by design until Delivery, and `profile.md` states the missing after-sample as a gap.

### Phase 2: Code Review — PASS

Issues: none.

No file matches `frontend/**` or `backend/**`, so those gates do not apply. What I ran myself:

| check | result |
| -- | -- |
| `playwright --list`, then `weights --list` on the 44 run directories | exit 0, stderr 0 bytes, byte-identical to the committed table |
| `plan 14` (DEV_PORT=7584) | exit 0, 1650 to 1653 s, no defaulted spec, byte-identical to `plan-after.txt` |
| `e2e-shard.selftest.mjs` | exit 0, 28 cases, identical to `selftest.txt` |
| `npm run format:check`, OpenSpec hygiene | clean |
| Run set from a fresh `gh run list` (80 main push runs since 1a3c8c17a) | attempt 1 and success gives exactly the same 44 runs; set A has no run between its members; set B's window has 28 runs |

Numbers derived again from the raw reports, jobs and runner records with my own Python code, not the executor's scripts:

| claim | mine |
| -- | -- |
| 338 weights | all 338 equal the median of per-run sums |
| 53 defaulted specs, 2991 s; 2 specs under 5 samples | same |
| Per-leg job and step, sets A and B; imbalance 204 and 108 | same in every cell |
| Per-CPU tables, slowest leg per run, legs over 1200 s | same (one mean step prints as 906 here and 907 there, by rounding) |
| 6 of 28 runs at the limit, leg 8 in 5; reason and slowest leg of the 15 skipped runs | same from the saved attempt-1 jobs; the slowest leg of 9 of the 15 also re-read from the API |
| CPU factors (7763 1.44, 8573C 1.29, 9V74 1.16) | 1.445, 1.31, 1.18 with a different estimator |
| Heaviest over mean leg 1.111 old, 1.015 new | 1.112, 1.014 |
| Spread parts 0.160 / 0.145 / 0.054 / 0.046 | 0.160 / 0.148 / 0.053 / 0.046 |
| Projection, 14 to 20 legs | job seconds within 4 s; corrected loads within 12 s, because my CPU factors differ slightly; 20 against 21 legs over 1200 s at 16 legs; the same leg counts cross 1200 s (17 expected, 19 slowest) |
| Edited specs: 36 edited directly, and 4 sampled gaps | same |

Not checked: the 296 "edited only through an import" count, and the "does splitting help" table.

### Phase 3: UI Review — N/A

No UI trigger file changed.

### Overall: PASS

### Non-blocking Suggestions

- `profile.md`, "What the new weights alone buy at 14 legs": the "worst out-of-sample ratio 1.026" is softer than three
  decimals suggest. With the same held-out runs, changing only the order of equal-weight files moves the ratio between
  about 1.01 and 1.05, and my own estimate for the 7-run hold-out was 1.03 to 1.04. The slowest case could therefore be
  nearer 1550 s than 1517 s. The conclusion ("not safe at 14 legs") stays the same and gets a little stronger. One
  sentence would do.
- `proposal.md` says the 53 specs take "about 3050 s" and `hel2043-patch-proposal-card` 226 s; `evidence.md` gives 2991 s
  and 211 s from the final 44-run table. Use the final figures in the PR body.
