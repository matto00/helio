## Standing Constraints

- [C1] Secrets: the SECRETS rule of the brief, word for word, in every sub-agent brief. No `.env*`, no `.concertino.env`, no `.claude/settings.local.json`, no environment dump. A refused call parks.
- [C2] Local only: no push, no PR, no CI run until the driver gives the slot. No flag change, no change to `StoredRowsCap`, no migration other than V176, no other lane's branch.
- [C3] A source with no key and the skip setting off, and `replace` mode, behave byte for byte as before: existing webhook specs stay unedited, except where a test lists all config keys or columns.
- [C4] Red first: each behaviour's failing run is saved as raw runner output (`.txt`) and committed before its implementation. No verdict on speed without the measurement of D6's bar.
- [C5] Heavy runs only through `gate-run.sh`, one run per code version, at most 2 workers, `nice -n 19`, `nice -n 19 sbt -J-Xmx6g`, `HELIO_TEST_JVM_XMX=2g`, lane database `helio_hel609`.
- [C6] No row and no delivery is left out without a counter that the page shows. The sender's answer never says a key or id was known.

## 1. Pure parts (backend)

- [x] 1.1 `RowKey` config model, validation and codec (D1): `rowKey`, `skipRepeatedDeliveries`; ignored on decode unless `incremental`; specs for every `400`
- [x] 1.2 Key hash (D2): tables of equal and different pairs against `DedupeStep` on the same rows, naming the two allowed differences; a property test that a row's hash at ingest equals its hash from the stored text under the stored shape
- [x] 1.3 `RowKeyDecision` (D4): first, last, within one delivery, keyless, skipped rows, existing duplicates; 10,000 against 10,000
- [x] 1.4 Text cutter (D6): rows with nested brackets, escapes, quotes, non-Latin text; the kept text byte for byte; the price never below `heapBytes` of the new text

## 2. Store (backend)

- [x] 2.1 V176 (D3) with an RLS spec for `source_delivery_ids` and the new columns under the real roles, on the real chain; `EmptyClusterList` if it migrates to a chosen version
- [x] 2.2 `appendRows` into its own trait with a batch and a policy (D13); the decision, cutting, deleting emptied payloads, counters, order of steps as D5
- [x] 2.3 Delivery ids (D8): claim, repeat, roll back with a refusal, newest 10,000, forgotten when turned off
- [x] 2.4 Plan and re-check hold key and setting; `markWebhookRunArmed` takes the source lock (D10), with a deterministic deadlock test that is red without it
- [x] 2.5 Races: two same-key deliveries at once from two repositories; key change between parse and write; source deleted; mode switched; a run reading during a replacement (source deleted and mode switched are HEL-606's unkeyed specs, which pass unedited; no keyed copy of them)
- [x] 2.6 Order with cap and columns: full store and a duplicate; a delivery left out whole that would break the column limit; `last` that replaces everything stored

## 3. Ingest and settings (backend)

- [x] 3.1 Hashes and Stripe's body id from the parse; GitHub's and `Idempotency-Key` headers (exactly one line, 1 to 255); a number that cannot be stored stays `422`; the reservation's floor for `last`, and a key set after admission: the difference claimed, or busy when the pool is full (D6)
- [x] 3.2 Webhook config edit in its own file (D1, D7): patch over the config read in the same try, hashing stored rows under the rows claim, marker, three tries, `503`; two edits at once; create with settings; switch and key in one patch with a map path as key column, with and without a state row; a switch to `replace` clears `row_keys` and ids
- [x] 3.3 Status `dedupe`, `lastUnchangedAt`; the sender's answer unchanged
- [x] 3.4 Signed specs: Stripe and GitHub repeats in both positions of the setting; an unverified request with an id; a corrected delivery after a `422`

## 4. Frontend

- [x] 4.1 Types, service calls, `repeatText` (D11) with a jest table of every row for the three senders
- [x] 4.2 `DedupeFields` in the form; "Duplicates" group on the page: counts, edit, save, cancel, errors, focus, what is said about stored rows and earlier deliveries
- [x] 4.3 "Received, nothing new to add" by D11's two rules: stored, repeat, empty (T1, T2, T3) for both kinds; after the settings are turned off; the header in the hint and the example request; the switch's confirmation (on a token source the empty delivery is asserted in the backend spec: the page cannot see it)
- [x] 4.4 Look at form and page in both themes at 1280 and 390 px in the running app (review evidence, no permanent browser test)

## 5. Contracts and docs

- [x] 5.1 `schemas/sources/` (source response, create, patch, token status), API contract skill, seam specs; check `helio-mcp` for texts to change and say what was found (there is no webhook create-request schema, so none was added; `helio-mcp` creates and edits no webhook config and has no text about repeats, so nothing there changes)
- [x] 5.2 Connector README (sync mode; "Replays" keeps saying that a captured GitHub request can be sent under a new id and that the setting only recognises the sender's own repeats; when to use the key or the pipeline step, what HEL-2279 and HEL-2280 reuse), `docs/feature-flags.md`, `secrets-inventory.md`, `user-reference-inventory.md`, `dev-data-teardown.md`

## 6. Proof

- [x] 6.1 `measurements.md` on a full store, one CPU, 3 GB (container or `taskset` and heap limit; say which): every row of D6's bar table (lock time, WAL, table growth per 100), plus unkeyed against keyed without duplicates; peak heap against the reservation; time to set a key on a full store. Past a cell, or a worst case close to one: stop and report
- [x] 6.2 Each guard of 2.4, 2.5 and C3 shown to fail under a deliberate fault (saved output: `evidence/fault-*.txt`; the source lock alone, fault 5, leaves the two-instance spec green because the credential update also serializes; fault 6 removes both)
- [x] 6.3 Lint, typecheck, format, jest, one full backend suite on the final code, schema and OpenSpec checks, hooks on (the full suite ran as 8 shards on `065c2a4a5`: 5 passed, 3 failed only on inventory lists that lacked the new table, column and read sites; the fix, `4f2c9399d`, is test-only, so the changed specs were rerun, not the suite)
