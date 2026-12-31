## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed `3e00e389d5d17aa4de59e9721a459d4af38acda3` against the live base `4d4928e4192e669ba82ceb0681f54f4bbe3b9b1a`.

### What I verified (with evidence)

**Acceptance criteria**

| Criterion | Evidence |
| --- | --- |
| Page and API name the column | `DataSourceWebhookOps.webhookTokenStatus` reads config, list and row count in one statement. Seen live: `shpo`, then `shpo` or `region` after an edit, gone after the first value |
| Rows added while a column never had a value, both choices | `DataSourceRowAppendOps.appendRows`: `unseen` leads to `keepAll`. Model run below |
| Replaced or left out as before once all have had one | Same place, same `RowKeyDecision`. Model run below |
| Must not: a column only sometimes empty | Names only grow until the columns are set again. Guard tests for both choices; mutation 2 turns the `last` one red, mutation 14 the `first` one |

The first criterion is read as "never had a value", so a column whose filled rows are all gone is not named (design.md, disclosed to the driver). It agrees with the "Must not".

**Wrongly lost rows.** An independent model of the spec, run against the live server and database: 6 sources, 132 random deliveries and key edits (null, missing, empty text, `false`, `17` against `"17"`,
repeats inside a delivery, both choices, changed columns and order). After every step the stored rows were compared by SQL, and the listed columns after every third.
0 differences; 152 rows rightly replaced or left out, 49 deliveries while a column was unseen. Positive control: the same run with the old rule in the model gives 108 differences.
Script: `/home/matt/Development/helio/.concertino/runs/HEL-2320/evidence/.concertino/scratch/HEL-2320/skeptic/model.cjs`.

**Races.** The state is read after `lockSource`, and a delivery is parsed again if the key, `keep` or paths moved (`sameParseAs` compares the whole plan). A settings write is refused when the newest payload or the config moved, so a
delivery stored between hashing and writing is hashed on the next try. The only delivery that moves nothing stores no row. Live: 20 deliveries of 20 shops with the same order at the same moment as a key correction: all 200, 20 rows, every payload with
hashes, both columns recorded. The two-instance test goes red under mutation 4 (state read before the lock).

**Untrusted names.** Only names from the owner's key (at most 10, checked by `RowKey` as storable) enter the list, always as bound parameters.

**Texts.** The six approved texts match the code word for word. Read live for an empty source, unseen, the open form with the saved columns, two missing, and after the first value; each was true.

**UI.** Dark 1280 px and light 390 px looked at (`skeptic/dark-1280.png` and `skeptic/light-390.png` in the same evidence folder), and two of the evaluator's. The existing notice style is reused, no overflow, no console message.

**Tests.** The red runs and mutations 1 to 10, 14 and 15 name the tests they should. 11 and 13 are void since the scope note, and `changed-files.md` says so.
The changed old case in `WebhookRowKeySpec` still asserts one replacement, large numbers kept apart, and `{}` as no value.

**The loosened test (`e16ea8e6d`).** One file. `mayClose` is newly set only in `chunked`, whose only use is "5,000 chunked bytes". An answer that arrives is judged as before; only a close with nothing sent makes the test judge the
route's own response, by the same checks. A failed write still fails. The four declared-length and stalled Stripe cases beside it, "a chunked body that stalls", and both GitHub cases stay strict. Nothing else is loosened.

**Gates.** lint, format, test and build answered from this code: 1,452 root and 14,757 frontend tests passed. Spot check: `SPOT-CHECK PASS build`. The backend suite was not run again, as told; its log
`backend-test-1798750301446-2484700.log` shows 17,296 passed, 0 failed, 27 canceled, 1,625 suites, exit 0.

Rows I created: three users in `helio_hel2320` (`11ccfc97-3485-4f91-a9f4-f7e5fae81a1f`, `64e5b29b-0e15-4289-bc69-b9ce7a9506f6`, `2f3f0e78-035d-4d4e-b511-f7d6e1b3aa22`) and the UI probe's user
`dd2e8723-6ae0-4132-b155-6b6b08090f3f`, four in all, each recorded for teardown. Servers stopped. No code was changed.

### Verdict: CONFIRM

### Non-blocking notes
- One stray value in a mistyped column ends the protection for good, and rows are then compared without it as before. That follows from the ticket's words ("has had a value") and is disclosed in design.md.
- While the source holds no rows, the page still says that a repeat replaces rows, also for a mistyped name. Disclosed; the notice comes with the first row.
- `tasks.md` 4.2 is still unticked, though the evaluator and I have now done it. Tick it before archiving.
