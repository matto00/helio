# HEL-2222: Cell values chosen to share a hash slow group-by, pivot, join and dedupe steps

## Description

HEL-2212 bounded same-hash column names. Cell values are not covered: pipeline steps that key a map by a cell value
(group-by, aggregate, pivot, join, lookup, dedupe) degrade when the values are chosen to share one String hash. 16,000
such values cost about 2.2 s.

Decide whether to bound this (a limit like HEL-2212's) or use structures that don't degrade, and measure before and
after.

origin_kind: followup
origin_ticket: HEL-2212

## Acceptance Criteria

1. Every map or set keyed by a cell value in the pipeline step implementations is enumerated from the code (not from
   the ticket's list) with file and line, and each is fixed or stated as bounded, with the reason.
2. The slowdown is reproduced red first on the base commit through the steps themselves, with the same harness used
   for the after numbers (each measurement at least 3 times; median and spread reported).
3. The choice between a refusal limit and structures that do not degrade rests on measured numbers, ordinary-data
   throughput before and after included. A refusal on cell values (or on names made from values) is a product
   decision and goes to the owner as an escalation with the numbers; it is not chosen by the lane.
4. On ordinary data, every changed step's output is byte-identical to today's, row order included: proven by the
   existing step tests, a differential test against today's implementation on generated data, and a comparison on a
   real fixture.
5. After the change, values chosen to share one hash code cost those steps about the time of the same number of
   ordinary values (a regression test that fails on today's code).

## Driver brief

`/home/matt/Development/helio/.concertino/scratch/driver/prompts/p2222.txt` (binding; restated as Standing Constraints in
tasks.md).
