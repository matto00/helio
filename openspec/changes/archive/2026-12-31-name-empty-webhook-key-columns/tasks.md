Red first: each behaviour's failing run is saved whole by the runner as `.txt` in `evidence/` and committed before its implementation.

### 1. Backend

- [x] 1.1 `RowKeyHash.ofRows` also answers the key columns that had a value, from the same pass, over the rows not skipped; `IncrementalFacts`, `StoredShape`, `WebhookShapeCodec` carry the names (D1, D2)
- [x] 1.2 `AppendPolicy` takes the `RowKey`; `appendRows` reads the state once under the lock, decides by D3, stores `seen` with the state
- [x] 1.3 `KeyHashWrite.Replace` writes the names into `shape`; `Clear` removes them; `WebhookSettingsWrite` gathers them while hashing (D2)
- [x] 1.4 `dedupe.keyColumnsWithoutValue` in the status answer, key columns, names and row count from ONE statement (D4); `webhook-token-status-response.schema.json`
- [x] 1.5 Docs: `domain/connectors/README.md`, `docs/feature-flags.md` if it says otherwise, `.claude/skills/helio-api-contract/SKILL.md` (`docs/feature-flags.md` says nothing to the contrary and is unchanged)

### 2. Frontend

- [x] 2.1 The field in `webhookSourceConfig.ts`; one pure function for `texts.md`; the notice in `WebhookDuplicatesPanel` in place of `noneHaveKey`, long names break anywhere
- [x] 2.2 One pure function: listed columns that are in the present key; the notice, the repeat sentence ("Stored rows" and the edit form) and the "Repeats are recognised from" sentence use it (D5)

### 3. Tests (cheapest level; extend the existing HEL-609 specs; written red before 1 and 2)

- [x] 3.1 Real database, `last`, `[shpo, order]`: order 17 of two shops both stay, also inside one delivery; the API names `shpo`; `replacedRows` 0; `rowsWithoutKey` counts as before (red)
- [x] 3.2 A column that gets its first value: that delivery replaces, piled-up repeats stay, a later row empty there replaces them all (red where it can be; otherwise a guard with a mutation)
- [x] 3.3 Guards, each failed by a mutation: a column only sometimes empty replaces as before; so does one whose filled rows were all dropped by the cap
- [x] 3.4 Setting the key on stored rows names the column at once; a skipped row's value does not count; changing `keep` keeps the list, other columns start it again, removing the key clears it; the status never lists a column that is not in the key it answers for (key changed between the two reads of `status`)
- [x] 3.5 At once: two instances each bring one column's first value, and afterwards both columns count; a delivery parsed before the first value was stored and written after it replaces. Each failed by a mutation
- [x] 3.6 REPLACED by 5.1 (the state before the scope note): `first`: the list is right and rows are left out as before (guard; its run is the evidence for the question to the owner)
- [x] 3.7 The answer with the field, and without it for an empty source, validates against the schema
- [x] 3.8 jest: every row of `texts.md`; the notice stays after a reload; a save that corrects the name and whose status read fails names nothing; the sentences of 2.2, the edit form with the saved columns and with others included
- [x] 3.9 Existing tests that expected a replacement under a never-filled column are changed on purpose and named in `changed-files.md`

### 5. Owner's scope notes of 2026-12-31 (red first where it can be)

- [x] 5.1 `first`: order 17 of two shops both stay under `[shpo, order]`, also inside one delivery; `leftOutRows` 0; rows are left out once every column has had a value, from the delivery that brings the last one (red); task 3.6's case changes with it
- [x] 5.2 `appendRows`: the rule no longer looks at `keep`; docs (README, skill, schema text) say the same
- [x] 5.3 Page: the final `texts.md`; the repeat sentences for either `keep`, the edit form included, where "New rows are compared with the stored ones." is left out on the same condition (red)
- [x] 5.4 HEL-2337's fourth case, "5,000 chunked bytes", joins `closable`, its slow-database case included; it sends all chunks and the end mark in ONE write, since only a reset while reading is accepted and a failed write stays a failure; the class comment and the one on `closable` say four; no other case loosened; its own test-only commit

### 4. Proof

- [x] 4.1 `measurements.md`: D6 before and after, with a throwaway spec that is not committed
- [x] 4.2 The page looked at in both themes, 1280 and 390 px, one name of 1,000 characters included (evaluation-1.md, evaluation-2.md)
