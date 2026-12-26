## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD `92dcc42bf55baaf23b767e3e7d27f3cdebdd0295` plus the uncommitted change folder. Nothing was run: every finding below comes from reading the code.

### What I verified (with evidence)
- Every acceptance criterion maps to a decision and a task (AC1 D1/3.6, AC2 D3/3.1, AC3 D5+D9, AC4 D11, AC5 D3/3.3, AC6 D4+D6+D7/3.4+3.5, AC7 D12, AC8 Measurements, AC9 D2). Scope matches the ruled split. No placeholders.
- D3 locking: `lockSource` is `SELECT ... FOR UPDATE` (`DataSourceRepository.scala:180`). Today's delivery takes it before reading `MAX(seq)`, and a delete takes the same source row first. Serialized appends and no resurrection both hold. The newest delivery is never deleted, so `seq = max + 1` stays monotonic.
- D5 claim: per value, `estimateParseBytes` 82 + 82 and `restRowBytes` 8 + 152 + 36 give at least 360 B, so "at least 352 B" holds, and so does "under 382,000 values". The repeated-name term is at most 2 x `MaxNestedNameExcessChars` (4 Mi) = 8 MiB, so one dense delivery (about 255 MiB) still fits the 352 MiB pool.
- D6 cells: `postWalkCells` counts the keys present plus 6 per row, held twice. The "under 900,000" figure holds against 3,900,000.
- D8: the estimator denies on `rows > MaxAutoRunRows`, and `lastRunRowCount` wins over the stored count. So 10,000 is allowed, and the claim about a 25,000 cap is correct.
- D4 join: `SchemaInferenceEngine.join` and `widenJson` match the design's table.
- V172: V170 is the highest migration on `origin/main`. The policy, grants and cascade follow V170.
- The cap's numbers are safe by the arithmetic above, and the measurement plan can test them.

### Stated selection criterion
"At 10,000 that cannot happen from one source, which is why 10,000 is proposed." (cap, D8)
"One odd value must not make the source reject every later event." (widening rather than refusing, D4)
"Classifying maps over all stored rows, as today, would let one more event flip a column from `data.x` to `data` under a running pipeline. So the classification is STICKY" (map paths, D4)

### Verdict: REFUTE

The structure is sound: the store, the lock, the trim and the three limits. Three points in D4, D6 and D7 need a decision before code.

### Change Requests

1. **An accepted sequence can still leave a source no run can read (AC 6; D6, D7, task 1.6).**
   The worst-shape width check covers rows stored by an ingest that applies it. It does not cover rows already in the source when it is switched to `incremental`:
   - pre-V172 payloads, which D7 only prices;
   - payloads stored in `replace` mode, if the check is off there. If the check is on there, `replace` refuses rows it accepts today, which breaks AC 1. The design does not say which.

   How it happens, from the code:
   - `jsValueToAny` renders a map object with `compactPrint`, and `JsonTextLength.string` then escapes that text again.
   - The row `{"P":{"k":"<600,000 quote characters>"}}` is about 1.2 MB sent. It is about 1.2 M characters as a struct, so today's `fitsARun` accepts it.
   - As a map it is about 2.4 M characters, over `MaxRowRenderChars` (2,000,000).
   - Switch to `incremental`, then send five small rows whose `P` objects share no key. That is coverage 0.2 with no common key, so `P` becomes a map.
   - Every run then fails on the old row until 10,000 newer rows push it out.

   Required:
   - State which modes the check applies in.
   - State what an append does when stored rows were never checked in the worst shape.
   - Do the same for the 640,000 name-character limit. A `replace` source may hold a longer column list, and after the switch every delivery would be `422`. Say so to the user, at the switch or in the message.
   - Add a task and a spec for "stored in `replace` or before V172, switched, then a map path appears".

2. **How the delivery's columns are inferred under the lock is missing, and D7 conflicts with it (D3, D4, D7, tasks 1.5, 1.7, 1.8).**
   D4 infers a delivery's columns with the union of its map paths and the stored `shape`. D3 reads `shape` only after `lockSource`, so inference needs the parsed rows inside the transaction. Today they are gone by then: `WebhookPayloadReader.read` keeps no reference to the first tree, and its memory claim relies on that ("the second one takes its place under the same estimate"). D7 then prices the old payload "holding no other reservation" and retries, but the retry needs the same rows, now unreserved.

   An implementer could read `shape` before the lock (a race D1 forbids for the mode), hold two trees under a one-tree claim, or keep an unclaimed tree. Required:
   - Say what is kept from parsing until commit: the rows, or a shape-independent summary that can be collapsed under any map set.
   - Say which reservation covers it, including while waiting for the lock and across the D7 retry.
   - Say what work runs while the source lock and a pooled connection are held, and add its time to the append measurement.

3. **One mixed batch permanently blanks nested columns that pipelines use, and the design does not weigh it (D4, Risks).**
   D4 rejects re-classification because it would flip `data.x` to `data` "under a running pipeline". The chosen rule still does that, and makes it permanent. Example: a source gets single events with `properties.amount`, always read as a struct. One batch of five event types with disjoint `properties` makes `properties` a map:
   - `properties.amount` then reads as empty for every stored and future row;
   - the column stays in the list, so the drift signal shows only an added column, never a removed one;
   - it lasts even after that batch has been dropped, until the owner switches to `replace` and receives another delivery.

   In `replace` mode the next delivery undoes it. Mixed event batches are normal for the feeds this feature serves. Required, either:
   - (a) a path already advertised as separate columns stays separate, with a later map-like delivery only adding columns up to the 1,000 limit and its clear `422`; or
   - (b) keep the rule, justify it against (a), list it under Risks, and say how the owner learns of it (source page or run notice) and recovers.

   Update the scenario "A nested object that becomes a map" and task 3.4 to match.

### Non-blocking notes
- Rename race: `DataSourceRepository.update` writes the whole `config` from an earlier read, and `DataSourceService`'s rename uses it. A rename that overlaps a switch can put the mode back to `replace`, and the next delivery then deletes the history. Write `syncMode` under `lockSource` and keep a webhook rename off `config`.
- D9: `TruncatedReadResponse.rowCap` is always present. Set it to the stored-rows cap, or the record will show a run cap that did not apply. `clause` also needs its branch before `rowCapClause`.
- `healLost` arms once per unarmed payload. With accumulation one source can have up to about 285 in the window (30 a minute), where today it has one. De-duplicate by source.
- Wide events: the 128 MiB limit binds long before 10,000 rows. At about 200 fields an event the store holds roughly 1,900. Add such an event to the measurement, and do not let the form promise 10,000 rows.
- The reader trusts `shape` whenever the state row exists. Falling back to classification when a payload has null `heap_bytes` would also cover a payload written by an old instance.
- Say what an empty delivery in `replace` mode does to `shape`. The columns are kept, so `shape` should be too.
- `preRead` loads the text before the claim, so a waiting read can now hold 16 MiB unclaimed instead of 2. Include it in the memory measurement.
