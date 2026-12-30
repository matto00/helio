## Evaluation Report — EVAL_CYCLES=2 (evaluation-3.md)

Reviewed commit: 826c86e28f175126183fe11cdea84b860abeee88 (the change since d0011acce; the rest was reviewed in evaluation-1 and -2).
Not judged, as ruled: the load question (C4), the one full backend suite, the merge from main.
Raw output: `/home/matt/Development/helio/.concertino/runs/HEL-2276/evidence/.concertino/scratch/HEL-2276/eval3/`.

### Phase 1: Spec Review — PASS
Issues: none. The change request of evaluation-2.md is resolved: old rows always carry the hint, also right after a resize. `design.md` D11 states the rule.

### Phase 2: Code Review — PASS
- Gate records on this commit, read: lint, typecheck, format, test-rules exit 0; frontend jest 1450 suites, 14423 tests, 0 failed; `e2e-run5`
  76 passed, 1 skipped. No backend file changed since my spot check. All files are under 400 lines (`outputMetaCache.ts` 398).
- Which reads wait out a refusal, traced for each kind:
  - rows: only the refresh path's read may join at all, and it waits;
  - metadata, history, summary: re-reads are asked for in the same turn as the announcement, so they wait. The 60 s timer, the changed-columns
    re-read and history's delayed retry open the window in the same turn too;
  - insight: re-reads in an effect after the run, which now marks itself as a re-read (its test covers the wait and the repeat).
  - Reads made on mount go singly, or with the opening request; one that was collected into a batch that is then refused is taken out and sent at once.
- Overlap of a mount read and a waiting re-read, probed by me in jest: the mount is answered at once and its metadata is held; the later joint
  answer reaches only its own caller and doesn't replace it; history with a value held keeps it and asks nothing; a later history answer does land.
  Nothing is lost, and nothing stays pending.

### Phase 3: UI Review — PASS
Real backend and dev server, three cards (table, metric, chart), a run with a new row whose joint read is refused for 15 s:
- Resize 1280 to 390 and 390 to 1280, both themes: 1.2 s after it, the refresh time, "Updates delayed" and the old rows are all there; the summary went
  singly. The new row came 11.3 to 12.0 s after the resize, when the wait ended, and the words went. No console error.
- The same with the summary read failing (500), dark 390 and light 1280: the words show without a refresh time, in the line's own place on the phone
  and beside "3 panels" on the desktop, with no stray separator; the new row arrives.
- NOT reached in the browser: a refusal by the real general limit with a batch waiting. In my attempt the refresh got through before the limit was used up.
  The 429 came from the browser route in the cases above.

### Overall: PASS

### Non-blocking Suggestions
- While a metadata re-read waits and no older value is held (an Output edited just before the run), each mounting reader sends its own request:
  4 readers, 4 requests in my probe, instead of one shared. `fetchOutputMeta` and `loadHistory` test only whether the read waits in the batch, not whether
  the held promise is that waiting one. It is rare and correct, but it spends requests when the limit is short.
- If the mount read of the summary itself fails, the refresh time stays empty until the next run, although the repeated joint read may bring that summary:
  its answer goes only to the line that has left. A failed summary read behaved so before this ticket too.
