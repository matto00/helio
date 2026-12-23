## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD a7a4c4c5db8233c2c3d0b123c5c6ecf3a57c2fe6. The change dir is untracked, so there is no code diff yet. I read
ticket.md, proposal.md, design.md, tasks.md, specs/source-read-limits/spec.md and the driver brief p2215.txt, and checked each
against the live code.

### What I verified (with evidence)

**The orchestrator's claims**

- **The Sleeper figures are correct, but the explanation of the second figure is wrong.** I wrote my own walk that copies
  JsonFlattener's rules for a one-row batch. It recurses into an object while depth < MaxDepth-1 (9). Arrays, null and scalars
  are leaves. It does no map classification, because `MinObjectRowsForMapClassification = 2` and Sleeper is one row. It
  follows `addDistinct`, which charges a top-level name as 0. Results on the scratch file: 656,710 leaf columns, 10,721,855
  leaf-name characters, 691,030 JSON values, 21,764 names that are only parents, and an `addDistinct` total of 10,848,794.
  That total is exactly HEL-2205's "10,848,794 on an earlier copy". It is the same file, measured a different way: the count
  includes the 21,764 parent-only names.
  Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-2215/evidence/.concertino/scratch/HEL-2215/skeptic-design/walk-sleeper.txt`
  and the script `.../skeptic-design/walk.cjs`.
- **Opt-in bodies are bounded at 750,000 values: confirmed.** `RestRequestIssuer.scala:176` refuses an opt-in body that has
  more than `MaxJsonValues` values. `JsonValueScan` counts scalars, objects and arrays, and does not count keys. Every column
  needs at least one value, so the number of columns can never exceed the number of values. A 750,000-column cap therefore
  never binds on an opt-in read. Sleeper's real limit is the value budget: 691,030 values against 750,000, about 8.5%
  headroom. The design's "14% headroom" for columns does not matter.
- **REST inference does not claim from SourceRowsPool, and SQL inference does: confirmed.**
  - `RestApiConnectorDriver.scala:199-247` and `:379-388` reserve only through `limited` / `withReads` (slots, body and
    parse pools, or the large-read permit).
  - `SqlConnectorDriver.scala:223` claims through `claimSource.newUnit()`.
  - The SQL unit is created, claimed and closed by the driver itself when the read ends (`SqlRowsClaim.scala:1-6`). D3's
    phrase "the SqlRowsClaim pattern" for a hold that the caller owns until the response is built is therefore not
    accurate. See CR4.
- **A non-waiting charge after a small up-front claim: sound for a single inference.**
  - `RowsAccount.charge` goes through `RowsHold.grow`, then `WeightedReadPool.tryGrow`, which never queues
    (`SourceRowsPool.scala`, `DefaultReadPools.scala` `tryGrow`).
  - Taking the rows claim before the slot, body and parse acquisitions is the order HEL-1987 already uses
    (`RestApiConnectorDriver.scala:276`), so it creates no new lock order.
  - This does not hold for the propose-time dry run with several roots. See CR5.
- **"The hold can be closed after the route's response entity is built": does not meet the ticket's Done-when.** The
  spray-json marshaller produces a Strict entity. Its UTF-8 bytes stay referenced by the connection until they are written.
  A client that reads slowly or not at all, which the threat model's signed-in user controls, keeps that memory alive after
  the hold is released. The ticket asks for the response to count "until they are released". See CR3.
- **Using the existing 352 MB rows pool rather than a new pool: sound.** The 1,536 MB model already shares out the heap:
  256 MB other live data + 384 MB parse + 256 MB body + 352 MB rows + about 192 MB for the one large-read permit = about
  1,440 MB. A fifth pool would have to come out of the roughly 96 MB left over. Sharing the pool SQL inference already uses
  is the right call. The trade-off the design accepts, that a wide inference can make concurrent runs busy, is stated
  honestly.

**Code facts that bear on the design**

- **The existing distinct-name counter charges 0 for a top-level name.** `JsonFlattener.scala:125` has
  `val nameCounted = if (prefix.isEmpty) 0L else ...`. HEL-2205's own evidence shows `dist=0` for the flat 930,000-field case
  and the flat 197,000-field case (`.concertino/runs/HEL-2205/evidence/skeptic4-conc-more.txt`).
- **`addDistinct` runs for every distinct name, including parent-only names.** The column sites are the `hashes.add` calls
  (`JsonFlattener.scala:126` against `:135/:139/:142`). D1's "already visits every distinct column name once (addDistinct)"
  points at the wrong counter. See CR1.
- **Callers of REST inference.**
  - `git grep` finds: SourceInferTestOps:39/:50, SourceRefreshPreviewOps:56, SourceService:243-244,
    PipelineProposalAnalyze:321/:328, and CreateSourceEnvelope:48. The last is a generic `ConnectorDriver.inferSchema` call.
  - `CreateSourceEnvelope.build` is called with the REST driver from SourceService:322 (create) and from
    **SourceConfigEditService:116 (config edit)**. The config-edit path is missing from the proposal and from the spec's list.
    D3's grep pattern cannot find it.
- **The propose dry run resolves roots one after another inside one HTTP request.** The resolution is a fold at
  `PipelineProposalAnalyze.scala:203`. The request comes through `PipelineRoutes.scala:55`, so D3 is wrong to call it
  "non-HTTP".
- **A create or config edit holds several copies of the schema at once:**
  - the `InferredSchema`;
  - `toSchemaFields`;
  - the DB upsert's serialisation;
  - `InferredSchemaResponse`;
  - `DataSourceResponse`.

  The code is at `CreateSourceEnvelope.scala:71-95`. A refresh also upserts, and returns the source with its schema
  (`SourceRefreshPreviewOps.scala:55-67`).
- **A busy error on create does not become a 503.** On create, any `Left` becomes `fetchError` in the 201 envelope
  (`CreateSourceEnvelope.scala:72-77`). On the other routes, busy maps to 503 through `SourceReadRefusal`.

### Verdict: REFUTE

The approach is sound: a per-reply column cap plus a charge to the shared rows pool. These six problems need revising before
implementation, because each one can produce a fix that passes its own tests and still leaves memory unaccounted.

### Change Requests

1. **Define exactly what the estimate counts.**
   - **Columns.** Count at the column sites (the `hashes.add` points in `classify`), not with `addDistinct`. `addDistinct`
     also counts parent-only names: Sleeper would read 678,474, not 656,710. Counting there would also break the spec's
     "exactly 750,000 column names is not refused" boundary scenario.
   - **Name characters.** `nameChars` must include top-level key characters. The existing counter charges them 0 (line 125;
     `dist=0` in HEL-2205's flat evidence). Without them, a flat reply of long CJK top-level names inside 8 MiB charges only
     `A × columns`, but it keeps its names as the name, the displayName, JSON text and UTF-8 bytes.
   - **Edits.** Update D1/D2 and task 2.2 to name the counter. Correct the context line that says HEL-2205's 10,848,794 came
     from "an earlier copy": it is this copy, including parent-only names.
2. **Measure a peak, not a retained size, and cover every caller (task 1.2).**
   - **What to measure.** "Retained heap of the InferredSchema + its JSON text + UTF-8 bytes" leaves out three things:
     - the transient structures of `fieldsOver`: the immutable `accByPath` Map, the `walk`/`leaves` Seqs and sorts, and the
       displayName strings;
     - the spray `JsValue` AST built during marshalling;
     - the extra copies a create, config edit or refresh holds (`toSchemaFields`, the DB upsert's JSON, and
       `InferredSchemaResponse` beside `DataSourceResponse`).

     Measure the peak live set from the start of `fieldsOver` until the response bytes exist. Do it for each caller shape
     (infer, refresh, create, config edit, propose) and fit the coefficients to the worst one.
   - **Where to stop.** Keep both STOP points. Add the one the Risks section already states to task 4.3: if the ticket's
     cases still run out of memory at -Xmx1536m with the fixed code, stop and report. A rough sum (from the flat 930k running
     out of memory 1 of 3 with no other live data) puts Sleeper's peak near the 352 MB pool. The stop point is likely to be
     reached and must not be measured away.
3. **Hold the charge until the response bytes are released, or bound that window with evidence.**
   - **The problem.** D3 releases the charge when the response entity is built. A Strict entity stays on the heap until the
     connection writes it. The requesting user controls the client, so they can pin about 65 MB or more per Sleeper-shaped
     response and keep issuing requests (120 per minute per user). The pool would read empty while the heap fills.
   - **Option (a).** Release on the end of the entity's transfer: completion, failure, or the connection dropping. For
     example, use a streamed entity whose data source has `watchTermination`. Add a spec where a client does not read.
   - **Option (b).** Keep the built-time release, but justify it with a measured worst case for a client that does not read
     (Pekko's idle timeout, pipelining limit, per-user rate limit). Record that case in design.md as an accepted risk. That
     makes it an owner decision, so raise it as an escalation rather than deciding it here.
4. **Complete the caller list and say what the trait method does.**
   - **Config edit.** Add the config-edit re-infer (SourceConfigEditService:116, through `CreateSourceEnvelope.build`) to the
     proposal and to the spec's list of entry points.
   - **The trait method.** State what REST's `ConnectorDriver.inferSchema` override does when no hold is supplied:
     `CreateSourceEnvelope.build` calls it generically for REST and BigQuery alike. Is there a non-trait REST overload that
     takes the hold, as `buildSql` does, and does the trait method open its own unit? D3's grep cannot find callers that
     dispatch through the trait. Replace it with an explicit list in the design.
   - **The citation.** Fix the "SqlRowsClaim pattern" wording: there, the driver owns and closes the unit when the read ends.
5. **Specify the propose dry run with several roots without breaking HEL-1987 C1.**
   - **The conflict.** Roots resolve one after another in one request (`PipelineProposalAnalyze.scala:203`). D3 holds a REST
     root's charge until the dry run ends. Root 1 then makes a waiting claim (its own REST up-front claim, or the SQL root's
     `SqlRowsClaim` unit) while root 0's charge is held. That breaks the spec's own "while it holds nothing else from the
     pool".
   - **What to decide.** Either:
     - one unit per analyze request, with one up-front claim before root 0 and every root's estimate charged without waiting
       on it, plus a decision on how SQL roots read without a second waiting claim; or
     - a measured argument that each root's charge can be released after `toSchemaFields`.
   - **The label.** Correct "non-HTTP": the dry run runs under `POST` on the pipeline proposal analyze route.
6. **Say which status a create or config edit answers when the pool is busy or the reply is too wide.**
   - **The conflict.** The second requirement says busy gives 503 with `Retry-After`. Create and config edit wrap every
     `Left` into `fetchError` on a 201/200 envelope (`CreateSourceEnvelope.scala:72-77`).
   - **What to change.** Either keep the envelope behaviour for those routes and word the spec that way, or change it
     deliberately and say so. Add a scenario for each.

### Non-blocking notes

- `SourceRowsBusyMessage` reads "Server busy holding other source reads' rows". That is acceptable for a schema refusal, but
  a reviewer may ask for wording that covers schemas.
- The Sleeper spec scenario should add "and the pool has room", as the ordinary-wide scenario does.
- The proposal says "refused ... or waits its turn under the pool's existing bounded-wait rules", but D2 makes the estimate
  charge non-waiting. Only the small up-front claim queues. Align the wording.
- The fix-in-PR length budget for `SourceReadLimits.scala` (378 lines) and `RestApiConnectorDriver.scala` (400 lines) is
  handled by D5. Good.
