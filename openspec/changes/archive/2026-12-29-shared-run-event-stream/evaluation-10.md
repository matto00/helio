## Evaluation Report — EVAL_CYCLES=3 (evaluation-10.md)

Reviewed commit: c13b3405f4aa5e40bbf82662bc91796c3460c8a5 (PR #1630). Judged: the squash and archive, and the one commit on top. The rest stands as reviewed in evaluations 1 to 9 and the final review.
E = `/home/matt/Development/helio/.concertino/runs/HEL-2276/evidence/.concertino/scratch/HEL-2276/e10/`.

### Phase 1: Spec Review — PASS
- **Squash and archive changed no code.** `git diff a75285889 35e4c8998 -- . ':!openspec'` is empty (0 bytes; the same command against an older commit gives 59,850, so it can find a difference).
- c13b3405f touches only `e2e/hel2269-run-while-stream-opens.spec.ts` (2 lines) and `e2e/support/runRecords.ts` (one new helper). No product file.

### Phase 2: Code Review — PASS
**Is the cause proven? Yes.** CI failed in the second round of runs with "Pipeline-run rate limit exceeded". On the running app, 12 pipelines on one source and no manual run (`E/arm.txt`):

| Write | Pipelines with an automatic run waiting | Slots of the 10-a-minute run limit used some seconds later |
| --- | --- | --- |
| straight into the database, as the helper does | 0 | 0 |
| through the API, as the test did before | 12 | 10 of 10 |

So on a machine where 20 manual runs take over 5 s, the pipelines not yet run start by themselves and use the slots up. The executor's own red run shows the same error with automatic runs beside the manual ones (`run13-red.txt`). This is a fault of the test, not of the product.

**Does the test still show what it promises? Yes.** A card reads saved rows, and only a run writes those, so "North" can't come from the direct write itself. The page is open, watches all 20 pipelines on one stream, and each card must show its own "North"
after its own pipeline's run. No `429` and the request count are still checked. Only the way the source gets its new row changed, which the test never meant to test.

**Is the helper safe? Yes.** It is tied to the user the backend registered (`anchorUserId`), changes a row only in a source of that user, only the first one, and fails unless exactly one row was written. The value goes into the SQL without escaping, as ids do in the other
helpers; the only caller passes a fixed word.

**Will CI's database user be able to run it? Yes.** It goes through the same `psql` helper as `clearRunRateWindow`, which worked in the failed CI run. CI's user is the one the Postgres image creates (`POSTGRES_USER: helio`), a superuser, so the forced row-level security of
`dataset_rows` does not stop it. The statement uses nothing newer than CI's Postgres 16. Not run on CI by me; the PR's own run will show it.

**The two held tests.** They still write through the API, so an automatic run is armed there too. A race can't fail them: one pipeline, two manual runs, so at most three of ten slots; and an automatic run brings the same row while the stream is still held.
It is not that nothing can happen at the same time, but that it does no harm.

Gate records on this commit, read: lint, format, e2e-types, test-rules, e2e-hel2269 exit 0.

### Phase 3: the spec, run once by me — PASS
3 of 3 passed in 16.2 s (`E/spec.txt`); the twenty-pipeline test: 25 requests, 0 refused.

### Overall: PASS

### Non-blocking Suggestions
- `writeSourceRow`: escape a quote in `value` (`value.replace(/'/g, "''")`) before somebody calls it with other text.
