## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed: `e264fc5ede57df053a42df0f7d36a6fc16dcbf3a` against `af938f13137316de97321c4841cffbea70cabbbb` (`origin/main`, resolved live).

### Phase 1: Spec Review — PASS

Issues: none.

- Every acceptance criterion and owner decision (Dec 28, 29, 31) has code and a test. Purge case: `DataSourceSqlSyncOps.applySync` takes rows out only when rows were read at the last value.
- Tasks 1.1 to 6.1 match the diff. 6.2 (the full backend suite) is open by the orchestrator's order and is not a finding.
- C1 is honoured: the MySQL/MariaDB spec runs against a real server, is cancelled without a server program and fails when `CI=true`.
- Schemas, the API contract skill, the connectors README and the docs were changed with the code. No scope creep. No new browser test.
- Texts on screen match `texts.md`. The five singular forms added after the approval are marked there, as are the two API-only refusals.
- V180 is still free: `origin/main` has not moved since the base.

### Phase 2: Code Review — PASS

Issues: none blocking (see the suggestions).

What I ran myself:

- Spot check, green: `SqlSyncServiceRaceSpec`, `SqlSyncMySqlSpec` (real MariaDB, nothing cancelled), `SqlSyncSettingsRoutesSpec`.
- A new probe, not kept as a test: 60 random histories against the real service and store. Each mixed inserts with shared values, changes to the newest rows, start over, query edits that keep the rows, and syncs, with row caps 1 to 6 and store limits 4 to 12. The stored rows were compared with the rows expected from the table's history. All 60 matched: no row lost, doubled or skipped, and the waiting flag was off at the end. 35 tests in total, 0 failed.

What I did not run: lint, typecheck, jest and the 160 targeted backend suites. By the orchestrator's instruction I rely on the executor's report for those on this commit. No gate was recorded with `run-gate.sh`.

What I read closely:

- **Order of events.** The sync's write checks owner, mode, query, column and `sync_version` under the source lock, in one transaction. Clearing keeps the state row and raises the number, so an old read can't be written after a start over plus a new first sync. After a second loss the store is used only if it has synced.
- **Who can write.** `SqlSyncService.sync` has two callers, a real run and the owner's refresh. The engine has no write path. State and start over filter on the owner in the query as well as by RLS. An editor gets `404`.
- **Token and TLS.** One shared rule. It is applied to the source as read before the check connects, and again on the locked row. Specs cover `403` before any write and `409` on the race.
- **`replace` and webhook sources.** `SqlRowReader`'s hooks default to nothing, `appendRows` with `takeOutNewest = 0` takes the old branch, and the webhook preview was only split into methods. The one behaviour change is the intended `BIGINT UNSIGNED` read.
- **Deliberate faults.** The committed fault runs I opened (no lock, dry run syncs, route guards, column guard) fail in the tests they are meant to prove.

### Phase 3: UI Review — PASS

Issues: none.

Own Playwright script on its own browser: light and dark, 1280 and 390 px, source page, edit form and add form, on seeded rows in `helio_hel2279`.

- No sideways scrolling and no page errors. Console errors were the expected `400` of a refused save, and `429`s in the last pass from my own rapid page loads.
- Start over by keyboard: focus goes to Cancel, Escape returns it to the button, and after the removal it goes to the "Stored rows" group. The `DELETE` answered `204` and the page then said that nothing is stored.
- Edit form: arrow keys move the choice, a changed query raises the question with "keep" chosen, another column raises the confirmation with the number, and Escape returns focus to Save.
- A query with `LIMIT` was refused on the real server with the approved text and nothing was removed. The corrected query with a new column was saved, the rows were removed and the unreachable database was reported.
- Limit: the egress guard refuses loopback databases, so a sync from the browser against a live database was not possible. The route specs cover that. The inferred columns in the add form were answered by the script.

### Overall: PASS

### Change Requests

None.

### Non-blocking Suggestions

None of these changes behaviour. I would fix 1 to 3 before the one full backend suite, so that it runs on the final code.

1. Missing spaces:
   - `DataSourceSqlSettingsOps.scala:67`: `now.query!= readWith.query|| now.syncMode`
   - `DataSourceWriteOps.scala:108`: `s.config.tlsMode))DBIO.successful`
   - `CreateSourceEnvelope.scala:141`: `source,now`
   - `SourceConfigEditService.scala:294`: `String ="This source changed`
   - `PipelineRunService.scala:151`: `support,terminal`
2. Two comments are no longer true, since the owner approved the texts on Dec 31: `SqlSyncMessages.scala:3` ("proposed, awaiting the owner") and `frontend/src/features/sources/types/sqlSync.ts:1-2` ("proposed, awaiting the owner").
3. `texts.md`: a blank line splits the two API-only rows from the refusals table, so they don't render as part of it.
4. `useSqlStoredRows` ignores a failed read of the sync state. If it fails, a changed query is saved without the question. The rows are kept, which is the safe default, and the "Stored rows" group beside the form shows the read error.
5. No workflow file mentions MySQL or MariaDB, so the MySQL spec depends on the CI runner's preinstalled server. If it is missing or cannot start, the spec fails visibly. Look at that spec first in the first CI run.
