## Skeptic Report: final gate (round 1, skeptic-final-1.md)

Reviewed commit: a7436ce120b67f0ce95c114f7cae2df48c55e55d. Diff base: 6d65d76c9 (resolved live).

### What I verified (with evidence)

**Acceptance criteria**

| Criterion | Evidence |
| --- | --- |
| Query, row cap and the other harmless settings editable in the app, API and helio-mcp | `WarehouseSourceConfigEdit.scala`, `EditSourceSettingsWarehouse.tsx`, `updateDataSource.ts`; real saves of all three lane sources through the running app stored the new values |
| No billed read without the user asking | `reinfer` uses `describeFor` (dry run or `tables.get`); a Snowflake edit has `describe = false`. Request log of real saves: first press of "Save settings" on a query or table sends nothing; BigQuery then sends one PATCH and no refresh; Snowflake one PATCH and one refresh, after the confirmation; a row cap edit one PATCH |
| Read-only checks hold on an edit | Real `PATCH` calls: `DELETE`, two statements, `EXPORT DATA`, `CALL`, `USE ROLE`, `SELECT 1; DROP TABLE t` all `400` |
| Messages advise the row cap again | `SourceReadLimits`, `SnowflakeMessages`, `FileSourceMessages`; `isMessage` knows the new text |

**The key stays put.** 28 real `PATCH` calls. Project, location, dataset, `clientEmail`, account, user, role, warehouse, private key and
fingerprint are each a `400` that names the field (three of them sent beside an editable key); the remaining fixed fields are pinned by
`WarehouseSourceConfigEditRoutesSpec`. Also refused: `credentialId`, another case (`ProjectId`), query to table and
back, and table names with a dot, colon, slash, `*` or `%`. A Snowflake database name is accepted with a quote in it, as on create; it goes out
as a JSON field (`SnowflakeStatements.scala:174`), never into SQL. A hash over the stored configs was the same after I undid that one accepted edit.

**Deliberate faults of my own, each restored.** Backend: `warehouse` made editable, and an edit that uses create's inference: 10 of 26 tests fail.
Clean: 26 pass. Frontend: a refresh on the first press (7 fail), the double-click guard removed (1 fails), a kept outcome not dropped (1 fails).
Clean: 198 pass in 16 suites. One fault survived, see note 1.

**Cost texts.** Compared with what a refresh does. BigQuery query: a dry run, then the query with `maximumBytesBilled` 1 GiB. BigQuery table:
`tables.get` and `tabledata.list`, no query. Snowflake: `LIMIT 0` on the warehouse. All three texts are true, and all are on the page before a
request goes out, in both themes at 1280 and 390 px. The free-of-charge sentence for a BigQuery edit is true of a dry run and of `tables.get`.

**Other kinds.** The REST, SQL, GCS and S3 paths of `EditSourceSettings.tsx` and `EmptySchemaAffordance.tsx` differ from main only by dispatches that do
nothing for them; `onClose`, `rebase` and the confirmation text are as before. GCS and S3 pass their old key set to the shared body.

**Merge 03c772f90.** Its tree equals `git merge-tree` of its two parents, so no hand edit and no lost side.

**Gates.** lint run fresh: exit 0. format, test (1,451 and 14,686 passed) and build reused on this code. Full backend suite: 17,024 passed, 0 failed, 27
canceled, 1,609 suites, exit 0. `git diff e27846f9b HEAD` holds only `frontend/src/features/sources/` and the change folder, so I accept it for this
commit. I did not use `--spot-check`, because it could have chosen the backend suite I was told not to start; the fresh runs above stand in for it.

**UI.** Captured 56 states (`look.out`) and read eight of them, the SQL form among them. Same read-only block, controls, spacing, buttons and banners; light and
dark match; no sideways scroll; no console errors beyond the forced failures. A double-click on "Save settings" or "Re-read columns" sent nothing in
any state. A failure keeps the typed text.

### Verdict: CONFIRM

No text needs the owner before a merge.

### Non-blocking notes

1. The guard against a second read in `columnReadsSlice.ts` (`begin`: return `null` while one runs) has no test: with the line removed all 198 tests
   pass. The disabled buttons and the closed confirmation hold the rule today and are tested. One case in `columnReadsSlice.test.ts` would pin it.
2. The "Save and re-read" confirmation does not set `ignoreRepeatClicks`; only "Re-read columns" does. A double-click misses it today because it opens 10 px
   below "Save settings" on Snowflake at 1280 px. Setting it for the two billed kinds is one word.
3. "Refresh source" (a source without columns) still reads on its first press and states no cost, and so does "Preview". Both are as on main and count as
   the user asking, but the sentence "no first press of a button can cause a billed read" holds only for the edit form.
4. `changed-files.md` lists `EditSourceSettings.rowCapNotice.test.tsx` as changed; it is not in the diff.
5. Not provable here, and the PR must say so: whether a live BigQuery dry run returns the columns. The other case is handled and tested.
