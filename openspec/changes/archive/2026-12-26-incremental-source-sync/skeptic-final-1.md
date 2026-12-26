## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed `618953e4e5a646d1be19c2030c27a99e732c2ceb` against live base `92dcc42bf` (origin/main, no newer commits). Ports 6038 / 8945, database
`helio_hel606`, `webhookSource=owner`.

### What I verified (with evidence)

- **AC 1, 4, 6 (mode, switch, columns).** A random test through the real routes: 25 sources, 300 deliveries, 81 switches, with nested objects,
  map-like batches, literal dotted keys, nulls and empty batches. After each delivery the preview was `200` with exactly the expected number of
  rows. Every third delivery a run was `200` with the expected row count, no column outside the stored list, and top-level numbers unchanged.
  0 failures. Bad `syncMode` values and other config keys are `400`, another user gets `404`, flag off gets `403 FEATURE_OFF`.
- **AC 2, 5 (append, concurrency).** 10 parallel deliveries all landed, each delivery's rows together. 6 parallel deliveries that each brought a
  new nested path: 3 stored, 3 answered `503` with `Retry-After: 10`, and a run read exactly the 3 stored rows (design D3's stated limit).
  Two deliveries during a switch: all `200`, and the delivery left in the source is priced.
- **AC 3 (cap).** 10,000 rows plus 12 deliveries of 7: a run read `n` 85 to 10,084, `droppedRows` 84. The live run, the run history and the
  pipeline page all carry the notice. The source page shows the count and time. **The pipeline page's source card does not: see change request 1.**
- **AC 7.** The repeat note shows in the form and on the source page.
- **AC 8 (`measurements.md`).** I compared the tables with the `MEASURE` lines of `measure.txt` and `measure-sources.txt`; the figures agree. The
  recommendation follows from them. One sentence is too broad (note 1).
- **AC 9.** V172 adds only what this change uses. V172 is still free on `origin/main`.
- **Gates.** I read the evaluator's run on this head: backend 2,539 passed and 0 failed, frontend Jest 13,924 passed. The executor's 8 full
  backend shards on this code each show 0 failed. I ran `hel606-incremental-sync` and `hel604-webhook-source` myself: 6 of 6 passed.
- **Mutations.** Nine mutations, each with recorded red output; the switch recheck is now covered.
- **UI.** Settled screenshots of the confirmation, the form and the pipeline page, light at 1280 and dark at 390: consistent with the token
  section beside it, shared components, no sideways scroll with the confirmation open.

### Verdict: REFUTE

One defect. It is narrow, but every source is in this state permanently once it reaches the cap.

### Change Requests

1. **Once a source has dropped a row, the pipeline page's source card says something false, and the sample answer breaks its contract.**
   `EnginePreReadOps.parsePre` sets `truncated = stored.droppedRows > 0` with no known total. `SourceSampleService.sample`
   (`SourceSampleService.scala:144-146`) reads that as "the source holds more rows than were returned". Measured on `GET /api/data-sources/:id/sample`:

   | source | rows | `sourceRowCount` | `truncated` | `live` |
   | --- | --- | --- | --- | --- |
   | 10,000 held, 0 dropped | 1,000 | 10,000 | true | false |
   | the same source after one more row | 1,000 | **null** | true | false |
   | 8 held, 4 dropped | 8 | **null** | **true** | false |

   - **Wrong for the user (AC 3).** The third source's card reads "first 8 of 8+ rows. Counts and aggregates describe this sample, not the
     whole source." These are all the rows held, and the newest ones: the missing rows are older, not later. A full source reads "first 1,000 of
     1,000+ rows" where it read "of 10,000" one delivery earlier. Screenshot:
     `/home/matt/Development/helio/.concertino/runs/HEL-606/evidence/e2e-evidence/HEL-606/skeptic-sample-label.png`
   - **Contract.** `schemas/sources/source-sample-response.schema.json` says `truncated` is true when the source holds more rows than were
     returned, and `sourceRowCount` is null only for a truncated live read. This source is not live and its count is known.
   - **Function (read in the code, not run).** `sourceSamplesSlice.ts:183` turns `truncated` into `complete: false`. An incomplete right-hand
     source is declined by `combine.ts:54` (`secondaryNotCached`) and `DraftPreviewPlanner.scala:41` (`SourceNotSupplied`). So a join, union
     or lookup against a small source loses its draft preview after the first dropped row, although all its rows are in the sample.

   Required: in the sample, a read whose only shortfall is dropped rows reports the rows held (`sourceRowCount` = rows read, `truncated` only when
   that is over 1,000). Keep the run and preview notice as it is. Add a spec, red first, for both cases: under 1,000 held with rows dropped
   (count exact, `truncated` false), and over 1,000 held with rows dropped (count known, `truncated` true). Whether the card should also say
   that older rows were dropped is your choice; it must not say the opposite.

### Non-blocking notes

1. `measurements.md`, plain-words part: "small for one-row deliveries (under 10 MiB a source). Big batches cost more: ... 50 to 220 MiB". The
   220 MiB figure is the 2 MB rows, which were sent one row per delivery. Say "small for small deliveries" and "large deliveries". The owner reads
   this part, so fix it in the same round.
2. The e2e layout test takes its `confirm-*` screenshot and its sideways-scroll check straight after the click, before the count has been read
   back. My `confirm-light-1280` and `confirm-dark-390` images show the disabled "Changing…" button, not the confirmation. Wait for "Confirm change
   of sync mode" first. With that wait, 1280 and 390 px both pass.
3. The button says "Changing…" while it only reads the count, before anything is confirmed. "Checking…" would be true.

Servers stopped with `stop-servers.sh`. My three users were deleted by exact id.
