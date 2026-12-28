## Evaluation Report — EVAL_CYCLES=1 (evaluation-2.md)

Reviewed: fad5374b97eea9ac620588a69705a8889a3e018a against c0708b141, and the delta since 6412f9928.

### Phase 1: Spec Review — FAIL

The three change requests of evaluation-1 are done. One acceptance criterion still fails for one case: a bad PATCH cannot be left out by following the how-to (change request 1). The rest of the ticket's criteria and constraints C1 to C4 hold.

### Phase 2: Code Review — FAIL

Gates on key a43692b5: lint, check-dependabot and check-dependabot-selftest are the executor's records, reused (exit 0, logs read). format-check and check-openspec had no record when I asked, so I ran them through `gate-run.sh`: both exit 0 (the executor recorded the same results at about the same time). Spot check: the self-test, 36 of 36 in 0.03 s, and the check, OK.

Evaluation-1's 28 faults, run again: 24 are caught now, against 11 before. The four that still pass:

- npm bundle without `patterns`, and an extra exclude in the sbt bundle: harmless or by design;
- open PR limit 0: a deliberate edit, not a slip;
- `directory` beside `directories`: the schema rejects it (suggestion below).

New probe, correct rules this time (`.concertino/scratch/HEL-2295/ev-legit.mjs`, in memory):

| Rule added to the real file | `format:check` | `check:dependabot` |
| --- | --- | --- |
| the doc's example, minor and major, one line | passes | passes |
| all three levels, one line | **fails**, Prettier wraps it | passes |
| the same after `npm run format` | passes | **fails**: `unparsable line 48: [` |
| all three levels as a `-` list | passes | passes |

### Phase 3: UI Review — N/A

No UI-affecting file changed.

### Overall: FAIL

### Change Requests

1. **A rule with three levels cannot pass both commit checks in the form the doc shows.** `docs/dependency-management.md`, step 4, says "for a failing patch, all three", next to a one-line example. Three levels on one line are too long for Prettier, which wraps them into a `[` ... `]` block over several lines. `scripts/check-dependabot-groups/yaml.mjs` cannot read that valid YAML and stops with `unparsable line 48: [`. The person cannot tell from this what to do, while a bad patch holds the whole bundle.

   Fix the parser: join the lines of a flow sequence until its closing `]`, including Prettier's trailing comma, before the mapping is parsed. Add a passing self-test case in Prettier's exact form, with a mutation (C1, C3).

   This is not caused by the last two commits. The parser at 6412f9928 fails the same way, and I missed it in evaluation-1.

### Non-blocking Suggestions

- `docs/dependency-management.md`, step 2: the sentence about `ci-complete` left a line of about 120 characters. Rewrap it.
- A block with both `directory` and `directories` passes the check, although the schema rejects it. One line in `checkKeys` would cover it.

### Verified in this cycle

- The `ignore` checks accept the doc's own example and the five old `versions` rules, and reject the rest with a message that names the rule and the block.
- Pairwise group comparison catches `org.apache.*` beside `org.apache.spark:*`.
- The interval values are the schema's seven.
- `proposal.md` and `design.md` now say 255, 151 and 14.5, as the data does.
- The mutation record names a failing self-test case for every new rule, and `red-selftest-2.txt` was committed before the fix (71e67c66c, then fad5374b9).
