## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed: `d94ef6e5d1dd1938563d661492b857be1988b5b8` against `6240aa146` (base resolved live).

### Phase 1: Spec Review — PASS
Issues: none that block.

- The owner's three answers are built as given: both outcomes with "newest" chosen first, the skip setting off at first, rows without a key added and counted.
- Every acceptance criterion is met or its limit is stated (design, "Acceptance Criteria"). No default key exists because no pulled sync does.
- No migration but V176, no change to the row cap or a flag default. The spec deltas, schemas, API skill and connector README agree with the code.
- **D6's corrected record is honest.** Planned limits stay visible beside the corrected ones, the four passed cells are named, and the ruling is marked as the driver's. I matched the table against the raw lines: 232.8, 1,744.1 and 902.1 MiB of WAL per 100; 216.6, 1,583.2 and 275.2 MiB of growth; 38.5 MiB highest heap. "About 17 MiB" per delivery follows from 1,744 / 100.

### Phase 2: Code Review — PASS
Issues: none that block.

**Gate records (read, not re-run).** All 21 logs match their recorded SHA-256.
- Backend, 8 shards on `065c2a4a5`: 16,714 tests run, 3 failed, one each in shards 1, 3 and 6. The failures are the three inventory lists the executor named. `4f2c9399d` changes only those lists, and the re-run on it passed (190 tests).
- Jest 14,260 passed. Lint, type check, format, build, schemas, OpenSpec, Scala quality and test rules exit 0.

**Spot check of my own:** `WebhookDedupeCapacitySpec` and `WebhookDedupeRaceSpec` on the final code, 13 of 13 passed (`gate-records/eval-spot-1228-145632-680670.txt`).

**What I checked by reading and by probing the running app:**
- **Rows left out without a counter:** none found. Rows with `first`, with `last` (stored ones and the delivery's own), repeats and deliveries without an id are all counted in the same transaction. A refusal rolls the counts and the id back.
- **Key equality:** 1 = 1.0 and 1e2 = 100; "1" is not 1; `false` is a value; a literal `a.b` equals a nested `a.b`. Rows with `],[{\`, a control character and Japanese text were cut byte for byte.
- **Races:** 20 same-key deliveries at once with four settings changes in between all answered 200, and three rows were left. The re-check, the marker and the source lock are in the right places. Fault 5's note (the lock alone leaves the spec green) is disclosed.
- **56 MiB reservation:** `releaseAll` runs on every outcome, failures included; a late claim is added to the same hold.
- **Neither setting on:** a repeat with the same `Idempotency-Key` is stored twice, no hashes, no `dedupe` block. Existing webhook specs are unedited except the V172 column list.
- **Settings write:** hashes and price are worked out outside the lock, checked by the marker, retried three times. A rename does not write the config back.
- **File lengths:** the longest source file touched is 368 lines; new ones are at most 303.
- **Test rules:** no browser test added; the rules are covered by backend tests with a real database and by jest.

### Phase 3: UI Review — FAIL
Looked at in dark and light at 1280 and 390 px. No console errors in the completed run (dark 390, light 1280, light 390).

Issues:
1. A normal long key column name is cut off on a phone.
2. "Last delivery" gives the wrong number of rows once a key leaves rows out.

### Overall: FAIL

### Change Requests

1. **A key name is cut off on a phone.** `WebhookDuplicatesPanel.tsx` prints the key columns in a `.webhook-delivery__text` paragraph, which cannot break a long name. With the key `data.object.payment_method_details.card.three_d_secure.authentication_flow` at 390 px, the text is 439 px wide in a 300 px box and runs out of the card; the end cannot be read or scrolled to. A 300-character name does the same at 1280 px (2,100 px in 886 px), and names of up to 1,000 characters are valid.
   Fix: let this line break anywhere (`overflow-wrap: anywhere`, as `.webhook-delivery__url` in `WebhookDeliverySection.css` does, with `min-width: 0` or a full-width line if the flex column needs it). Check at 390 px with that name and at 1280 px with a 300-character one. No permanent browser test is needed.
   Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-609/evidence/.concertino/scratch/HEL-609/eval/keep/eval-1-key-name-clipped-dark-390.png`

2. **"Last delivery" states a wrong count.** On a source that keeps the first row I sent five rows, of which three were known. The sender got `rowCount` 5, but the page says "2 rows, received <time>" (`WebhookDeliverySection.tsx`, "Last delivery"; the same number in `SignedDeliveryDetails.tsx`, "Last stored delivery"). `lastDelivery.rowCount` is now what was kept, not what was received. `last` with repeats inside one delivery does it too.
   Fix: say what the number is, for example "2 rows added, received <time>", on both kinds of source while a key is set; leave the text of a source without a key as it is. Say in `webhook-token-status-response.schema.json` and the API skill that `lastDelivery.rowCount` counts the rows kept. Add a jest case for each.
   Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-609/evidence/.concertino/scratch/HEL-609/eval/keep/eval-1-last-delivery-2-of-5-light-390.png` and `eval-1-probe3.txt` beside it.

### Non-blocking Suggestions
- **Best done with the two above:** with "newest" and the setting just turned on, the page says "A repeat of an earlier delivery goes by the row key." I sent such a repeat and order 17 went from "paid" back to "pending". The general sentence about late events is on the page, but this line would be clearer as "...replaces the rows with the same key, which can put an older state back" (`last`) and "...is left out if its keys are still stored" (`first`).
- The form's Stripe example key is always `data.object.id`. With the row path `data.object`, which the form itself suggests, the column is `id`, so copying the example gives rows without a key. The example could follow the row path.
- D7 and the risks list say that rows stored without hashes by an older instance are "counted as rows without a key". They are treated so, but no counter includes them. Correct the sentence.
- The API skill says that the write cost comes "with a row key"; only `keep: last` has it, as the README says.
- `WebhookIngestTokenService.scala`: a space is missing after a comma in the import.
