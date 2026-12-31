## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed on `af938f13137316de97321c4841cffbea70cabbbb` plus the untracked change folder. Read only; no test or probe was run, every conclusion is from reading the code.
`prior-reports.sh` answered `READY count=0`.

### What I verified (with evidence)

The rule that decides deletion holds. I found no way it deletes a row that is kept today: D3 only adds a case in which nothing is taken out.

- **The fault is real.** `RowKeyHash.of` gives a filled/unfilled mix one hash and only an all-empty row the zero key; `RowKeyDecision` with `Last` removes every stored match.
- **Same transaction and lock.** `storeWebhookDelivery` runs `lockSource` (`FOR UPDATE`), then `planOf`, then `append`. No isolation level is raised on this path, so the statement after the lock sees
  what the first writer committed. The two-deliveries claim (D3) holds.
- **Old facts cannot be used under a new key.** `WebhookPlan` holds the row key and `sameParseAs` compares the whole plan, so a delivery parsed under other columns answers `Changed`. A key set A, B, A again leaves names that fit A.
- **Settings write.** The marker (config, state, newest payload) is checked under the lock. Every delivery that adds a row inserts a payload, so names gathered outside the lock cannot miss one. `priced` writes `shape` before
  `writeHashes`, so the names are not overwritten if they are written there, as D2 says.
- **`first` that leaves out a whole delivery and writes nothing (D3).** Correct: an equal hash means the stored row has a value in the same columns.
- **`holds` false in `store` resets the state.** Harmless: an append inserts before it takes out, and the trim never drops the newest payload, so a source with rows never becomes empty in this mode.
- **`ColumnMerge.violation`** reads only struct and map paths; the new field cannot cause a refusal. Names are at most 10 of 1,000 characters (`RowKey`), and pass `storableText`.
- **HEL-2279** calls `AppendPolicy()` without arguments (`DataSourceSqlSyncOps.scala:130`), as the planner notes say.
- **`first` loses rows that are not repeats.** True today, confirmed in `RowKeyDecision`; left alone on purpose, and the page says so.
- **`texts.md` rows 1 to 6** cover every combination and are each true for the state they are shown in. The removed notice is covered.
- **"What counts as a value"** comes from `RowKeyHash`'s own pass; no second rule.

What fails is on the other side: the page and the API can say something untrue (1, 2), the spec contradicts itself (3), and one acceptance criterion is narrowed without saying so (4).

### Stated selection criterion

For the reading of "has had a value" (D1): "A row is never deleted under D1 that is kept today." and, against "no stored row has one now", "the owner sees a column that worked: the ticket's "Must not"."
For the place (D2): "no migration".

### Verdict: REFUTE

### Change Requests

1. **D4: the API can name a column of the old key after a change of key.** `WebhookIngestTokenService.status` reads the config in one transaction (`owned` -> `findByIdOwned`) and the row state in a second (`webhookTokenStatus`).
   D4 takes the key's columns and `seen` without saying from where. If the key changes from `[order]` to `[shop]` between the two reads, `seen` is `{shop}` and the answer lists `order` as never filled, which is false; the page
   then shows a false warning until it is loaded again. Specify that the key columns and `keyColumnsWithValue` (and the row count for "holds rows") are read by ONE statement: the summary statement in
   `DataSourceWebhookOps.webhookTokenStatus` can join `data_sources` for the config. Name this in tasks 1.4 and 3.4 or 3.5.

2. **D5, task 3.8: the page can warn about a column that is no longer in the key.** `WebhookDuplicatesPanel.save` keeps the old status when the read after a successful save fails; today its `catch` clears the notice for that
   reason (`setNoneHaveKey(false)`). Under "a notice for as long as the API lists a column" and "the notice follows the status, not the save", an owner who corrects `shpo` to `shop` and whose status read fails keeps seeing
   `the key column "shpo"` and "every new row is added", beside "Key columns: shop, order". The same stale list would also turn the repeat sentence into "added twice". Specify that the page uses only listed columns that are in the
   source's present `rowKey.columns` (none when there is no key), in the one pure function that both the notice and the two sentences use, with a jest case for a save whose status read fails.

3. **Spec: the MODIFIED "Form and page say what a repeat does" contradicts itself, and D5 does not say which sentence changes.**
   - It now demands "added twice" while the newest row is kept and a column has never had a value, but still demands without exception: "With "newest" and the setting off they SHALL say that a repeated delivery can put an older state
     back and point to the setting" and "With "newest" they SHALL say that newest means the last to arrive". D5's way (treat as a source without a key) drops both. Add the exception to those two sentences.
   - `repeatText` is shown in two places on the page: the "Stored rows" group (`WebhookDeliverySection.tsx:130`) and the open edit form (`WebhookDuplicatesPanel.tsx:219`). The requirement covers "the form ... and the page"; D5 says
     only "the repeat sentence". With the form opened and nothing changed, it would say "its rows replace the ones with the same key", which is untrue then. Say what the edit form shows when the draft's columns are the
     saved ones and one has never had a value, and when they differ (a new name cannot be known before saving), and make the spec match. Cover the unchanged draft in task 3.8.

4. **AC 1 is narrowed without saying so.** The ticket: "When a key column has no value in any stored row or in a new delivery, the page names that column." Under D1 a column that had a value once, whose filled rows are all gone
   and which new deliveries do not fill, has no value in any stored row or new delivery and is NOT named (Non-goals, last line). The ticket's title sentence says "has never had a value", so D1's reading is defensible and I do not ask
   for another one. But the acceptance table only says "page and API name the column". State there that AC 1 is read as "has never had", what is therefore not named, and why, and have it go to the driver with the texts so that the
   difference is seen before the build is judged against the ticket.

### Non-blocking notes

- D1 says both "until the columns are set again" and "Setting other columns does". Saving the same columns starts nothing again (`WebhookSettingsWrite.hashes` answers `Keep`). The spec should say "until other columns are set".
- D3 "Hashes are stored as always" needs care: `keptOf` stores `row_keys` only when there is a decision (`decision.flatMap(_ => batch.facts.rowKeys)`). Adding without a decision would silently store NULL, and those rows would
  never be replaced later. Test 3.2 catches it if it checks that the piled-up rows are replaced by a later row, as written; keep that assertion.
- Risks, roll-out line: "it never deletes a row" is true of the new code reading a lost list, not of the older instance, which replaces as today for as long as it serves. Reword it; the flag is off, so nothing follows from it.
- A source that has a key and holds no rows shows "its rows replace the ones with the same key" although a mistyped name would add them. The name cannot be judged then; acceptable, but list it as a known limit.
- Text 2 can be read as "no row has both". "in the key column "shpo" or "ordr"" says it without doubt. For the owner's text approval.
- A `{}` in a key column counts as a value under HEL-609's rule, so one such row ends the protection for a key that names an object by mistake. This follows from "do not add a second rule" and is covered by the "one stray value" risk.
- No browser test: agreed. The faults above are visible to jest and to a real-database test.
