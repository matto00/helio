## Evaluation Report — EVAL_CYCLES=2 (evaluation-7.md)

Reviewed: `830a8b62a93fa0a818497f1a0b1059e8fef42dc3` against live base `eafddcf19` (origin/main, unchanged since evaluation-6). New since
evaluation-6: a test-only fix for the CI failure of `WebhookIncrementalReadSpec` "re-arm a source once".

### Phase 1: Spec Review — PASS

The diff from `403a648da` holds three test files (two specs and their fixture) and two review reports. No product code, spec, schema or migration
changed, so evaluation-6 still covers the rest. V172 is still free.

### Phase 2: Code Review — PASS

**The cause is shown, not guessed.** A delivery is marked armed in the background after its `200`. CI found no unarmed delivery where the spec had
just reset all three (`Vector() had size 0 instead of expected size 1`). I ran the executor's probe myself, which holds every mark for 2 s: the old order
gives `0 was not equal to 1`, the same result as CI, and the new order passes under the same hold. Its earlier version, with only the third mark held,
did not fail; that fits, because the held mark then takes only the third delivery and the reset ones before it stay unarmed.

**The wait is right.** `acceptArmed` waits until no delivery of the source is unarmed. A mark covers its own delivery and earlier ones, never later ones,
so the newest can only have been marked by its own step, and the mark is that step's last write. After the wait nothing is left to write.

**The assertions are not weaker.** There is no new sleep and no longer timeout; the wait uses the fixture's existing 15 s check. In "mark every earlier delivery"
the assertion moved into the helper and is the same query. I applied one-line mutations in a throwaway worktree, and each changed case still fails:

| Mutation of the product | Case that fails |
| --- | --- |
| a mark covers only its own delivery | mark every earlier delivery of the source |
| healing takes the oldest unarmed delivery | re-arm a source once, with its newest |
| a denied pipeline is armed anyway | not be armed by a further delivery once it has run |
| nothing is ever armed | still arm after its own run |

The last two got stronger: before, a late step of the first delivery could write the row the case then counted.

**No other new spec has the pattern.** Auto-run is wired only in the two changed specs; in the other new ones no background arming runs. The one post that
stays a plain `accept`, in "still arm after its own run", is followed by a wait for the row it asserts and resets nothing afterwards.

**The product is right.** My own probe, three cases, all pass: a late mark leaves a newer delivery unarmed and healing then takes that one; a mark that comes
after the newer one's changes nothing; a mark whose delivery was replaced does nothing. A mark is written only after its pipelines are armed, so no
order of marks loses a run.

**Gates, run fresh by the evaluator on this head:**

| Gate | Result |
| --- | --- |
| The two changed specs, 10 times | 10 of 10 green, 9 tests each |
| The same, 10 times, confined to two cores shared with two busy loops | 10 of 10 green, 36 to 47 s each |
| format:check, Scala quality, openspec hygiene | pass |

I repeated no other suite: only these two specs and their fixture changed. The fixture change adds one method that only they call.

Evidence is in `/home/matt/Development/helio/.concertino/runs/HEL-606/evidence/.concertino/scratch/HEL-606/eval7/`.

### Phase 3: UI Review — N/A

No UI, route, schema or canonical spec changed. I started no server. The specs use their own embedded database, so the lane database is untouched. The throwaway
worktree is removed and the busy loops are stopped.

### Overall: PASS

### Non-blocking Suggestions

- No committed spec checks that a mark leaves a LATER delivery unarmed. With `AND p.seq <= armed.seq` removed from `markWebhookRunArmed`, both changed specs and
  `WebhookDeliveryArmingSpec` stay green; only my probe fails. The code is correct today, but a later edit could lose the re-arming of a newer delivery
  unnoticed. The case is short and ready in the evidence folder (`WebhookLateMarkProbeSpec.scala`, first case). MINOR.
