## Evaluation Report — EVAL_CYCLES=0 (evaluation-2.md)

Second evaluation, after the owner added scope. Reviewed `3e00e389d5d17aa4de59e9721a459d4af38acda3`, live base `4d4928e4192e669ba82ceb0681f54f4bbe3b9b1a`. `evaluation-1.md` covers the code up to
`7f70e1a4d`; this one covers `7f70e1a4d..HEAD`. The merge from main changes only `concertino.config.json`.

### Phase 1: Spec Review — PASS

- Scope note 1, "Keep the first row" adds every row while a key column has never had a value: done and seen live. PASS.
- Scope note 2, approved texts, the wording for "Keep the first row" matched to the rule: page and `texts.md` agree word for word. PASS.
- Scope note 3, the fourth webhook test case may meet a closed connection: done in its own test-only commit `e16ea8e6d` (one file). PASS.
- The original criteria still hold, "Keep the newest row" included.
- Spec delta, design, proposal, schema text, README and the API contract document all say the new rule; no sentence of the old one is left in them. `openspec validate --strict` and `check:schemas` pass. `CONSTRAINTS` is empty.
- `changed-files.md` says itself that mutations 11 and 13 belong to the state before the scope note and prove nothing now. Correct.

Issues: none.

### Phase 2: Code Review — PASS

All gates were called through `run-gate.sh` on this HEAD. The frontend gates did NOT answer REUSED (the merge changed the code), so they ran:

| Gate | Result |
| --- | --- |
| lint, format, build | passed |
| test | 14,757 frontend and 1,452 root tests passed |
| backend-test (whole suite, once, under the lock) | 1,625 suites, 17,296 passed, 0 failed, 27 canceled as before; `gate-logs/backend-test-1798750301446-2484700.log` |

- The rule no longer looks at `keep`: one condition fewer in `appendRows`, still under the source lock. With `first` a whole delivery can only be left out once every column is seen, so no value goes uncounted.
- Backend tests: 2 of the 3 `first` cases were red before the code; the third is a guard. Mutation 14 fails the guard and the last-value case, mutation 15 the last-value case.
- Page tests: 8 red before the code. The dropped assertion for "first" stated the old rule. "New rows are compared with the stored ones." now goes with the sentence before it.
- `WebhookSigningSecretBodySpec`: only "5,000 chunked bytes" moved to `closable`. The five remaining strict Stripe cases and both GitHub cases are unchanged, and no other case uses `chunked`.
  The case still proves something. If the server answers, that answer is judged; if it closes with nothing sent, the route's own response is judged by the same checks (400, the fixed text, `no-store`, nothing of the body
  repeated or logged, nothing stored). A failed write is still a failure. In the raw probe run the plain case was answered both times, and the case with the database held was closed both times, so both paths ran.
- No source file is over 400 lines.

Issues: none.

### Phase 3: UI Review — PASS

Own servers, database `helio_hel2320`, a private headless browser, both themes at 1280 and 390 px.

- "Keep the first row" with one unseen column among several, with the only column, with two of three columns, and with a name of 1,000 characters: the approved text, no overflow of notice, group or page.
- "Stored rows" says "added twice", and "Repeats are recognised from" says "added again".
- Edit form with the saved columns: "added twice" for either choice, without "New rows are compared with the stored ones." With other columns: "left out" or "replace", with that sentence.
- Live: order 17 of shops A and B both stay with "Keep the first row", `leftOutRows` 0. After the name is corrected on the page the notice goes, a repeat of B/17 is left out (`leftOutRows` 1, still 2 rows) and order 17 of shop C is added.
- "Keep the newest row" still shows its text. No console error or warning and no 4xx or 5xx.

Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-2320/evidence/.concertino/scratch/HEL-2320/eval/` (`ui4.log`, `r2-*.png`).

Issues: none. The awkward pair of sentences for "Keep the first row" that `evaluation-1.md` mentioned is gone.

### Overall: PASS

### Notes, not change requests

- `edit3.py` and `edit4.py` in the lane's scratch folder edited the planning documents by script. The lane rules ask for Write/Edit. I read the resulting documents and found nothing wrong in them.
- One more throwaway user is recorded in the run's fixtures for teardown (four in all).
