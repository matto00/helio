## Evaluation Report — EVAL_CYCLES=3 (evaluation-5.md)

Reviewed commit: 8e3d043b51af6c23000e866a1aa804dc5f163d8d, against main 1d03d8b9f (main has not moved).

### Phase 1: Spec Review — PASS

Issues: none. The three change requests of evaluation-4:

1. **The assistant's apply route: fixed.** One source of 656,710 columns, production-size pool. Rename alone, rename + Output, rename + create, each pair in both orders, and rename + Output +
   create in two orders: applied by the assistant's route and by the direct route alike, every edit written, pool in use afterwards 0. The four new cases of
   `AssistantWidePatchSetSpec` were red first (99a5ff6e6), and undoing either half of the fix turns cases red (`evidence/t93-mutations.txt`).
2. **The short-name charge: my finding was wrong, the executor is right.** I had added the list's own bytes to a figure that already contained them. My own measurement
   (own code, fresh name strings as the driver returns them, list and copy both referenced until after the reading, heap after repeated GC):

   | columns x name length | list alone, B/column | both together, B/column | copy alone, B/column | charge for both |
   | --- | --- | --- | --- | --- |
   | 656,710 x 4 | 76.7 | 297.5 | 268.9 | 1.24x |
   | 656,710 x 6 | 76.6 | 297.3 | 268.8 | 1.26x |
   | 656,710 x 8 | 76.7 | 297.4 | 268.8 | 1.34x |
   | 656,710 x 16 | 84.8 | 305.5 | 276.9 | 1.70x |
   | 200,000 x 4 | 76.6 | 298.0 | 269.7 | 1.25x |
   | 30,000 x 4 | 76.6 | 297.3 | 268.7 | 1.36x |

   The list adds about 29 bytes a column beside the copy, not 45. My entries record no nullability; the executor's figures are about 5% higher (313 to 321), and
   against those the charge is 1.17x at 4 characters and 1.27x at 8. Both are above 1.10, so C1 holds and no change is needed. `stateBothBytes` changes no charge, only names it, and a spec pins it.
3. **Design D7 and `changed-files.md`: correct.** Computed from the coefficients, the largest second source of 16-character names that fits beside a Sleeper-sized rename has 70,784 columns,
   so "from about 71,000" is right. Other name lengths move it (75,400 at 4 characters, 56,859 at 64); the text says which length it means.

### The case the executor reported: a momentarily full pool between the check and the apply

I filled the pool right after the assistant's check and freed it 2 s later, on three commits, with a pool that queues as production's does.

| set | main | evaluation 3's commit (1fdfbed15) | this commit |
| --- | --- | --- | --- |
| rename; rename + Output | applied | applied (the unit kept its claim, so only 27 MiB could be filled) | recorded `failed`, busy, `retryable: true` |
| create; Output, each alone | applied | applied | applied |
| the same sets on the direct route, pool full for 2 s | applied | applied (it waits) | applied (it waits) |

- **Is anything written on that refusal? No.** 0 of 1 and 0 of 2 edits were written, and the pool was empty afterwards.
- **Does a retry work? Yes.** The same proposal applied on the second request, with every edit written.
- **Was it better before?** Main never refuses here, because it charges nothing. Evaluation 3's commit did not lose the claim either, but by holding idle bytes that made two of the four pairs fail
  forever. This commit trades a permanent false refusal for a rare true one.
- **Judgment: acceptable for this ticket.** It needs a rename of a source above the ordinary size, and another request taking the room in the moment between the check and the apply. The message is
  true, nothing is half done, and the retry the user is offered works. A pool that is already full when the request arrives is still waited for by the check. Name it in the PR.

### Phase 2: Code Review — PASS

Gates run by me on this commit: `sbt testFull` on the lane DB in 8 shards, 15,196 passed, 0 failed, 25 canceled, the same per shard as `evidence/s9-suite-shards.txt`. Green:
`check:scala-quality`, `check:openspec`, `check:spec-structure`, `check:schemas`, `check:migration-versions`, `check:test-temp-dir-hygiene`, `format:check`.

The diff is small and does what it says: `discardingStates` returns every byte to the pool with `surrender` and restores `stateBytes` and `largestBrief`. Issues: none.

### Phase 3: UI Review — PASS

Lane servers and lane DB: list, rename, refresh, analyze, capabilities, context, and patch-set preview, apply and undo give the same bodies over the API as in evaluation-4. The browser was
not opened: no frontend file and no body changed.

Not re-run on this commit: the heap scenarios. No charge changed since evaluation-4 re-ran them; what changed is only what a discarded check gives back.

### Overall: PASS

### Non-blocking Suggestions

To name in the PR:
- The busy, retryable outcome described above, on the assistant's route.
- What main could do and this cannot, all beside a rename of a Sleeper-sized source: an inline SQL root AND a read of that source in one set; a second edited source from about 71,000 columns.
- A too-wide inline REST reply in a patch set is now 422, was 400.
- Concise analyze, `validate-expression` and the Output check do not charge the lists their steps derive.
- An ordinary page of 200 sources costs about 44 ms more than main. An undo of a Sleeper-sized rename needs about 950 MiB, less than on main.

Evidence, in `.concertino/runs/HEL-2239/evidence/` of the main checkout: `evaluation-5-sizes.txt`, `evaluation-5-assistant-head.txt`, `evaluation-5-assistant-1fdfbed15.txt`,
`evaluation-5-assistant-main.txt`. "main" there is commit 0e6ee710d (main 4d3988e12 plus test files only). The probes ran in throwaway worktrees, now removed.
