## Standing Constraints

### Backend

- [x] 1.1 Write failing specs for section 3 first; commit their raw output under `red-run/` before any implementation
- [x] 1.2 V172 per D2 (columns, `source_row_state`, RLS, grants); verified by the V172 non-superuser spec
- [x] 1.3 `syncMode` in config, codec, create and response, absent for `replace` (D1); verified by create/list specs
- [x] 1.4 One pricing function for the read claim and `heap_bytes`, with the repeated-name term (D5); verified by a spec that both agree
- [x] 1.5 Shape-aware inference and flattening: paths given, new paths and untyped columns reported; column merge with its refusals (D4); verified by unit specs
- [x] 1.6 Delivery flow: read mode and paths, parse with them, re-check under the lock, redo from the held body, `503` after three (D3); verified by a spec that changes the shape in between
- [x] 1.7 `StoredRowsCap` and the append/trim transaction; `replace` writes as today and deletes the state row (D2, D3, D5); verified by store specs
- [x] 1.8 The switch: price the stored payload, write stats, state and mode together, refuse past the limits; `update` leaves a webhook config alone (D1, D7); verified by specs
- [x] 1.9 Reader: one statement, `skipped_rows`, stored `shape` and claim (D3, D4); verified by the read-during-trim spec
- [x] 1.10 `olderRowsDropped` through stats, truncated read, notice and stored run record (D9); verified by run and run-history specs
- [x] 1.11 Newest-rows preview (D10); `webhookRowCounts` minus skipped rows and the cap-versus-auto-run assertion (D8); verified by specs
- [x] 1.12 Config edit route accepts only `syncMode` for webhook, behind the flag (D11); arming marks earlier payloads, re-arm once per source (D3); verified by specs
- [x] 1.13 `stored` in the token status answer; schemas and API reference skill updated; verified by schema-drift check
- [x] 1.14 Update connectors README, `user-reference-inventory.md`, `dev-data-teardown.md`, `feature-flags.md`; verified by reading them against D2-D11

### Frontend

- [x] 2.1 Mode choice and text in `WebhookSourceForm` (D12); verified by form tests
- [x] 2.2 Mode, stored and dropped rows, mode-dependent text in `WebhookDeliverySection`; verified by component tests
- [x] 2.3 Switch with confirmation, count and both directions' wording (D11); verified by component tests
- [x] 2.4 Dropped-rows notice shown wherever truncation is shown, live and in run history; verified by tests

### Tests

- [x] 3.1 Append, empty delivery, two at once, failed write, token rotated mid-delivery, mode switched mid-delivery
- [x] 3.2 Trim: exact row cap across a delivery boundary, byte cap, heap cap, newest delivery kept whole when alone over a limit
- [x] 3.3 Read during trim (barrier, not sleeps), delete during delivery, FORCE RLS for a second user
- [x] 3.4 Columns: new, null first, widening, a struct path kept against a later map-like batch, a first-seen map path, literal dotted keys, 1,000/1,001 columns, name and path limits
- [x] 3.5 Readability at the cap on the production pool: densest, widest, longest names; widest row stored in `replace` and before V172, switched, then a map-like batch
- [x] 3.6 Replace mode unchanged: existing webhook specs pass unedited
- [x] 3.7 Auto-run: a pass-through pipeline at the cap still arms after its own run; at an injected 25,000 cap it does not
- [x] 3.8 Mutations with recorded red output: trim, `skipped_rows`, paths at read, paths re-check under the lock, untyped, dropped count, rename keeping the mode
- [x] 3.9 e2e: create in `incremental`, two deliveries, preview, switch with warning; both themes, 1280 and 390 px
- [x] 3.10 `measurements.md` per the design's Measurements section, both caps, with a plain-words summary for the owner
- [x] 3.11 Full gates: lint, typecheck, format, Jest, `sbt testFull` in shards, file lengths under 400
