## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed: `f04ea8af6ddc06c3ec94aa623d65879b7da4b37f` against `187364658` (base resolved live). The code is that of `e641f095d`; the last commit is reports only.

### What I verified (with evidence)

**Records.** All eight `merged-full-*` logs: 16,774 tests, 0 failed, on `e641f095d`; the hashes match `records.jsonl`. The 27 cancelled tests are gated measurements that have nothing to do with this change. The `m-*` records exit 0, except the
mistyped `m-mcp`; `m-mcp-types` replaces it.

**Spot check** (`skeptic-spot` in the gate records): `V176WebhookRowKeysNonSuperuserSpec` and `WebhookDedupeCapacitySpec`, 8 of 8 passed.

**Random test against my own model of the feature, on the running app.** 23 sources with 28 steps each: deliveries of 0 to 4 rows whose key values were 1, "1", 1.5, blanks, letter case, `false`, null, missing, 2^53 and 2^53 + 1, arrays, and text with
`\"],[{`; ids that repeat or are absent; and changes of key columns, row to keep and skip setting in between. Every source matched the model in: rows, their order, all counters, `row_count`, `byte_count`, and the stored hashes, which equalled hashes computed
afresh from the stored rows. No mismatch. Both runs stopped at the app's general request limit (my script's pace), not at a wrong result; only the 23 finished sources are counted.
Refs: `/home/matt/Development/helio/.concertino/runs/HEL-609/evidence/.concertino/scratch/HEL-609/skeptic/model-1.log`, `model-77.log`.

**Races, cap, signatures** (`full.log` beside them):
- 20 deliveries at once with one id: 1 stored, 19 counted. One key, newest: 1 row, 19 replaced. One key, first: 1 row, 19 left out. Both settings off: 20 rows and no `dedupe` block.
- Full store of 10,000: a known key drops nothing; a new key drops exactly one.
- Stripe: a wrongly signed request with `evt_1` is 401 and does not block the real `evt_1`; after `evt_2` ("paid"), `evt_1` again leaves "paid" in place.

**Code read in full:** the append, the settings write, the ingest path, hash, decision, cutter, V176, and arming. The id claim, counters and rewrites share one transaction, and a refusal rolls all of it back. The config, state and newest payload are checked again under the source lock. The late
memory claim goes into the same hold that `releaseAll` gives back.

**Acceptance criteria**

| AC | Evidence |
| --- | --- |
| 1 overlapping deliveries, both choices; reusable | model runs; `appendRows` takes a batch and a policy and names nothing of webhooks |
| 2 configurable, documented, tested | form, page, `PATCH`; README and API skill; `WebhookRowKeyEditSpec`, `WebhookRowKeySpec` |
| 3 bounded check | one statement reads the hashes, one hash-map pass; 10,000 against 10,000 measured at 16 to 30 ms |
| 4 repeat with the setting on | above, own system and Stripe live; GitHub in `WebhookRepeatSignedSpec` |
| 5 tests | present, at backend and jest level; no browser test added, which fits the test rules |
| 6 compatible | both off: 20 of 20 added, no hashes, texts word for word the old ones; existing webhook specs unedited apart from lists |

**The driver's four conditions**
1. Met. D6 shows planned and corrected limits side by side with the reason; the figures match the raw lines (1,744 and 902 MiB of WAL, 38.5 MiB of heap).
2. Met in the docs: API skill, connector README and `docs/feature-flags.md` give 17 MiB, 30 a minute and 500 MiB a minute. The PR text does not exist yet and still owes it.
3. Met. 56 MiB against a measured 38.5 MiB (1.45 times); deliveries over the pool get `503` with `Retry-After`, and a key set after admission is covered. I re-ran those tests.
4. Met. Before-and-after runs show no difference without a key; with "first", no stored row version changes and the reservation is the default one.

**UI.** I looked at page, edit form and add-source form in dark and light at 1280 and 390 px: no overflow, and 0 console errors in the completed 390 px run. The 1280 px views were taken in a run that stopped later (the Add source button was not found in time, and the same step passed on the next run), so for console errors
there I rely on evaluations 1 and 2. The fields use the shared inputs and tokens and fit the sections around them. The texts I read for own system (skip on) and GitHub (newest, skip off) are true, and I checked the full table in `webhookRepeatText.ts` against the code's behaviour.

### Verdict: CONFIRM

### Non-blocking notes
- **A typing mistake in one of several key columns is not pointed out.** With `customer` and a mistyped `ordr_id`, all rows of one customer have the same key, and "newest" replaces them. This follows the spec ("Part of a key is missing") and the pipeline step, and the page counts the replaced
  rows. But the notice "Check the column names" only appears when no key column has a value. Naming key columns that no stored row has would catch it. Worth a follow-up before the flag goes on.
- The 17 MiB is write-ahead log only; the table grows by about as much again until vacuum (1,583 MiB per 100). The README and `feature-flags.md` say "write-ahead log", the API skill says only "database writes". The PR text should name both.
- After a change from "first" to "newest" the page still shows the old "rows left out" beside "rows replaced". That is as designed (counts restart with the columns), but could puzzle someone.
