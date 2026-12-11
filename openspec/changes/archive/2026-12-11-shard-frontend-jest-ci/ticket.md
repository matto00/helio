# HEL-2076: Frontend CI job is near its 20-minute limit: shard jest or raise the limit with a measured reason

## Description

The CI `frontend` job has a 20-minute limit and is running close to it:

| Run | Frontend job time |
| -- | -- |
| Main, 76649ba9f | 16.5 min |
| Main, ae06224dc | 16.7 min |
| Main, e1b5d362b | 19.2 min |
| PR matto00/helio#1423 | 19.6 min |
| Main, dd7ea5b03 (run 48723777012) | Cancelled at 20 min |
| Same run, rerun | 15.0 min |

The cancelled run was still passing test files when the limit hit (about 1,420 suites had passed). Nothing hung; the
suite just did not finish in time. Every timeout costs a CI rerun, on main and on every lane PR.

## Acceptance Criteria

- Measure where the time goes: `npm test` against the other steps, using the jest-timing artifact.
- Bring the frontend job comfortably under its limit, with at least 25% headroom at the slowest recent time. The
  preferred way is to split jest into parallel shards; a larger limit is acceptable only with a measured reason.
- `ci-complete` and the pre-commit/CI parity check still cover every step.
- Local caps from HEL-1442 are unchanged.

## Driver brief (owner ruling 2026-12-11; driver statements are claims to verify)

- Second cancellation also seen: main e7acd522a, run 48741413898 (verified: attempt 1 cancelled 08:03:17 -> 08:23:22).
- Preferred fix: split the jest run into parallel shards (own job or matrix), keeping every check the frontend job runs
  today. Target: at least 25% headroom against the slowest recent time.
- ci-complete must still require every step (check:ci-complete-needs and its selftest), the pre-commit/CI parity
  check must still pass, and an exact-once proof is needed that every jest suite runs in exactly one shard (failable
  by mutation, like scripts/e2e-shard.mjs's selftest).
- Local caps (HEL-1442: jest maxWorkers 3 locally; CI unchanged unless measured) stay as they are.
- Prove it on PR CI: report the new job times for every leg/shard.
- Do not edit the e2e job or e2e/shard-weights.tsv (HEL-2074 runs in parallel).
