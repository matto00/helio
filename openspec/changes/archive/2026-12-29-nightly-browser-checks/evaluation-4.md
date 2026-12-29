## Evaluation Report — EVAL_CYCLES=1 (evaluation-4.md)

Reviewed commit 5613d1a32fd7f4c7a34176c5b13b60f5f50403f6. This round reviews the diff since 06b8fc203: the fix for skeptic-final-1.md. No workflow, `e2e/`, `package.json`, frontend or backend file changed.

### Phase 1: Spec Review — PASS

The rule is: a red run is filed only by its own run link; with no open ticket one is created, also on the same date; an open ticket gets at most one comment per UTC date. Spec, design D7, the docs and the comment in `tickets.mjs` say the same, and the old sentences ("the same day adds nothing") are gone.

I probed the real ticket step against the fake Linear with my own script. Output: `.concertino/runs/HEL-2306/evidence/evaluation-4-probe.txt`.

| Case | Result |
| --- | --- |
| Same date, first ticket closed, another run red | second ticket; reading that run again adds nothing |
| Same date, ticket open | one comment; a third run that date adds none; the next date adds one |
| That third run again, after the ticket was closed | a new ticket, so it is not lost |
| Run number that starts with the other's, both orders | two different runs |
| Lost answer on create and on comment (dropped, 500, cut-off 200), write applied or not | exactly one ticket or comment each time, also with an older closed ticket of the same date |
| Link rewritten as `<url>`, `[url](url)`, `[url](<url>)` | recognised |
| `red.json` missing twice for one run, then readable | one ticket. The run link also removes the wrong-date duplicate noted in evaluation-1 |

### Phase 2: Code Review — PASS

- **Linear query.** I ran the validation again against Linear's public schema with the changed `holding` query: all five queries valid, the variables accepted, and the misspelt control refused.
- **Red first.** `evidence/selftest-red-skeptic1.txt`: 100 passed, 7 failed before the fix.
- **Recorded runs on exactly this code** (REUSE for each, logs read): `selftest:nightly` 107 of 107, mutations 77 of 77 shown red, `lint`, `format:check`, `check:openspec`, `check:test-rules`.
- The deleted-ticket note of the final review is fixed too, with a case and a mutation.

Issues: none.

### Phase 3: UI Review — N/A

### Overall: PASS

### Non-blocking Suggestions

- If Linear replaced the link's text by a title (`[some title](url)`), the run would not be recognised, and a closed ticket would be followed by a new one on each start. Nothing suggests that Linear does this to a bare link sent through its API. After the merge, with the planted failure: read back the `Run:` line of the first real ticket, and re-run the `tickets` job once. It must say "this run is already recorded".
