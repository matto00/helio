## Evaluation Report — EVAL_CYCLES=2 (evaluation-4.md)

Reviewed commit: b6884e1151f86c84d01366e95e99664d4eabaafc, against main 1d03d8b9f.

In short: the three change requests of evaluation-3 are met on the direct routes, and the losses listed in D7 are acceptable. But the ASSISTANT's apply refuses four
ordinary sets over ONE Sleeper-sized source that main applies, always, on an empty pool. Two of the four broke in this commit.

### Phase 1: Spec Review — FAIL

What is right (direct routes, production pool, one Sleeper-sized source; 34 edit orders of 7 sets, each with a delete of a pipeline put first):
- Preview and apply agree in every order of every set. Where refused, the pipeline that would have been deleted is still there and nothing is renamed or created.
- Rename + inline SQL root works again in both orders, also with an inline REST root added. Rename + Output + create, and rename + create + inline REST, work in all six orders.
- The inline estimate no longer adds every save. The undo figures are in `measurements.md`.

Issues:

1. **The assistant's patch-set apply refuses sets that fit.** It runs `checkStale` and then `apply` on ONE unit, and the check leaves traces that the apply is judged by.
   The same sets through `POST /api/patch-sets/apply` are 200. Outcomes through `POST /api/assistant-conversations/:id/proposals/:toolUseId/apply`:

   | set (one source of 656,710 columns, empty pool) | main | 1fdfbed15 | this commit |
   | --- | --- | --- | --- |
   | rename; Output; create, each alone | applied | applied | applied |
   | rename, Output over it | applied | applied | **failed, too wide** |
   | rename, create over it | applied | applied | **failed, too wide** |
   | Output over it, rename | applied | failed | **failed, too wide** |
   | create over it, rename | applied | failed | **failed, too wide** |

   Two causes in `SchemaUnit`:
   - `largestBrief` survives the discarded check. Discarding a KEPT state releases its parsed part, which records 78 MiB as "held for one step"; the apply then adds
     that to the 325 MiB it keeps, and 403 does not fit 352. This is new in this commit.
   - `giveBack` returns a discarded state's bytes to the unit's own claim, not to the pool. The apply's list reads (`StoredSchemaLists.withLists`) claim beside the unit, so a
     read of 154 MiB meets 325 idle MiB. This has been there since the assistant's check held states; I missed it in evaluations 1 to 3.
   The outcome is stored as `retryable`, but a retry can never succeed. The spec requires that an apply, on an otherwise empty pool, of a rename plus an Output over the source
   succeeds "in either order", and that preview and apply agree. No spec drives the assistant's route with a wide source.
2. **The charge is below 1.10 x measured for short names (C1).** While list and copy both live, `max(heldBytes + saveBytes, stateCopyBytes)` is charged. From `t82` and D7: the copy keeps
   about 324 bytes a column and the list about 45 more that it does not share, so about 369. For names of 8 characters the charge is 395 (1.07x); for 4 to 6 characters it is about 368 to 372
   (about 1.00x). For a source another edit reads, that is held to the end of the request. For the 16-character shape it is 515 (1.4x), which is fine. This was lower still before
   this commit, so nothing was loosened, but the coefficient is being fixed now and C1 asks for 1.10.

### The questions asked

| question | answer |
| --- | --- |
| The one-sum rule | Sound on the direct routes. Accept, once issue 1 is fixed. |
| `stateCopyBytes` alone | Acceptable: 1.19x to 1.33x measured over every shape tried, above the old `saveBytes`, no limit touched. The two-lives case needs change request 2. |
| Loss: two Sleeper-sized lists in one set | **Acceptable for this ticket.** Both lists are really held, and only a larger pool would admit them (C1). But D7 understates it: see change request 3. |
| Loss: wide rename + a read of that source + an inline SQL root | **Acceptable for this ticket.** Refused up front in all six orders, too wide, with nothing written. It needs about 657,000 columns and three kinds of edit in one set. |
| 400 to 422 for a too-wide inline REST reply in a patch set | **Acceptable.** The old 400 blamed the Output's field mapping; 422 is what every other route answers for width. Name it in the PR. |
| SQL rows that outgrow the claim; an unfetched REST root of a create without Outputs | **Acceptable**, and stated in D7. The first needs rows of about 1 MB beside a Sleeper-sized rename; the second fails no create. |

### Phase 2: Code Review — FAIL (for the issues above)

Gates run by me on this commit: `sbt testFull` in 8 shards, 15,191 passed, 0 failed, 25 canceled. Green: `check:scala-quality`, `check:openspec`, `check:spec-structure`,
`check:schemas`, `check:migration-versions`, `check:test-temp-dir-hygiene`, `format:check`. Heap re-run (`-Xmx1536m`): three concurrent rename applies 200 x3, peak 431 MiB; rename beside
an inline SQL root 200, 427 MiB. Both agree with `measurements.md`.

The executor's suite result for this commit is not in the change's `evidence/` (the last one there is `s7-suite-shards.txt`).

### Phase 3: UI Review — PASS

Lane servers and lane DB: list, rename, refresh, analyze, capabilities, context, and patch-set preview, apply and undo give the same bodies over the API as in evaluation-3. The
browser was not opened: no frontend file and no body changed.

### Overall: FAIL

### Change Requests

1. `SchemaUnit.discardingStates` must leave the unit as if the check had not run: every byte of the discarded states goes back to the POOL (`surrender`, not `giveBack`), `stateBytes`
   returns to what it was, and `largestBrief` is restored to its value before the check. Red first, through the assistant's apply route with a wide source: rename, Output over it and create over it,
   in both orders of each pair, applied as by the direct route, and the pool empty afterwards. Size the source so that its kept state plus its list exceeds the pool (as 656,710 columns do of 352 MiB).
2. `PatchSetSourceStates.charge`: make the charge while list and copy both live at least 1.10 x their measured size for short names too, for example `parsed = max(heldBytes + saveBytes - copy, 60 B x columns)`.
   Add names of 4 and 8 characters to the check beside the other coefficients (`SchemaChargeEstimateSpec` was extended for the copy alone).
3. Design D7 and `changed-files.md`: say what the "two lists" loss really is. Beside a Sleeper-sized rename a second edited source is refused from about 75,000 columns, not only a
   second Sleeper-sized one (a 200,000-column one was refused in my run). Name it, the SQL case and the 422 in the PR.

### Critical Path

This is the last FAIL the budget of 3 allows. Change request 1 decides it: it breaks the usual way a user applies a patch set, for one source and with no load. The fix is a few lines
in one method, with one spec. Requests 2 and 3 are one line and two sentences. Nothing else is open: the direct routes, undo, the list, the analyses and the heap are all in order.
Recommendation for the human: grant one narrow round for exactly these three, then re-check only the assistant's route, the short-name charge and the suite. Do not accept the change as it is.

### Non-blocking Suggestions

- Commit the suite summary of the final commit to `evidence/`.
- `PatchSetApplyResolvers.scala`: a space is missing in the import (`DataSourceId,OutputKind`).
- To name in the PR, as before: concise analyze, `validate-expression` and the Output check do not charge the lists their steps derive; an ordinary page of 200 sources costs about 44 ms more
  than main; an undo of a Sleeper-sized rename needs about 950 MiB.

Evidence, in `.concertino/runs/HEL-2239/evidence/` of the main checkout: `evaluation-4-orders-head.txt` (also has the assistant's outcomes on this commit), `evaluation-4-assistant-main.txt`,
`evaluation-4-assistant-1fdfbed15.txt`, `evaluation-4-heap.txt`. "main" there is commit 0e6ee710d (main 4d3988e12 plus test files only).
