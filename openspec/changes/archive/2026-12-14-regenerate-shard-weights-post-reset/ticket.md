# HEL-2131: Regenerate e2e shard weights from post-reset main runs

## Description

HEL-2093 split e2e across 14 legs. It also replaced two long sleeps with a test-only reset of the rate-limit window.
The shard weights it shipped (`e2e/shard-weights.tsv`) came from main runs made before that reset existed. So they are
now wrong in two ways:

- `hel1578-home-changed-dot` still carries about 124 s of sleep that was removed, and `hel1392-remount-request-burst`
  about 31 s.
- 12 spec files that main added during and after that work have no measured weight. Each one defaults to 55 s.

As a result, the planned 4 s spread between legs is partly fictional. Real leg times are less even than the plan shows.
In CI run 49167704578 one leg on an EPYC 7763 took 1319 s. The owner accepted that for HEL-2093.

## What to do

Regenerate the weights for 14 legs with the documented `weights --legs 14 --list` procedure in `e2e/README.md`. Use
main CI runs made after HEL-2093 merged. Record which runs were used and the new planned spread.

## Before starting

This needs enough post-merge main runs first. Use at least 5 completed, green main CI runs made after HEL-2093 merged.
Do not start before they exist.

## Acceptance criteria

- `e2e/shard-weights.tsv` is regenerated from at least 5 named post-HEL-2093 main runs, and the runs are listed.
- No spec file is left on the 55 s default.
- The planned spread from `plan 14` stays within the 15 s line in the e2e-ci-sharding spec.

origin_kind: followup
origin_ticket: HEL-2093
