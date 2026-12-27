## Evaluation Report — EVAL_CYCLES=2 (evaluation-5.md)

Reviewed: `4750618aee19d3f3e5cdf81f1909cdd5390fd86f`, the merge of `abf80f714` (this feature) and `9a5696e64` (main), against live base
`9a5696e64`. The weight is on the merge; the feature itself was reviewed in evaluation-1 to evaluation-4.

### Phase 1: Spec Review — PASS

- **What the merge holds.** For each of the 18 files both sides changed, I compared main's own change with the change the merge made to our side.
  14 are identical. The other 4 (`ApiRoutesPipelineWiring`, `SourceService`, `WebhookPayloads`, `WebhookPayloadReader`) differ only by the
  conflict resolutions. Five more files differ because the merge adds the stored-JSON fix: `EnginePreReadOps`, `WebhookShapeCodec`,
  `WebhookSyncModeSwitch`, the new spec and `changed-files.md`. `StoredJson` changed on main's side only, and the merge splits `readable` out of
  `parse` there. Nothing else came in.
- **Conflicts.** `SourceService` and the wiring keep both sides' parameters, passed by name. `SourceConfigEditService` keeps the `syncMode` edit and
  Twitch's refusal. The API contract file keeps our webhook paragraph and main's Twitch one.
- **Specs.** `incremental-source-sync` is unchanged by the merge. Main's additions to `nested-json-flattening` concern single `gcs` and `s3` files
  and do not touch the webhook exception. `dataset-schema-validation` says a webhook delivery follows the same character rule: true, one function
  (`StorableJson`). I found no canonical statement the merge makes untrue. One refusal is not written down; see the suggestions.
- **Migration.** `origin/main` ends at V171, V172 is free, and the lane database applied V170, V171, V172 in that order.

### Phase 2: Code Review — PASS

**HEL-2270's rules, each reader and writer of this feature's stored JSON:**

| Path | Rule on the merge |
| --- | --- |
| stored rows: run, preview, sample, pricing, ingest read-back | one parse, `WebhookPayloadReader.parseStored`: this store's limits plus the U+FFFF reading |
| `source_row_state.shape`, stored config | `StoredJson.parse` |
| `inferred_schema`, run record, saved rows | already on `StoredJson.parse` |
| shape written by a delivery | names checked at ingest before the write |
| shape written by a switch | `unstorableName`, before the write |

I searched every `JsonParser(` and `.parseJson` in the backend sources: no reader of this feature's stored text is left on the plain parser. The rows
are not read by `StoredJson.parse` directly, and that is right: its number limit is wider than this store's.

**Other merged changes.** Twitch widened `isBusyError`, but the webhook refusals pass `busy` themselves, so their `503` and `422` are unchanged.
HEL-2274 edits Connectors only; HEL-2268 edits object-storage previews only. Neither reaches webhook code.

**Gates, run fresh by the evaluator on this head:**

| Gate | Result |
| --- | --- |
| Backend specs: webhook, stored and storable JSON, Twitch, config edit, RLS guard, V171/V172, flattener, truncation, source repository | 67 suites, 614 passed, 0 failed |
| `npm test` (root and helio-mcp, then frontend) | 141 suites, 1,427 passed; 1,405 suites, 14,022 passed |
| lint, typecheck, format:check, frontend build | pass |
| schema drift, openspec hygiene, spec structure, migration versions, helio-mcp types | pass |
| `hel606-incremental-sync` and `hel604-webhook-source` in the browser | 6 passed |

I did not repeat the full backend suite. The executor's ten shard logs each end with `failed 0, aborted 0`, and they started after the last
source edit (01:07, first shard after 01:10), so they are of this code. My own run covers what the merge touches.

The new spec proves its point: `merge-red-storedjson.txt` shows its preview, shape and switch cases failing with `500` and `503` before the fix.
It is honest that the delivery case is a guard.

### Phase 3: UI Review — PASS

Own probe on the running app, webhook flag on for the owner tier. Outputs: `probe.txt` and `ui.txt` in
`/home/matt/Development/helio/.concertino/runs/HEL-606/evidence/.concertino/scratch/HEL-606/eval5/`.

- **Stored U+FFFF, end to end.** With the character put raw into a stored `replace` delivery: preview, run, switch, next delivery, sample, token
  status, run again and switch back all answer `200`, and the value comes back unchanged. At 10,003 rows, 3 were dropped; the run saved 10,000 rows
  to an Output, the 2 that hold the character included, and the Output's row list returned them.
- **Stored U+FFFF in the shape and column list.** Next delivery, preview, source list, both switches and a run all work.
- **Names that cannot be stored.** U+FFFF, U+0000 and a lone surrogate in a nested stored name refuse the switch with `422`; config, price and state
  are untouched and the preview still reads. In a top-level name with no matching column (possible only by editing the database) the switch is
  accepted, because nothing unstorable is written, and the preview still reads.
- **Extreme numbers.** `1e300` to `-1e2000000000`, `1e-2000000000`, `0e500`, `0e-500` and 100 digits: both modes give the same answers, and every accepted
  one previews and runs. Numbers past a `Double` read as null in both modes, which HEL-2270 states and leaves as it is.
- **Refusals.** Six bodies with such characters, one a raw U+FFFF between two objects, answer `422` and leave an incremental source identical.
- **Twitch and the edit route.** With Twitch off a create answers `403 FEATURE_OFF`; the webhook config edit still accepts `syncMode` only; a rename
  keeps the mode.
- **The page.** Switch with confirmation, dropped count and preview work; the pipeline page shows the dropped-rows notice. No sideways scroll at 1440,
  1100, 768 and 390 px. The only console error is the `404` of `GET /api/pipelines/:id/schedule`, the expected "no schedule" answer, not from this change.

Both servers were stopped and ports 6038 and 8945 are free. The two users I made and everything they owned are deleted by id: no source, delivery,
state row, pipeline or saved row is left in the lane database.

### Overall: PASS

### Non-blocking Suggestions

- `WebhookSyncModeSwitch.cannotAdd`: a refusal for an unstorable name begins "The rows this source holds are already past what a source can add to" and logs
  "past a limit". Neither is the reason. A sentence of its own would be clearer. No accepted delivery can lead here. MINOR.
- The same refusal is in no spec: `incremental-source-sync` names only over-long names as a reason for the switch's `422`. One scenario would cover it. MINOR.
