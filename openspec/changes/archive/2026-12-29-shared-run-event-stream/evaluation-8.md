## Evaluation Report — EVAL_CYCLES=3 (evaluation-8.md)

Reviewed commit: 947a9058c631467a26194a5cd79a46ae3ae7b1af. Judged: the change since 342eae899 (held-back streams). The rest stands as reviewed in evaluations 1 to 7.
E = `/home/matt/Development/helio/.concertino/runs/HEL-2276/evidence/.concertino/scratch/HEL-2276/e8/`.

I had not seen this fault in my earlier rounds: I checked what happens when a stream is refused or drops, not when it opens and says nothing.

### Phase 1: Spec Review — PASS
- One product file changed, `runEventStream.ts`; the rest is tests and notes. The new scenario in `panel-run-refresh` and the line in D8 say what the code does.
- The five points of `measurements.md`, "Held-back streams":

| Point | Checked against | Result |
| --- | --- | --- |
| a. accepted at the first `:` | code (the first byte is noted before any line is read), test, app | True. In the app 0.27 s from starting a run to the new row |
| b. swap and changed set: no false failure, no gap | code, two tests, and the real swap in the app | True. At 243 s the page opened the next stream first and dropped the old one 0.1 s later; a run right after it was on screen after 0.29 s, with one joint read |
| c. a slow connection is not left in the fallback | code, tests, and a slow line in the app | True. See "slow first load" below |
| d. 35 of 120 requests, 106 of 1,200 reads a minute | the raw lines in `held-results-5min.jsonl`, the bounds in the code | The figures agree (20 + 13 + 0.7, and the openings from the test); I did not measure again |
| e. at most 8 of 20 places for one tab | the test (8 in 270 s), raw line `maxOpenOnServer: 7` | True for a tab that stays on one dashboard. See the suggestions |

### Phase 2: Code Review — PASS
**Regressions looked for** (7 probes of mine on this commit, all pass: `E/evalHeld.test.ts.txt`)
- Sign-out while an opening is pending, and while the first byte is awaited: request aborted, nothing asked again, no timer left.
- Leaving while an opening is pending: the same.
- A late first byte on an opening that has been replaced: ignored; the stream still in use is not closed.
- An accepted stream lives on past both limits as long as a comment comes every 15 s (5 minutes tried).
- A renewal that is held back: the old stream is heard to its end, then the fallback reads.
- Abort races: the timer is cleared as soon as the request settles, and an abort after a replacement ends in the check for "still the current one".

**Tests.** The 9 new ones are right, use the fake clock and take well under a second; three runs of the fan-out and joint-read files: 181 of 181 each time. Six deliberate faults, each noticed: accepted at the headers; no limit for the opening;
no limit for the first byte; the fallback not ended; a limit of 15 s; the opening's timer not cleared (it would cut a healthy stream after 25 s). The shortened wait in `fallback.test.ts` (39 s) still covers the 30 s period it checks.

Gate records on this commit, read: lint, typecheck, format, test-rules exit 0; `affected-jest` 158 passed; `e2e-hel2269` 3 passed.

### Phase 3: UI Review — PASS (the normal case, as asked)
- One dashboard for 4 minutes over the real renewal: three runs on screen after 0.27, 0.29 and 0.31 s, no words, no console error, one stream at a time (`E/live.txt`, `E/app.png`).
- **Slow first load:** 10 pipelines with 30 panels over HTTP/1.1, 1.5 s delay and 15 KB/s. The stream was asked for 6.8 s after the click (renewed twice as cards arrived, as before), accepted, and never counted as failed; no `runs/latest` in 165 s.
  A line so slow that the request waits over 25 s three times would start the fallback; the page goes on trying and returns at the first byte.

### Overall: PASS

### Non-blocking Suggestions (notes only, no code)
- `measurements.md`: say that the wait of about 84 s starts again with **every dashboard the user opens** behind such a proxy, not only once per visit. My probe: after leaving a dashboard that had fallen back, the next one read `runs/latest` after 79 s, without
  words. The owner was told "after about 80 seconds", which can be read as once.
- Same place, point e: one tab can also use up the 20 places by itself, if the proxy keeps the server's requests open and the user changes dashboards every few seconds. It then says "Updates delayed", like the third tab.
- "From a finished run to the card took 17 to 28 s": those are the values that appeared. With a run every 30 s, 3 to 9 of 10 cards showed each single value; the others went on to the next one. The row "one change to every card" (10 of 10 within 50 s) is the better figure to quote.
