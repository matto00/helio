## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD `92dcc42bf55baaf23b767e3e7d27f3cdebdd0295` plus the uncommitted change folder. Findings come from reading the code and from arithmetic on its constants. The only check run was `openspec validate --strict` (valid).

### What I verified (with evidence)
- **Coverage.** Every acceptance criterion has a decision and a task. No placeholders. Scope matches the ruled split. V170 is the highest migration on `origin/main`.
- **A stored row keeps its shape (D4).** `JsonFlattener.walk` and `leaves` decide a path from `mapPaths` alone, and `looksLikeMap` needs two rows. With paths recorded at first sight and re-checked under `lockSource`, a row's columns, width and price cannot change later. A refused delivery stores nothing, so it records no path.
- **Memory while redoing a delivery (D3).** The body bytes stay referenced by the closure in `WebhookIngestService.held` until `hold.releaseAll()`. `toParse` gives back the body reservation, but `WebhookPayloadReader.estimate` prices the body text and buffers. A redo after the first tree is dropped fits the same claim. No parse runs under the lock.
- **Cap arithmetic (D5, D6).** `estimateParseBytes` (82 a value, 82 a key) plus `restRowBytes` (8 + 152 + 36) is at least 360 bytes for each column value. 128 MiB therefore holds under 382,000 values, and the post-walk cells stay under 900,000 of 3,900,000. One-digit array values cost about 127 bytes for each stored byte, which matches "about 255 MiB" for 2 MiB and is under the 352 MiB pool.
- **Auto-run (D8).** `PipelineCostEstimator` denies on `rows > 10000`, so a full source at 10,000 still auto-runs and at 25,000 it would not.
- **Rename race (D1).** `DataSourceRepository.update` writes `config` today, and `DataSourceService.update` carries the copy it read earlier. The fix is aimed at the right place. `updateConfigInternal` is used only by the REST migration.
- **Partial-data flag (D9).** `sourceTruncated` is only informational in the backend. A source that has dropped rows is not blocked from auto-runs or later writes by it.
- **Arming (D3).** `markWebhookRunArmed` works by payload id and `healLost` once per payload. Marking earlier payloads and re-arming only the newest keeps the `dataset-write-auto-run` guarantee, because a run reads the whole store.
- **Cap numbers.** 10,000 rows, 16 MiB and 128 MiB are safe by the arithmetic above, and the measurement plan can test them. The final numbers stay with the owner.

### Stated selection criterion
- Cap (D8): "At 10,000 that cannot happen from one source, which is why 10,000 is proposed."
- Widening (D4): "One odd value must not make the source reject every later event."
- Map paths (D4): "Classifying maps over all stored rows, as today, would let one more event turn `data.x` into `data` under a running pipeline. So a nested path is classified ONCE, by the delivery in which it is first an object"

### Prior change requests
- skeptic-design-1.md #1: "**An accepted sequence can still leave a source no run can read (AC 6; D6, D7, task 1.6).**"
  - "State which modes the check applies in." — RESOLVED. The worst-shape check is gone. Width is checked at ingest in the shape the row keeps (D4, D6), and `replace` is unchanged (D2).
  - "State what an append does when stored rows were never checked in the worst shape." — RESOLVED. D7 records the stored payload's own classification at the switch, and that classification never changes afterwards. The quoted example (`P` with a long quoted text) stays a struct, the shape it was accepted in.
  - "Do the same for the 640,000 name-character limit. [...] Say so to the user, at the switch or in the message." — RESOLVED. D7 refuses the switch with a `422` that says why. The spec has the scenario "Names too long to add to".
  - "Add a task and a spec for "stored in `replace` or before V172, switched, then a map path appears"." — RESOLVED. Task 3.5 and the scenario "Rows stored before the switch stay readable".
- skeptic-design-1.md #2: "**How the delivery's columns are inferred under the lock is missing, and D7 conflicts with it (D3, D4, D7, tasks 1.5, 1.7, 1.8).**"
  - "Say what is kept from parsing until commit: the rows, or a shape-independent summary that can be collapsed under any map set." — RESOLVED. D3 step 2 lists it, with inference done before the lock and the shape re-checked under it.
  - "Say which reservation covers it, including while waiting for the lock and across the D7 retry." — RESOLVED. The same parse reservation covers the redo (D3 step 3, checked in the code above). Pricing moved out of the delivery to the switch, under the ordinary read claim (D7).
  - "Say what work runs while the source lock and a pooled connection are held, and add its time to the append measurement." — RESOLVED. D3 names the merge, one insert and the trim. Measurements lists "append and lock time".
- skeptic-design-1.md #3: "**One mixed batch permanently blanks nested columns that pipelines use, and the design does not weigh it (D4, Risks).**" with "(a) a path already advertised as separate columns stays separate, with a later map-like delivery only adding columns up to the 1,000 limit and its clear `422`; or (b) keep the rule, justify it against (a) [...]" and "Update the scenario "A nested object that becomes a map" and task 3.4 to match." — RESOLVED by (a): D4, the scenario "A nested object keeps its shape", and task 3.4. The cost, id-keyed objects reaching 1,000 columns, is stated in D4.

### Criterion drift
- Cap and widening: unchanged.
- Map paths: from a sticky set that could only grow (struct could still become map) to a decision made once. **Refinement.** The reason is the same (a column a pipeline uses must not change under it), now applied in full. Every round 1 argument is answered under it.

### Verdict: CONFIRM

### Non-blocking notes
1. **The wide-event figure is too high for single events.** The claim also adds 240 bytes per distinct key for each stored text (`BytesPerWideObjectKey`), so a 200-field event sent alone costs about 145 KB and the memory limit binds near 900 rows. "Near 1,900" fits batches only. Correct it in the measurement and in what the owner is told.
2. **The 25,000-row comparison may not reach 25,000.** By the same count, a typical 10-field event sent alone costs about 8 KB, so 128 MiB binds near 17,000 rows. State which limit binds in every row of `measurements.md`, and what memory limit a real 25,000-row cap would need.
3. **The 1,000-column refusal must help someone who sends single events.** A new source gives the same result for id-keyed objects sent one at a time. Say what does help: send the rows as a batch first, use a root selector, or switch to replace, where the next delivery resets the columns.
4. **Name term of the claim.** The reader cannot count repeated names before parsing, so a payload with no `heap_bytes` in `replace` mode has to keep today's claim. Say so in the shared function of task 1.4, so nobody parses to price.
5. **State the reader's name limit.** `detectMapPaths` refuses a batch over 4 Mi repeated name characters. With a stored shape the reader must not apply that limit to the total, because `heap_bytes` already pays for it. D6 implies this; add it to the spec for task 1.9.
6. **State row at create.** D2 says a state row exists whenever the mode is `incremental`. Task 1.3 should create it with the source, or the reader and the append should treat its absence with no payload as empty.
7. **Several full sources in one pipeline.** Three sources at 128 MiB each pass the 352 MiB pool, and the run would say "busy, try again" for good. This depends on the pipeline, as today, but the cap makes it easier to reach. Give the owner that number.
8. **Spec text.** `GET .../ingest-token` gains `stored`. The requirement "The ingest token is shown once and stored as a hash" lists that answer's exact fields, so add it to the delta.
