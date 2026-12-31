## Why

A webhook source can recognise a row by several key columns. When one name is mistyped, rows are compared by the others only, and "Keep the newest
row" then deletes rows that are not repeats: order 17 of one shop replaces order 17 of another. The page never names the column. `webhookSource` is off
for every tier; this is settled before it goes on.

## What Changes

- While a key column has never had a value, a source with a key adds every row: "Keep the newest row" replaces none, "Keep the first row" leaves none out (the
  owner added the second on 2026-12-31).
- Once every key column has had a value, rows are replaced or left out as before. A column that is only sometimes empty works as before.
- `GET /api/data-sources/:id/ingest-token` lists such columns (`dedupe.keyColumnsWithoutValue`).
- The page names them for as long as it is so, and says what happens to new rows meanwhile. This takes the place of the notice shown only right after a
  save. The sentence on repeated deliveries says "added twice" meanwhile.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `incremental-append-dedupe`: what a key does while one of its columns has never had a value, and what page and API say then.

## Non-goals

- The size of the writes a replacement causes (HEL-2315).
- Repeats stored while a column had no value: they stay until a row with their key arrives, as after any change of key.
- A warning for a column that had a value once and no longer has.

## Impact

Backend: the row hash, the append under the source lock, the settings write, the status answer. Frontend: the "Duplicates" group and the repeat
sentence. One optional response field and its schema. No migration.
