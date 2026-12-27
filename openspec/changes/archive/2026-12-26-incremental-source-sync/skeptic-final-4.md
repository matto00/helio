## Skeptic Report — final gate (round 4, skeptic-final-4.md)

Reviewed `830a8b62a93fa0a818497f1a0b1059e8fef42dc3` against live base `eafddcf19` (origin/main, fetched again: unchanged).

### What I verified (with evidence)

**The new diff holds only tests and reports.** `403a648da..830a8b62a` is two specs, their fixture, `evaluation-6.md` and `skeptic-final-3.md`. No
product code, schema, migration or UI changed, so round 3's checks of the acceptance criteria and the UI still hold. I did not repeat them.

**The cause is the real one.** CI (`ci4.txt:83096`) read `Vector() had size 0 instead of expected size 1`, milliseconds after the third delivery was stored.
A delivery's arming runs after its `200` and marks it and every earlier delivery. My own probe used the old order and stalled only the third step, by locking
`pipeline_roots` before the step's first query. The read right after the reset found 1 lost delivery; once the step was released it found none, CI's
result. So one late step is enough. (The executor's first probe with only the third mark held passed because the held statement already had its snapshot.)

**The changed specs still catch their faults.** In a throwaway worktree I made three one-line mutations of the product, and the three matching cases failed:

| Mutation | Case that failed |
| --- | --- |
| a mark covers only its own delivery | mark every earlier delivery of the source |
| healing takes the oldest unarmed delivery | re-arm a source once, with its newest |
| a denied pipeline is armed anyway | not be armed by a further delivery once it has run |

For the fourth, "still arm after its own run", I rely on evaluation-7's mutation: with nothing armed, the row it waits for never appears.
`acceptArmed` is sound: a newer delivery can be marked only by its own step or a later one, and the mark is a step's last write.

**The product is right in the raced situation.**
- A mark is written only after every pipeline of the source is armed or refused; if one fails, the delivery stays unarmed for healing.
- A late mark for delivery 1 left deliveries 2 and 3 unarmed, and healing took number 3. Its mark then cleared all, and a repeated late mark changed nothing.
- A late or repeated arming keeps a pending run's due time, so at worst it causes one more run, never a lost one.
- Stress, 4 rounds of 240 deliveries from 6 senders at once, 3 pipelines, a 25-row cap so almost every delivery trims while others are marked. All 960 answered
  `200`, nothing stayed unarmed, every pipeline had its run pending, the held and dropped counts were exact, and Postgres reported 0 deadlocks.

**Other timing assumptions in the new specs.** I read all of them and the e2e spec. None needs a fix.
- Auto-run is wired only in the two changed specs, so nothing runs in the background in the others.
- The two 300 ms sleeps in `WebhookIncrementalAppendSpec` cannot fail on a slow machine: a late request gets the same answer. They would only test less.
- The waits on a database lock poll for up to 15 s and assert no duration.
- `WebhookIncrementalGuardSpec` compares durations. I measured 166 to 279 ms against an allowance of over 2,500 ms.
- The other CI jobs of `2781868ae`, all e2e legs included, passed.

**Runs on this head:** all webhook specs and V172's, on two cores shared with two busy loops: 34 suites, 189 passed, 0 failed.

Evidence is in `/home/matt/Development/helio/.concertino/runs/HEL-606/evidence/.concertino/scratch/HEL-606/skeptic4/`:
`probe.txt`, `mut.txt`, `loaded.txt`, `Skeptic4ProbeSpec.scala.txt`.

### Verdict: CONFIRM

CI has not run on this commit yet; the merge still needs it green.

### Non-blocking notes

- MINOR: no committed spec checks that a mark leaves a later delivery unarmed (also in evaluation-7). My probe's case B covers it in a few lines, if a
  further commit is made for another reason.
- The notes of round 3 still stand.

I started no server and created no row in the lane database (the specs use an embedded one). The busy loops are stopped and the worktree is removed.
