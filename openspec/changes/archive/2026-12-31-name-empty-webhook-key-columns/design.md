## Context

Checked on `af938f131`. `RowKeyHash.of` hashes an empty key column as a fixed tag; only a row with NO key column filled is keyless. So under
`[shpo, order]` the rows `{shop: A, order: 17}` and `{shop: B, order: 17}` share a hash, and `RowKeyDecision` with `last` takes the stored one out, and with `first` leaves the new one out.
`appendRows` runs in the delivery's transaction with the source row locked. `source_row_state.shape` is a JSON column, read under that lock on every
append and rewritten whenever rows are stored. Setting a key parses and hashes every stored row outside the lock, then writes under it if the
source has not moved (HEL-609 D7).

## Acceptance criteria

| Done when | Here |
| --- | --- |
| page and API name the column | D4, D5. Read as "has never had a value", the words of the ticket's first sentence and of its second criterion. NOT named: a column that had a value once, whose filled rows are all gone and which new deliveries leave empty. It is a real name, not a typo, and the "Must not" keeps it working as today. Sent to the driver with the texts |
| rows are added while a column never had a value (`last`, and by the owner's scope note `first`) | D1, D3 |
| replaced as today once all have had one | D1, D3 |
| Must not: a column only sometimes empty | D1: once seen it stays seen; the hash and the decision do not change |

## Decisions

**D1. "Has had a value"** means: since the key's columns were last set, a row stored at that moment or received afterwards held a value in the column. What a value is stays
`RowKeyHash`'s own rule, taken from the same pass: present after flattening and not null; empty text, `false` and `0` are values; `{}` is what it is there. Once
true, it stays true until other columns are set, also when the rows that held the value were dropped by the cap or replaced.

- Not "no stored row has one now". A sender that stops filling a column would switch replacing off on the day the last filled row is dropped, up to 10,000
  rows later, though the owner sees a column that worked: the ticket's "Must not". That reading would protect little: the rows compared without the column in those 10,000
  rows were already replaced. A row is never deleted under D1 that is kept today.
- Not "ever in the source's life", which the column list could answer (`inferred_schema` minus `untyped`): it would call a name good because of rows long
  gone, and a `replace` source does not record its null-only columns.
- Changing only `keep` does not start it again. Setting other columns does, as it does the row counts. Order counts as another key, as for the hashes.

**D2. Where it is kept: no migration.** One more field in the `shape` JSON, `keyColumnsWithValue`, a sorted list of names (a subset of the key's at most 10 columns).
`StoredShape` gets it as a set, empty by default. Names, not positions: if it ever disagrees with the config, a column counts as never filled and rows are added.
- Setting the columns: `hashStored` already hashes every stored row; the same pass gives the names. `KeyHashWrite.Replace` carries them and the write puts them into
  `shape` in its own transaction, under the lock and after the marker check. Rows the cap has already skipped do not count.
- A delivery: the parse gives the names filled in its rows (`IncrementalFacts`, beside `rowKeys`). They are for the key columns of the plan, which is checked
  again under the lock.
- Removing the key removes the field. A switch to `replace` removes the key, and the next replacing delivery the state, as today.
- `WebhookPlan` does not carry it: a new value must not make another delivery parse again.

**D3. The decision** is taken in `appendRows`, under the lock: `seen = state ∪ this delivery's`. With either `keep`, if a key column is not in `seen`, every incoming row is stored
and none is taken out, repeats inside the delivery included; rows without any key are counted as today, `replacedRows` and `leftOutRows` do not move. Their hashes ARE stored: `keptOf` stores them only when it is given a decision, so this is a `Decision` that keeps all rows, not the absence of one. Otherwise
`RowKeyDecision` runs as today, on the whole delivery: a delivery that brings the first value already replaces or leaves out. `seen` is written with the state in the same statement as today.
- When `first` leaves out a whole delivery, which it does only once every column is seen, nothing is written: every value it held is in a stored row with the same key, so it is in `seen` already.
- `AppendPolicy` takes the `RowKey` in place of its `keep`, since the columns are needed. The state is read once, before the decision, and handed to `store`.

**At the first value** stored rows are not looked at again. Repeats that piled up stay. They are stored with "no value" for that column, so rows that do have a
value there never match them; a later row that is empty there and equal in the rest replaces all of them (`last`) or is left out (`first`), as for any column that is sometimes empty.

**Two deliveries at once**, on one or two instances: the source lock orders them, and the second reads the state the first committed.

**D4. API.** `dedupe.keyColumnsWithoutValue`: the key columns not in `seen`, in the key's order. Sent only when there is one AND the source holds rows (an empty
source says nothing about a name). The key's columns, `seen` and the row count come from ONE statement: the summary query of `webhookTokenStatus`, which also LEFT JOINs `data_sources` for the config (a source deleted meanwhile must not fail the read). The config read earlier by
`status` is not used for this: a key changed between two reads would list a column of the old one. Of `shape` only that field is read. The sender's answer does not change.

**D5. Page.** In "Duplicates", outside editing, a notice for as long as the API lists a column. It replaces "None of the stored rows has a key. Check the column names.", shown
only right after a save and only when every column was empty: the new one covers that case. One pure function gives the columns to name: those the API lists that are also in the source's present `rowKey.columns`, none without a key. The
notice and the sentences below all use it, so a status that could not be read again after a save names no column the owner has just corrected.
While there is such a column, whichever row is kept, the repeat sentence (in "Stored rows") and the "Repeats are recognised from" sentence speak as for a source without a key, with their existing words; the "older state" and
"last to arrive" sentences go with it. In the open edit form the repeat sentence speaks so while the draft's columns are the saved ones, whatever its `keep`, and "New rows are compared with the stored ones." is left out on that same condition; with other columns it says what the settings do once each has
a value, as today, since a new name cannot be judged before it is saved. The owner approved the texts on 2026-12-31 (`texts.md`).

**D6. Cost.** While a column is unseen, a delivery neither reads the stored hashes nor rewrites a payload, so HEL-2315's worst case (17 MiB of writes for a small delivery)
cannot happen then. Otherwise it costs what it costs today plus one set union and at most 10 names in a JSON value that is written anyway. Setting a key and parsing look up the same values once. Measured before and after on a
full store (10,000 rows; 8 payloads of 2 MiB), task 4.1: lock time and write-ahead log not above today's beyond noise, and the status answer.

## Risks / Trade-offs

- [Repeats pile up while a name is wrong] → the owner's choice; the page says so. The cap still holds, so older rows are dropped sooner.
- [One stray value ends the protection: a sender fills the mistyped column once] → what the ticket asks ("has had a value").
- [A key set before this release has no list] → it counts as no column seen: the first delivery adds instead of replacing or leaving out, and names what it does not fill, until a value arrives or the
  columns are set again. The flag is off for every tier, so no user has such a source.
- [During a roll-out an older instance rewrites `shape` without the field, and replaces as today while it serves] → a lost list only makes the new code add. The flag is off.
- [A source with a key and no rows still says "its rows replace the ones with the same key"] → a name cannot be judged before a row arrives; the notice comes with the first one.

## Migration Plan

None. Rollback: the old code ignores the field.

## Planner Notes

Self-approved: the field in `shape` (D2); nothing listed for a source without rows (D4); the old notice is replaced, not kept beside the new one (D5). No browser test: the rule is
visible to a backend test with a real database, the texts to jest; layout is looked at in the running app. Shared with HEL-2279, kept small: `DataSourceRowAppendOps.scala`, `DataSourceProtocol.scala`, `StoredRows.scala`,
`.claude/skills/helio-api-contract/SKILL.md`; its calls use `AppendPolicy()` without a key, so they compile unchanged.
