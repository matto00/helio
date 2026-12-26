## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed: `69e8474a6a38dd3665bffac4fbfc1f734390c6fa` against live base `92dcc42bf` (origin/main).

### Phase 1: Spec Review — FAIL

Acceptance criteria 1-3 and 5-9 are met. All tasks are ticked and match the code, there is no scope creep, and the schemas, API reference,
connectors README and docs are updated.

Issue:

- AC 4 and the spec requirement "The mode can be switched without losing rows" ("When rows are stored, the page SHALL ask for confirmation
  first and say what the next delivery will do to them") fail when rows arrive while the page is open. See change request 2.

**measurements.md** (the owner decides from it): the plain-words table and the detail tables agree with `measure.txt` and
`measure-sources.txt` line by line, and with the code (10,000 rows, 16 MiB, 128 MiB in `StoredRowsCap.Default`; 352 MiB pool; 10,000-row
auto-run limit). The correction of the harness's wrong `binds=rows` label is right: a fifth 6,000-row delivery would claim about 158 MiB.
Nothing in it needs to change. The numbers not being approved yet is expected.

**Can the specs that could not compile for the red run fail?** Yes for trim, skipped rows, stored shape at read, the recheck under the
lock, untyped names, the dropped count and the rename: the seven mutation files show a relevant assertion failing for each. Not for the
switch's own recheck, which has no spec. See change request 3.

### Phase 2: Code Review — FAIL

Gates, run fresh by the evaluator:

| Gate | Result |
| --- | --- |
| `sbt testFull`, 8 shards | every shard exit 0; 15,827 passed, 0 failed, 26 canceled |
| `npm test` | 1,427 and 13,921 passed |
| lint, typecheck, format:check, frontend build | pass |
| schema drift, openspec, spec structure, scala quality, migration versions, tokens, e2e types, helio-mcp types, credential leak | pass |

No file created or grown is over 400 lines.

Issues:

1. **One delivery can hold a CPU thread for up to about 100 seconds** (change request 1). `JsonFlattener.detectColumns` turns the new
   `structPaths` into a hashed Scala set (`structPaths.asScala.toSet`, `JsonFlattener.scala:194`). The scaladoc of the same object states the
   rule this breaks (HEL-2212): no outside name goes into a hashed collection of ours, because a crowded bucket is quadratic. The same-hash
   guard does not cover these names: it counts columns only, and an object holding only empty objects has paths but no columns. The
   10,000-path limit is checked later, in `ColumnMerge.violation`, after the time is spent.

   Measured on the compiled classes (`WebhookPayloadReader`, probes `HashProbe.java` and `NestProbe.java` in the scratch folder):

   | body | `replace` | `incremental` |
   | --- | --- | --- |
   | 52,000 paths, different hashes, 1.98 MB | 243 ms | 220 ms |
   | 52,000 paths, one hash, 1.98 MB | 177 ms | 6,320 ms |
   | 65,536 nested paths, one hash, 0.97 MB | 371 ms | 6,969 ms |
   | 131,072 nested paths, one hash, 2.16 MB (just over the 2 MiB body limit) | 241 ms | 109,427 ms |

   Through the real route on the lane backend: 50,000 paths took 209 ms with different hashes and 6,445 ms with one hash; the 0.97 MB nested
   body took 11,027 ms. All were then answered `422`. During that time the delivery also holds its parse reservation in the pools shared with
   other reads, and a source may send 30 deliveries a minute. `priceStoredDelivery` calls the same function, so a switch over such a body
   (which `replace` accepts) reaches the same code; that path was read, not timed.

2. **The switch's concurrency guard is untested** (change request 3). `writeWebhookMode`'s marker check and the three attempts in
   `WebhookSyncModeSwitch` are what keep an unpriced or wrongly shaped delivery out of an `incremental` source (design D7). No spec
   reaches the `false` branch, the retry or the `503`; no test names any of them.

### Phase 3: UI Review — FAIL

Run on ports 6038 / 8945 with database `helio_hel606`. `hel606-incremental-sync` and `hel604-webhook-source`: 6 of 6 passed. A separate
probe (`ui.cjs` in the scratch folder) found:

- **The page switches to "Replace all rows" with no confirmation while rows are stored.** Steps: open a new `incremental` source (page says
  "Rows stored: 0"), deliver 3 rows, press "Replace all rows instead". Result: no confirmation, the stored config is already `replace`, the
  page still says "Rows stored: 0", and the next delivery of 1 row left 1 row. This is the normal first use: create the source, make a token,
  send test events with the page open. Cause: `useWebhookTokenStatus` loads once on mount, and `ask()` in `WebhookStoredRowsPanel.tsx`
  decides on that copy.
- Clear: no sideways scroll at 1440, 1100, 768 and 390 px; no console error in the normal flows; a failed status load shows its message and
  Retry; the mode control works from the keyboard; focus moves to and from the confirmation.

Servers stopped with `stop-servers.sh`; the probe user was deleted by exact id, and `webhook_payloads` and `source_row_state` in the lane
database are empty.

### Overall: FAIL

### Change Requests

1. `backend/src/main/scala/com/helio/domain/engine/JsonFlattener.scala:194` (and the `ColumnCounts.structPaths` it fills): keep the struct
   paths out of a hashed Scala collection, for example `TreeSet.from(structPaths.asScala)` with the field typed as a sorted set. Check that no
   caller copies them into a hashed set on the way to `IncrementalFacts` or `StoredDeliveryFacts`. Add a spec that a delivery of about 50,000
   sibling empty objects whose names share one hash code is refused `422` in `incremental` mode in a time comparable to the same body with
   different hashes, or that asserts the collection type, and show it red against the current code.
2. `frontend/src/features/sources/ui/webhook/WebhookStoredRowsPanel.tsx` (`ask`): decide on the stored count the server has now, not the one
   loaded when the page opened. Fetch the token status when the button is pressed, update the shown status with it, then confirm if
   `rowCount > 0`, using that count in the text. If the fetch fails, ask for confirmation or show the error; do not switch silently. Add a
   component test: status loads with 0 rows, the next fetch answers 3, and the click shows the confirmation and does not call
   `switchWebhookSyncMode`.
3. Add specs for the switch's recheck (`WebhookSyncModeSwitch.scala`, `DataSourceWebhookModeOps.writeWebhookMode`): (a) a delivery that
   replaces the stored payload between pricing and the write makes the switch start again, and the source ends `incremental` with the new
   payload priced (`heap_bytes` not null) and its own shape; (b) a change at every attempt answers `503` with `Retry-After` and leaves the mode
   `replace`. Record a mutation that removes the `now.contains(expected)` check, as for the other seven. A hook like `beforeDeliveryWrite` works.

### Non-blocking Suggestions

- A switch writes back the name it read earlier: `patchWebhook` uses `w.name` when the request has no name, and `writeWebhookMode` always
  updates `name`. A rename that commits between that read and the write is silently undone. This is the mirror of the race D1 closed, and
  pricing a 2 MiB delivery widens it. Writing `name` only when the request holds one fixes it; worth doing in the same round. Found by
  reading, not reproduced. Other source kinds have the same small window today.
- `WEBHOOK_STORED_ROW_CAP` in the frontend repeats `StoredRowsCap.Default.maxRows` by hand. If the owner picks another number, both must
  change, and no test ties them together.
- `mutations.md` could say that the red run does not cover the switch's recheck until change request 3 adds it.
