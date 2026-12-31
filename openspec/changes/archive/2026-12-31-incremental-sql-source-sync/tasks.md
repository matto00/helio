# Tasks

## Standing Constraints

- [C1] MySQL behaviour is proved by a spec against a real throwaway MySQL or MariaDB server on a free loopback port: skipped where no server program exists, failing in CI if it is missing there. No new library without asking.

Each group: tests first; the red run is saved whole by the runner as `evidence/red-<n>.txt` and committed before the code, then the code. A guard that is green from the start is shown failing by a deliberate fault.

## 1. Pure parts

- [x] 1.1 `SqlCursorQuery` (D5) and its spec: both dialects, trailing `;` and comments, `LIMIT`/`OFFSET`/`FETCH` at the top and nested, wrapped parentheses, quoting, unbalanced text, two columns of one name, session escape modes
- [x] 1.2 `SqlCursorValue` (D4): classes, canonical text, compare, bind, refusals; spec with microseconds, long numbers, offsets
- [x] 1.3 Config, payload, codec, create rules (D1) and their specs; `replace` sources round-trip byte for byte

## 2. Store

- [x] 2.1 V180 (D7) with a non-superuser spec on the real chain; `EmptyClusterList`, `RlsPolicyGuardSpec` and the dev-data teardown list if they ask for it
- [x] 2.2 `appendRows` takes rows to take out (D6); the sync's write transaction, clearing, state read, marker check (D3.4, D8) in files of their own; specs for the tail across payloads, trim, digest, types kept, purge case
- [x] 2.3 The whole-config write leaves sync keys alone (D8), with the two-edits race red first

## 3. Sync

- [x] 3.1 The read (D3.2, D4) on one connection and one deadline, typed cursor beside each row; against real PostgreSQL
- [x] 3.2 A real MySQL or MariaDB spec (C1): types, microseconds, bound values, unsigned `BIGINT`, a decimal column that became an integer one, the clock-change hour (also with a JVM zone other than UTC), derived-table limits, duplicate names. No existing process or port is used; the server is stopped by its own handle
- [x] 3.3 `SqlSyncService` (D3): claims held until the write ends, retry, refusals. Specs: failed write, killed connection, two services on two pools with writers, clearing in between, start over plus a new first sync during a slow one, empty table then rows, newest row deleted and nothing newer, a first sync that leaves older rows (nothing is waiting), catching up, a value that fills a read, row cap 1, the waiting flag off again after the last sync and after the waiting rows were deleted, one value too often
- [x] 3.4 Called from a real run and from refresh only (D2); secondary sources; disabled steps; editor's run; a table of every read path that must not write, each proved
- [x] 3.5 Engine reads the store; source preview shows the newest rows; `moreRowsWaiting` through stats, record, wire, notice, schemas, helio-mcp types (D10). Count stored rows of an incremental SQL source where `LiveScheduleFacts` and `PipelineCostInputGathering` count a webhook's

## 4. Routes and settings

- [x] 4.1 Create, PATCH with `clearStoredRows`, `GET sync-state`, `DELETE stored-rows` (D8); owner-only specs, token, audit entry with key names only; columns after a create and a query edit, a new column that is empty in the sample and later holds numbers included; a token that weakens TLS together with a sync setting (403, nothing stored, no connection; 409 on the race); schemas; API contract skill
- [x] 4.2 Merge `origin/main` when HEL-2330 is in, and check D9 with a test

## 5. Frontend and docs

- [x] 5.1 Form, edit form, source page (D12, `texts.md`), jest for every rule and text; no browser test (each fault shows in jest or a backend spec)
- [x] 5.2 connectors README (an index on the column, UTC on MySQL, numbers that start again from 1), `docs/`, `docs/dev-data-teardown.md` where it lists the tables
- [x] 5.3 Measure and record: lock time, WAL and heap of a sync with nothing new, one new row on a full store, a cursor column without an index, and one value filling the store; a 5 s schedule for 100 syncs
- [x] 5.4 Look at form, edit form and page in both themes at 1280 and 390 px

## 6. Final

- [x] 6.1 Files over about 400 lines split; lint, types, format, schema drift, OpenSpec checks
- [x] 6.2 One full backend suite on the final backend code (17,429 passed, 1 failed: the inventory of 403 answers did not list `SqlSettingsEdit.scala`; fixed in the test only, that spec then passed)
