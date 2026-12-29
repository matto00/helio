## Context

Checked on `556bfecd2`. `webhook_payloads` (V170, V172) holds one compact JSON array per delivery. An append runs in one transaction under
`lockSource`; a delivery is parsed before it, under a `WebhookPlan` that is compared again under the lock (three tries, then `503`). A stored row never
changes its flattened shape (HEL-606 D4). Rows are trimmed oldest first by rows, bytes and heap price. Only webhook sources have `incremental`.

**Owner's answers, 2026-12-28, relayed by the driver:** (1) same key: "Both, start on newest"; (2) the same delivery twice: "A setting, off at first",
for GitHub, Stripe and own systems alike; (3) no value in the key column: "Add it and count it". Driver's reading: do not block or change "newest" without
the skip setting, but say plainly that a repeat can then put an older state back. Driver decisions: no key chosen by default, left-out rows do not use the
cap, changing a key removes nothing, only hashes are stored, the pipeline step's key rules, except that two different numbers are never equal.

### Acceptance criteria

| AC | Here |
| --- | --- |
| 1 overlapping deliveries | met for `last` and `first`; what HEL-2279 and HEL-2280 reuse is in D13 |
| 2 key configurable, semantics | met; no key is chosen at first |
| 3 bounded check | met: one pass over at most 10,000 hashes per delivery, tested and measured on a full store |
| 4 webhook redelivery | met, when the setting is on |
| 5, 6 tests, compatibility | met |

The owner moved two lines to HEL-2279 and HEL-2280 on 2026-12-28, after this was planned: a real overlapping re-sync, and the cursor column as the default key.

## Decisions

**D1. Config.** `rowKey: {columns: [..], keep: "first"|"last"}` and `skipRepeatedDeliveries: true` (stored and answered as absent when off). Both only with
`syncMode: incremental`, else `400`. `columns`: 1 to 10 different names, each 1 to 1,000 characters and storable, as flattened (`data.object.id`); they need not
exist yet. `keep` is required: the API has no default, the form starts on `last`. `PATCH` accepts any of `syncMode`, `rowKey` (`null` removes it) and
`skipRepeatedDeliveries`. A switch to `replace` removes both settings, sets `row_keys` to NULL and deletes the remembered ids; naming a setting in the same patch is `400`. A
key on `replace` rows would mean nothing, and one kept but idle would have to be rebuilt later unseen. The switch's confirmation says that the settings go too, and is also
asked when no row is stored but a setting is on.

**D2. The key of a row** is computed from `JsonFlattener.leaves` under the delivery's decided map paths, so a column name means what it means in a pipeline. Each
column gives a tagged, length-prefixed value: null or missing (one tag, as the step: both are `null`); boolean; number, as unscaled value and scale after
`stripTrailingZeros` (1 = 1.0 = 1e0, zero is zero); text, unchanged (letter case and blanks count, "" is a value, "1" is not 1); an array or map column as its
compact text, tagged as text, because that is what the step compares. The key is the first 16 bytes of SHA-256 over the source id and these values. A row whose
columns are ALL null or missing has no key: 16 zero bytes. Hashes are computed after the text has been read back, so a number that cannot be stored stays the `422` it is
today, never an exception.

Differences from the step, listed in the docs: (a) rows with no key are kept and counted, never one row; (b) numbers are compared exactly. The step compares
what the engine holds, a `Double`, so ids above 2^53 that differ in the last digits are one there. Here that would lose a row for good.

**D3. V176**, additive, constant defaults only (no rewrite), no data DML:

```sql
ALTER TABLE webhook_payloads ADD COLUMN row_keys bytea;   -- 16 bytes per row of `rows`; NULL: the source has no key
ALTER TABLE source_row_state
  ADD COLUMN left_out_rows bigint NOT NULL DEFAULT 0, ADD COLUMN replaced_rows bigint NOT NULL DEFAULT 0,
  ADD COLUMN rows_without_key bigint NOT NULL DEFAULT 0, ADD COLUMN repeated_deliveries bigint NOT NULL DEFAULT 0,
  ADD COLUMN deliveries_without_id bigint NOT NULL DEFAULT 0, ADD COLUMN repeats_known_since timestamptz,
  ADD COLUMN last_unchanged_at timestamptz;
CREATE TABLE source_delivery_ids (data_source_id text NOT NULL REFERENCES data_sources(id) ON DELETE CASCADE,
  id_hash bytea NOT NULL, n bigint NOT NULL, PRIMARY KEY (data_source_id, id_hash), UNIQUE (data_source_id, n));
```

The table gets RLS ENABLE and FORCE, the owner policy and the `helio_privileged` grant as V170's. Hashes sit on the payload row, not in a table of keys: RLS,
deletion, the trim and "goes with its rows" then hold without new code, and the check reads what the trim's scan already walks. A key table would answer a
one-row delivery faster but would write and later delete 10,000 index entries for a full one.

**D4. The decision** is one pure function, `RowKeyDecision(stored, incoming, keep)`: a hash map over the stored keys (ignoring `skipped_rows` and keyless rows),
then one pass over the incoming ones. `first`: an incoming row whose key is stored, or came earlier in the same delivery, is left out. `last`: every stored row with an
incoming key goes, and of the delivery's own rows with one key only its last stays. The survivor keeps its own place in the order, as in the step. Cost: O(stored +
incoming), at most 10,000 of each. Nothing about it is specific to webhooks.

**D5. The append** (inside today's transaction, source row locked, plan re-checked; the plan now also holds the key and the setting):
1. Setting on: no id gives `deliveries_without_id + 1` and goes on; else insert the id's hash `ON CONFLICT (data_source_id, id_hash) DO NOTHING`. Nothing inserted means a repeat: count it, stamp
   `last_unchanged_at`, commit, no payload, no run. A later refusal rolls the id back. Keep the newest 10,000 ids per source.
2. Key set: read `(seq, skipped_rows, row_keys)`, decide. If no incoming row stays, count, stamp, commit: no columns merged, no `422`, no run.
3. Otherwise merge columns as today (with all the delivery's columns, left-out rows included: the list may only grow, and it was inferred before the lock), cut the
   left-out rows from the text, insert, take the replaced rows out, trim, write the counters.

An empty delivery behaves as today and its id is not recorded.

**D6. Rows are really taken out**, not marked. A payload with no row left is deleted. Otherwise its text, keys, `row_count`, `byte_count` and `heap_bytes` are rewritten
and `skipped_rows` becomes 0. So the read, the trim, the counts and the preview need no change, and a replaced row uses none of the three limits, exactly. The text
is cut by a scanner over the compact JSON (strings, escapes, brackets) without parsing; the kept rows' text is unchanged byte for byte. The new price is
`textClaim(new) + (heap_bytes - textClaim(old))`: the last part is the repeated-name share, which only shrinks. A NULL `heap_bytes` stays NULL (its price follows
`byte_count`).

**Cost.** The size of a rewrite follows the STORED payload, not the delivery. Ordinary: a bulk load of up to 2 MiB, then single updates, each rewriting that one payload. Worst: eight 2 MiB
payloads and a small delivery with one key from each rewrites 16 MiB. At the limit of 30 deliveries a minute that is about 480 MiB of text a minute for one source, against 60 today, and
it takes no large upload to cause it. Many payloads of two or three rows, each losing one, are the other bad case: thousands of small rewrites. So texts are read and written back in batches of at
most 2 MiB (or one payload), in `seq` order, each batch as ONE statement.

**Correction after measuring (2026-12-28), not the original plan.** The bar as planned was passed in four cells (task 6.1, `measurements.md`). The driver
ruled `accept-measured-cost` (the driver's ruling, not the owner's): the build stays, no rows are marked, and the limits below are corrected. The planned limits are kept
beside the corrected ones.

| Bar, one CPU, full store | Time under the lock (median) | WAL per 100: planned, corrected | Table with TOAST after 100, no vacuum: planned, corrected |
| --- | --- | --- | --- |
| one-row payloads, one event replaces one row | 50 ms | 5 MiB (unchanged) | + 5 MiB (unchanged) |
| ordinary: one 2 MiB payload, one event replaces one row | 150 ms | ~~120 MiB~~ 250 MiB | ~~+ 120 MiB~~ + 230 MiB |
| worst: 8 x 2 MiB, one key from each | 1 s | ~~900 MiB~~ 1,800 MiB | ~~+ 900 MiB~~ + 1,650 MiB |
| 5,000 payloads of two rows, one key from each | 1 s | ~~100 MiB~~ 950 MiB | ~~+ 100 MiB~~ + 300 MiB |

Why the planned limits were wrong: 120 and 900 MiB came from data that compresses (HEL-606's 87 MiB of WAL for 100 deliveries of 2 MiB); ids, hashes and
encrypted values do not, and then a rewrite writes its full size. 100 MiB left too little room for 5,000 row rewrites per delivery, which write about 3 to 9 MiB
of WAL each delivery whatever the data. The lock times were never passed.

The stated worst case: one small delivery can cause about 17 MiB of database writes, at up to 30 a minute per source, so about 500 MiB a minute. It must be settled
before `webhookSource` goes on. The alternative that was not taken: mark replaced rows and cut a payload only once half its rows are marked or when a size limit
would otherwise drop a live row. It writes far less for large payloads, but the read, the counts, the preview and the trim must then all know about marks.

**Memory.** The rewrites are covered by the delivery's parse reservation, held until the write ends, with a floor of 56 MiB when the source keeps the newest (planned as 16 MiB; corrected 2026-12-28 to at least 1.25 times the highest measured peak of 38.5 MiB, rounded up to 8 MiB, `measurements.md`). The floor is decided
from the config read at admission, since the reservation comes before the plan. If the plan that is about to be written with keeps the newest and the floor was not reserved (the key was set in between), the
difference is claimed first, without waiting; when the pool has no room the answer is the busy `503`. The extra claim is released on every
exit, a failed write included.

**D7. Setting or changing the key columns** hashes the rows already stored, so new rows are compared with them; the stored rows themselves stay, duplicates included. As
HEL-606 D7: outside the lock read the store, claim its price from the rows pool, hash one delivery at a time under the stored shape; then one transaction under the
lock checks that the marker (config text, state, newest payload) has not moved, else starts again, at most three times, then `503`. Every change of stored rows
comes with a new newest payload, so the marker sees it. The patch is laid over the config read in the SAME try, so two edits at once cannot undo each other. Changing only `keep`
rewrites no hash. Removing the key sets `row_keys` to NULL. Setting or changing columns starts the three row counters again; `rows_without_key` starts at
the number of stored rows without a value in them, which shows a mistyped name at once. A payload with NULL `row_keys` (an older instance wrote it) is treated as rows without a key: its rows are never matched, and no counter includes them.

One patch may switch a `replace` source to `incremental` AND set a key. A source that still has its state row (switched back and forth with no delivery between) uses that shape. Otherwise the rows are hashed under the map paths the switch's own pricing finds (`priceStoredDelivery`),
and price, shape, hashes, config and state are written in the one transaction. Turning the skip setting on always starts from an empty id list and sets
`repeated_deliveries` and `deliveries_without_id` to 0. `rows_without_key` also counts rows the cap has since dropped, so the page words it as rows received, not rows stored.

**D8. Delivery ids.** The scheme says where the id is: GitHub header `X-GitHub-Delivery`, Stripe the body's top-level string `id`; a token source `Idempotency-Key`. Exactly one
header line, trimmed, 1 to 255 characters; anything else is "no id". Stored as SHA-256 over source id and id.

Ids are remembered only while the setting is on, so deliveries from before are not known; `repeats_known_since` says from when, and the page says what happens to a repeat of an
earlier one. Turning it off deletes them. They outlive their rows on purpose: with `last`, an event whose row was replaced must still be known, or a repeat would bring its
old state back. GitHub redelivers for 3 days, Stripe retries for 3 and can be told to resend for up to 30; 10,000 ids are 5.5 hours at the limit of 30 a minute and 7 days at one a
minute. The page states the number.

Who can use an id to BLOCK a real delivery: Stripe nobody, it is inside the signed body. GitHub's header is not signed, so the holder of a captured, validly signed request could send it under an id
GitHub has yet to use, a random GUID they would have to guess. For a token source, only a holder of the token, who can already push every row out. Senders that share a token must use ids that
cannot collide (UUIDs); the page says so. An unverified request never reaches the check.

Who can get PAST the setting: the holder of that captured GitHub request, by sending it under any new id. With "newest" it puts an old row back, without a key it is added again. That risk exists today
(README "Replays") and stays. The setting recognises the sender's own repeats; it is not protection against replays, and no text may say it is.

**D9. The answer to the sender does not change**: `200 {rowCount, receivedAt}`, `rowCount` being the rows received. A count of what was new would let the holder of a write-only
token ask which keys are stored.

**D10. Locks.** Unchanged order: users, source row, credential, then payloads, state and ids, all under the source lock. One hazard: `markWebhookRunArmed` updates many payload rows
WITHOUT the source lock, in no fixed order, while an append may now rewrite any of them: a deadlock would fail a delivery. It takes the source row lock first. If the payload
it arms was already replaced it marks nothing, and the newer payload's own arming marks all earlier ones. A pipeline run reads one statement under MVCC and takes no lock.

**D11. Status and texts.** `GET .../ingest-token` adds `dedupe {leftOutRows, replacedRows, rowsWithoutKey, repeatedDeliveries, deliveriesWithoutId, repeatsKnownSince?,
lastUnchangedAt?}`. It is sent while either setting is on, and also afterwards while `lastUnchangedAt` is set, so that a past delivery is not relabelled when the settings are
turned off. The page shows each count that is not zero while the setting it belongs to is on.

"Received, nothing new to add":
- Signed source: exactly when `lastResult` is `stored` and its time equals `lastUnchangedAt` (the write stamps both with the delivery's time, as it does for `lastDelivery`). An empty delivery after a repeat has
  another time and stays "Received, no rows".
- Token source: it has no `lastResult`, and today its "Last delivery" line shows the last STORED delivery, an empty one not at all. That line stays; when `lastUnchangedAt` is later than
  it, a second sentence says "A later delivery, received <time>, added nothing new."

What a repeat does, one function from (sender, key, keep, skip):

| key | skip | text after "If Stripe retries an event that was already stored," |
| --- | --- | --- |
| none | off | "its rows are added twice." (today's) |
| `first` | off | "its rows are left out if their keys are still stored." |
| `last` | off | "its rows replace the ones with the same key, which can put an older state back. To prevent that, turn on Skip repeated deliveries." |
| any | on, signed | "it is skipped. The last 10,000 deliveries are remembered." |
| any | on, own system | "it is skipped if both carry the same Idempotency-Key header. The last 10,000 deliveries are remembered. A delivery without that header is treated as new." |

The setting's hint for an own system names the header, asks for a new unique value (a UUID) for each delivery and the same value when one is sent again, and the example request shows the header while the setting is on. With a
key and the setting off, add: "Rows without a key are added twice." With `last`: "The newest row is the last to arrive: an event that arrives late can put an older state back."
Left-out and replaced rows do not mark a run as partial: the source holds every key it was sent.

**D12. UI.** One presentational `DedupeFields` (key columns, keep, skip toggle) used by the form (only while "Add to the existing rows" is chosen) and by a new "Duplicates" group on the
page with Edit, Save and Cancel. Key columns are a text area, one name per line (a name may hold a comma; blanks around a line are cut and empty lines ignored), with a per-service example (`data.object.id`). The radio group appears once a name is
entered. After saving, a page whose stored rows all lack a key says so. Existing shared inputs and tokens only.

**D13. For HEL-2279 and HEL-2280:** `appendRows` takes a batch and a policy (key, keep, delivery id) and lives in its own trait with nothing of webhooks in its signature; a pulled sync is
one batch with `run_armed = true` and its rows' hashes. They add a default key and a watermark; the decision, cutting, hashes, counters and RLS stay as they are.

## Risks / Trade-offs

- [A sender that delivers out of order leaves an older state as "newest"] → stated on form and page; ordering by a column is not offered.
- [A one-character typo in a column name] → rows are still added, and the page shows how many have no key.
- [The lock is held longer while texts are cut] → D6's bar, measured.
- [During a roll-out an older instance stores rows without hashes] → treated as rows without a key (never matched), though no counter includes them; the flag is off for every tier.
- [During a roll-out any config edit on an older instance writes only the three keys it knows, which removes the settings and leaves `row_keys` and ids] → harmless: setting a key hashes every row again, and
  turning the setting on starts from an empty list.
- [A name with a blank at either end cannot be typed on the page] → the API takes it; the count of rows without a key shows the mistake.

## Migration Plan

V176 only. Tested on the real chain as a non-superuser under FORCE RLS. Re-check the number on `origin/main` before the merge. Rollback: drop the table and the columns; sources then add every row.

## Planner Notes

Self-approved: rows cut rather than marked (D6); 10,000 ids; 10 key columns; settings removed by a switch to `replace`; unchanged sender answer (D9). HEL-2281 lands first and edits
`SourceConfigEditService` and `SourceConfigs`: this change moves the webhook part of the edit out into its own file, so the overlap stays small. No browser test: every rule is visible to a backend
test with a real database or to jest; layout is checked by looking at the running app.
