# Tasks

## Standing Constraints

- [C1] No push, no pull request, no CI run until the driver says so.
- [C2] (retired 2026-12-27, the layout is settled) The leg-count change is its own commit (D5); the first commit is green with 14 legs.
- [C3] Never read, search or print a secrets file (.env, .env.<name>, scripts/concertino/.concertino.env, .claude/settings.local.json) or dump an environment.
- [C4] At most two test workers, `nice -n 19` on heavy commands, sbt with -J-Xmx6g, one at a time.
- [C5] Weight tables are written by their generators, never by hand.
- [C6] A split is judged on runs that built no table, and measured counts come before modelled ones.
- [C7] Right before any push: merge main, regenerate both tables, rerun judge6.py; if the headroom budget is missed, do not push, report it.

## 1. Red first

- [x] 1.1 Change the e2e selftest to expect the 75th percentile default and the derived leg count; save the failing output as evidence/red-e2e-selftest.txt
- [x] 1.2 Save sbt `eval` output that shows the backend default is today's median: evidence/red-backend-default.txt

## 2. Backend

- [x] 2.1 `TestShards.scala`: 75th percentile default (D3); evidence/green-backend-default.txt shows it, an empty table gives 1.0, and a duplicated or dropped suite still fails by name
- [x] 2.2 Regenerate `test-suite-weights.tsv` (D1); evidence/backend-regeneration.md holds the runs, the command and its stderr, and names any discovered suite without a row
- [x] 2.3 evidence/backend-split.txt: rerun `judge.py` (Context) on the regenerated table for five and six groups; it matches the design's table and meets the headroom budget

## 3. e2e tooling

- [x] 3.1 `partition.mjs`: 75th percentile default (D3); selftest passes
- [x] 3.2 `reports.mjs`: leg count read from `ci.yml` by a function, not at import (D4); selftest passes, and fails on a mutated copy where `max-parallel` differs or the list is missing
- [x] 3.3 Regenerate `e2e/shard-weights.tsv` (D2) twice, byte-identical; evidence/e2e-regeneration.md; `plan` prints no `defaulted` and no `stale` line
- [x] 3.4 Replace repeated leg counts in prose with a pointer to the `ci.yml` block (D4); include the `ci.yml` comment in the `e2e-prod-build` job and the history in MISTAKES.md; list every place in evidence/leg-count-places.md
- [x] 3.5 evidence/profile.md: the main runs that used HEL-2152's weights (slowest and mean leg, CPU model, legs over 20 min, legs stopped at 25 min), as an extension of its record

## 4. Tests

- [x] 4.1 Run the e2e selftest, `check:ci-sbt-guard`, its selftest, lint, format check and the openspec checks; commit 1

## 5. 17 legs (commit 2)

- [x] 5.1 `ci.yml` strategy block: 17 legs, `max-parallel: 17`, comment with the ruling and the 17 + 5 = 22 total; the number, ruling and delivery note in the spec delta
- [x] 5.2 evidence/plan-17.txt from `plan`; spread at most 15 s; selftest passes; commit 2

## 6. Six backend legs, on current main

- [x] 6.1 `ci.yml` backend job: six legs, `max-parallel: 6`, last-leg condition; comments give the measured reason and the total of 23, and do not repeat the count elsewhere; `check:ci-sbt-guard` passes, and evidence/red-six-legs.txt shows it failing with only the list changed
- [x] 6.2 `check-ci-backend-selftest-leg.selftest.mjs`: numbers taken from the workflow (D8); it still names both values in each failing case
- [x] 6.3 MISTAKES.md and other prose point to the matrix instead of repeating the count; update evidence/leg-count-places.md
- [x] 6.4 Regenerate the backend table (D1) and the e2e table (D2, `--legs 14`), each twice and byte-identical; update both regeneration files; every suite and spec on the merged tree has a row, `plan` shows no `defaulted` or `stale` line; refresh evidence/plan-17.txt
- [x] 6.5 evidence/backend-split.txt: `judge6.py` on main's table and on the new one; six groups meet the headroom budget
- [x] 6.6 sbt `eval`: `TestShards.select` over the merged tree's suites puts each on exactly one of six legs; evidence/green-six-legs.txt
- [x] 6.7 evidence/profile.md: add the three newer main runs
- [x] 6.8 Run the task 4.1 checks again and commit
