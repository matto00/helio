## Context

See proposal.md (Why). Main 4d3988e12, paths under `backend/src/main/scala/com/helio/`:

- The cause is one line: `DataSourceTable.*` includes `inferredSchema` (`DataSourceRepository.scala:307`), whose mapper
  (`schemaFieldsColumnType`) parses the whole column. Every `table.filter(..).result` pays it: `findAll`, the six by-id
  reads, `update`, `findAllRestApiRawInternal`, the row ops' read-backs, `WorkspaceTeardownRepository:110,142`.
- Uses of a read-back source's list (everything else ignores it): `PipelineAnalyzeReads:104,203,225`,
  `PipelineAnalyzeProjection:82`, `PipelineNodeReads:208`, `PipelineNodeSchemas:36,40`, `PipelineStepOwnership:93`,
  `PipelineProposalAnalyze:232`, and every `DataSourceResponse.fromDomain` over one: sources list, rename, file refresh
  (`DataSourceRefreshOps:148,187,231,279`, which answers the list from BEFORE the refresh), config edit
  (`SourceConfigEditService:151,174`, `CreateSourceEnvelope:119,129`), patch-set states and fingerprint.
- `parseBaselineSchema` parses `pipelines.last_source_schema`, a copy of the primary root's list, on the analyze path.
- Tools: HEL-2238 `storedSchemaSizeOwned`, `readStoredSchemaProjectedOwned`, `StoredRootSchemas.withLists`; HEL-2215 `RowsHold`,
  `SchemaUnit`, `SchemaReadLimits`, `schemaHold`, `SchemaShells`, `SchemaJsonStream`, `copyLastSourceSchemaBaseline`.

## Goals / Non-Goals

Goals: no uncharged whole-list parse left, by construction; concurrent wide reads never exhaust the heap; no refusal for an
ordinary workspace because the pool is full. Non-goals: see proposal.md.

## Decisions

### D1. The row projection carries no list, and a response must be given one

`DataSourceRow` and `*` lose `inferredSchema`; the column stays on the table for explicit use. `rowToDomain` builds an empty
vector. Inserts write the column through an explicit projection. `withoutSchema` and `findByIdOwnedWithoutSchema` are deleted
(now duplicates). `DataSourceResponse.fromDomain(ds)` becomes `fromDomain(ds, columns)`: every response site must say
where its list comes from, so an emptied list is a compile error, not a silent `[]`. Row ops return the list they just wrote.
The run read's and `StoredRootSchemas`' bad-shape fallbacks select the column explicitly and still fail as today. Rejected: a
second schema-free variant per method (35 edits, and a new caller gets the whole parse by default).

### D2. Set-based size and projected read

`storedSchemaSizeOwned` and `readStoredSchemaProjectedOwned` are generalised in place to a set of ids and a scope: `Owned(user)`
(user context + `owner_id`), `OwnedBy(ownerId)` (system context + `owner_id`), `Internal` (system context): exactly the
scopes of `findByIdOwned`, `findByIdOwnedByInternal`, `findByIdInternal`. One statement per scope for any number of ids; rows
stream ordered by id and ordinal into one builder per source through `schemaFieldOf`, stopping with `Grew` past the counts.

### D3. The floor

`SchemaReadLimits.OrdinaryLists` = at most 20,000 columns AND 640,000 name characters in one step (`heldBytes` 8.1 MiB):
200 sources of 100 columns of 32 characters. Such a step reads through the projection, takes no claim, opens no unit, uses no
per-user slot. Reason: these reads run on every page load and editor change; with the pool full of run rows a claim would wait
10 s and answer 503 for users with no wide source. Worst case uncharged: 30 such steps at once hold 243 MiB, inside the
heap model's 256 MiB of other live data; today the same 30 parse about 3x that. One constant, used by every step below.

### D4. One claim per step, held as long as what it admitted

`StoredRootSchemas` becomes `StoredSchemaLists`: refs carry id, scope and what a missing source means (an error, or absent as
analyze treats it). Precount, sum over DISTINCT ids, floor, too-wide, claim, read. Two ways to hold:
- create and dry runs: a `RowsHold` closed when the step ends, as HEL-2238 D2. Secondaries join the roots' call (a second
  claim would be hold-and-wait).
  A read whose lists are only looked at works the same way: `schemaAtNode` (each patch-set Output edit's check returns its
  claim before the next edit, so three Output creates on one wide pipeline work), expression validation, concise analyze,
  workspace context and search. Inside a request with a unit the claim comes from `unit.sqlRowsClaim`.
- a read whose lists go into a response (full analyze, context-analyze, capabilities, `analyzeProposal`): the request's
  `SchemaUnit`. New `SchemaUnit.openFor(bytes)`: the unit's one waiting acquisition takes `max(bytes, SchemaClaimBytes)`
  instead of the small claim; on an open unit it is a plain `charge`. The routes use `schemaHold`.

**Those responses are streamed from the charged lists** (HEL-2215 D4's writer, `SchemaShell` + `SchemaResponse`), so no JSON
tree, String or byte array of a list exists, and the unit is held until the bytes are written. `SchemaShell.arrays` is
generalised from `Vector[InferredFieldResponse]` to a list plus its element writer. The step shell is the real
`toAnalyzeStepResponse` of the step with BOTH lists emptied; each `inputSchema`, `outputSchema`, `sourceSchema` and capabilities
`columns`/`eligibleColumns` array is replaced by its marker and written element by element from the `Vector[SchemaField]` itself, with
the real element format. So no per-step response objects are built. Bodies stay byte-identical with a content length.
What remains is each step's DERIVED vector: a step that keeps its columns shares its parent's vector; one that makes a new
one costs a pointer and at most a new `SchemaField` per column. After the projection, `unit.charge(48 bytes x columns)` for every
vector not already counted (by reference); refused is the busy 503. 1.3 fits the 48 at 1.10 over rename, `compute` (with its
transient name set and type map) and a join with a wide secondary. `contentLength` counts each distinct vector once.

**Own-charges rule**, in `SchemaUnit.openFor` and `charge`: when what the unit already holds plus the new bytes exceeds the pool's
whole capacity, the refusal is too wide (422), never busy: a retry could not help.

Per reader:
- analyze: caller-view roots, owner-view roots and secondaries in one call; a source seen through two scopes is counted and read
  once. The other reads (cost inputs, upsert targets, grant role) run before the claim.
- drift: the baseline is never read into the JVM. One statement compares it with the owner's view of the primary source (last
  entry of a name wins, the canonical types of `copyLastSourceSchemaBaseline`, its SQL factored out and shared) and streams back only the
  differences: for an added or retyped column the ordinal in the current list (plus the interned old type), for a removed one its
  name and type. So an added column shares the entry already held. The stream charges the unit as it grows (48 bytes per ordinal,
  `heldBytes` per removed name; none within the floor). The three drift arrays are sorted in Scala as today and streamed like the
  others. The statement checks the source's `updated_at` against the list read (one repeat, then busy). A baseline of bad shape is
  "no baseline" with today's WARN. A spec pins the result to `PipelineSchemaDrift.diff` over the cases of its own spec.
- `analyzeProposal`: existing roots' lists move after the root fold (HEL-2238 D2's order), with the secondaries.
- context-analyze keeps its constant statement count (HEL-1625): one precount, one read. Pipelines are admitted in order while
  the running estimate is at most half the pool; the rest are omitted with the existing WARN and the MCP analyzes those one
  by one (`contextBuild.ts:219`). Claim refused: only the pipelines within the floor are answered. Derived vectors are charged
  pipeline by pipeline; one that does not fit is omitted too. The route never fails for width.
- `WorkspaceContextService.assemble` (workspace route, refinement grounding, dashboard authoring) today runs a full `analyze`
  per pipeline, all at once. It uses the batched read instead: ONE claim for the request; pipelines are projected and
  reduced to column names one after the other, each giving its derived vectors back, then the claim is released. A pipeline whose
  steps together list more than 20,000 columns, or that did not fit, gets `steps: []` and a fixed `stepsError` that says its
  columns are too many to list here (the existing degrade field, so it is visible). So nothing wide outlives the claim into
  `WorkspaceContextBudget` or the response. Such a list has no reader today: the context's whole budget is 200,000 characters. A
  wide source behind a `select` still lists its columns.
- `WorkspaceSearchService.pipelineDetail` (assistant) analyzes twice; it analyzes once, passes the result to `buildPipeline`, and
  applies the same 20,000-column rule to its nodes (`outputSchema: []` plus the entry's `stepsError`).

### D5. The sources list and the rename response

Inside `schemaHold`, one transaction reads the page rows, a precount and the up-front lists: smallest first while within the floor.
The precount takes per source `updated_at`, whether the document is an array and its `jsonb_array_length`; name characters and
the element shape are counted only for sources of at most 20,000 columns, which the up-front decision needs. A wide list is never
scanned before the response (measured: that scan alone was about a third of main's whole time).
- All lists up front (an ordinary page): the strict response of today, byte-identical, constant statement count, no charge.
  Each list row carries `updated_at`; a source that changed or vanished since the page rows makes the transaction's reads
  repeat (3 attempts, then the busy 503), so a row is never paired with another version's list.
  (REPEATABLE READ is not usable: `withUserContext` issues `set_config` first, and the level cannot change after a query.)
- Otherwise the remaining lists are streamed in batches: `unit.openFor(up-front estimate + heldBytes(N, M))`, a constant for any
  width, then a `Chunked` body whose shell is `SchemaShells`' and whose lists come from an `unfoldAsync` over batches. One
  statement reads one batch. Whole lists of at most 20,000 columns AND at most M name characters (a page of 500 ordinary sources
  also lands here) are packed, in page order, up to N columns and M name characters. Any other list (wide, or few columns with
  long names, as flattening a long parent key over many leaves gives) is read in dynamic segments: from ordinal k, at most N
  columns (`jsonb_path_query_array` range), the statement stopped once M name characters are passed (always at least one entry),
  the next segment starting at the next ordinal and the last ending at the counted length. No prefetch: batch k+1 is read only
  after batch k was emitted, so the charge covers what is held. No connection is held between batches. `schemaHold` gives the
  60 s deadline and closes the unit.
- Every batch statement requires the precount's `updated_at`; a packed list also stops past its counts. A changed, grown or
  deleted source fails the stream (the client sees a broken body and reloads), never `[]` and never a mix.
- A bad shape found by the precount (not an array, or a bad entry in a list of at most 20,000 columns) is read whole before the
  response starts and fails the request as today. A bad entry in a WIDE list is only seen when its segment is read, so it fails
  the stream instead; only a write outside the app can make one.
N = 50,000 and M = 4,000,000 (task 1.4). Rejected: vectors under one claim (three Sleeper lists exceed the pool: always 422);
one cursor for the response (a slow client pins a connection); a claim per source mid-stream (a refusal after 200).
`DataSourceService.update` returns no list; the rename route uses this writer for one source. It takes the claim BEFORE the name
is saved, so a refusal saves nothing.

### D6. Config edit and file refresh answer with the previous list

- File refresh (CSV, text, PDF, image): the previous list is read through `StoredSchemaLists` before the new one is written and
  the claim is held until the response is marshalled. A refusal happens before anything is written.
- Config edit, not data-shaping (`:151`): the list is read before the update; a refusal saves nothing.
- Config edit whose re-read failed after the save (`CreateSourceEnvelope:119,129`, `SourceConfigEditService:174`): first drop the
  inferred list and release the inference's held charge (`UnitSchemaCharge.release`; on `:129` it is still held today), then
  `openFor(heldBytes)` and the read. Within the floor (every ordinary source) it never fails. A wide list
  refused here answers 503 with a fixed message that says the edit WAS saved and to reload; not `[]`, and not a plain busy
  text. Reading before the update instead would hold 155 MiB beside the 261 MiB build and refuse every Sleeper re-read.
The response shape and `SchemaShells.created` are untouched (HEL-2240).

### D7. Patch-set data-source edits

The resolver reads the list once: above the floor `unit.openForState` claims `heldBytes + saveBytes` (the parsed list and its JSON
copy while both live; not a `schemaCharge`, so `releasingPhase` does not return it while the states live), then the projected read.
Everything else reuses that JSON: preview's after-state and apply's and rollback's resulting state replace `name`/`updatedAt` and
share the list element. The undo restore reads the live list the same way. Fingerprint: `canonical` feeds the digest piecewise; a
spec pins equal hashes.

The parsed list is kept only when another edit of the set reads that source (`PatchSetListReaders`: a pipeline create with Outputs
naming it as a root or secondary, or an Output create on a pipeline that does). Those later reads (`schemaAtNode`, the create's dry
run and create) then use it as it is, as before. Otherwise it is dropped once the JSON element exists and the claim above the copy's
own cost goes back to the pool (`RowsHold.surrender`). The copy is charged `stateCopyBytes` = 360 B a column + 2 B a name character
+ 1 MiB, at least 1.10 x what it was measured to retain. For a Sleeper-sized list the list and the copy together retain 201 MiB
and the copy alone about 173 MiB (`evidence/t92-state-both-size.txt`). The copy is NOT charged `saveBytes` (170 MiB there, under
1.10 x), and the list's `heldBytes` (155 MiB) is not memory that dropping the list frees: names are shared with the copy, so only
about 28 MiB goes. While both live the charge is `stateBothBytes`, the larger of `heldBytes + saveBytes` and `stateCopyBytes`: at
least 1.10 x at any name length (4-character names would be 1.07 x without the second term). A Sleeper-sized rename therefore keeps
about 247 MiB (325 MiB where its list is read again). Undo has no later reader and always drops it. A check that discards its
states (`discardingStates`, the assistant's stale check before its apply) gives their bytes back to the pool and restores
`stateBytes` and `largestBrief`, so the apply is judged as the direct route's is.

A second edited source is therefore refused beside a Sleeper-sized rename from about 71,000 columns (16-character names, nothing
else reading either source), not only when it is Sleeper-sized itself: the set keeps both copies and holds the first parsed list
for one step.

The preview, apply and undo routes use `schemaHold`, so the unit is held until the response is marshalled and two wide patch sets
never build their bodies at once. The body and the journal row stay outside the charge (see Risks).

A request of several writes is refused whole: every charge a later write needs is taken before the first one.
- Undo: after the conflict check and before anything is restored, it claims and reads the live list of EVERY data-source
  `update` in the set (each source once); the restorers use those states. A refusal answers 503 or 422 with nothing changed.
- Apply: a delete cannot be rolled back, so after the resolve pass and the stale check, and before the first write, it holds the
  lists every `pipeline` create with Outputs uses (existing roots and secondaries, on top of the edits' own). The create takes
  them as written and reads and claims nothing. Such a set can therefore be refused too wide where each create alone would fit.
  A set is judged by one sum before the first write (`PatchSetForwardLists`): what it keeps to the end (data-source states, the
  creates' stored lists, inline REST lists) plus the most it holds for one step only (a dropped parsed list, an Output check's
  lists, an inline root's read or save) must fit the pool, else 422 too wide. The sum does not depend on the edit order.
- The forward pass claims only in a pipeline create's inline roots (an Output, step or data-source write claims no list; no create
  starts a run; BigQuery, GCS, S3 and CSV cannot be inline roots; a static root claims nothing):
  - SQL: the schema read's rows claim, `sqlClaimBytes(100, driver reserve)`, about 33 MiB on PostgreSQL and 9 on MySQL, known from
    the request. It is also checked at resolve, before the dry run's read, so an earlier edit's copy gives too wide, not busy.
  - REST: the list's build, kept list and save from the dry run's columns: the sum of the kept lists plus the LARGEST
    build-or-save. A reply refused for width at resolve refuses the set (422), not the Output.
  - Not provable up front: a SQL read whose rows outgrow its claim grows without waiting, up to the 192 MB budget, and can still be
    refused beside large kept lists (100 rows averaging above about 7 KB AND little pool left); and an inline REST root of a create
    with no steps and no Outputs is never fetched before apply creates it, so its list is not in the sum (its refusal leaves the
    source with `fetchError` and fails no create by itself). Another request's load can still refuse any claim.
- Preview gives the same too-wide verdicts from the stored counts and its own dry run: it claims nothing for the forward pass.
- Apply's rollback takes no claim. Pipeline proposal, combined, assistant and first-run applies create one pipeline; a refused
  claim there comes before the pipeline write and the request's inline sources are removed (HEL-2238), a refused run claim is
  rolled back (HEL-2215), and first-run lists are of ordinary size.
The journal's own copy (`PatchSetApplicationRepository:172`, undo's `convertTo`) is not a source read: listed in `inventory.md`,
measured in 3.2, reported.

### D8. Guard

Compile time: D1's `fromDomain(ds, columns)`. Source scan (pattern of `RestSourceConstructionSiteSpec`): fails when main code
outside an allowlist, each entry with its reason, selects `inferredSchema`/`inferred_schema` from the table or SQL, or reads
`.inferredSchema` of a `DataSource` (including to feed `fromDomain`). Runtime: a spec drives every route family over a seeded wide
source with `SchemaParseCounters` and asserts zero whole parses. `inventory.md` lists every call site and `fromDomain` caller.

### D9. Proof and pass conditions

At `-Xmx1536m` with 256 MiB other live data, the production pool, red on main first:
- whole-parse counts per path: as counted on main -> 0.
- 3 concurrent full analyzes over a Sleeper-sized root, of a 2-step and of a 5-step pipeline (one step a rename): no
  OutOfMemoryError; at least one 200; the others 200 or 503; pool restored. One alone on an empty pool is 200, also with a
  drifted baseline and two deriving steps, and with a fully changed baseline (a narrow list before, a Sleeper-sized one now).
- 3 concurrent context-analyzes for 5 pipelines of two column-keeping steps over one Sleeper-sized source: no OutOfMemoryError, all 200,
  one alone has every pipeline.
- 3 concurrent `assemble` calls over the same 5 pipelines plus one that selects 5 columns, and 3 concurrent assistant pipeline
  details of one: all succeed, no OutOfMemoryError; alone, the selecting pipeline lists its columns and the wide ones the `stepsError`.
- 3 concurrent lists of 3 Sleeper-sized sources: all 200, no OutOfMemoryError, list memory within the charge at 1.10.
- each claimed read's peak within its charge at 1.10. List time and statements for 200 narrow, 1 and 3 wide sources.

## Risks / Trade-offs

- [A patch set's response body and journal row are still built whole, beside the D7 charge] -> measured, raised in the handback.
- [The workspace context stops listing over 20,000 step columns of one pipeline] -> visible in `stepsError`; named in the PR.
- [A 3-Sleeper list is about 177 MiB and a 5-step Sleeper analyze about 300 MB; the 60 s deadline needs about 25 and 40 Mbit/s] ->
  a slower client is cut off where main might have run out of memory; 1.4 and 3.2 report the server side's share; stop and report
  if the server side alone takes over 20 s, or a one-Sleeper list over 2x main's time.
- [About 40 specs read `.inferredSchema` off a stored source] -> one test helper that reads the list; assertions unchanged.
- [A badly shaped list no longer fails reads that never needed it] -> accepted in HEL-2238 D1; only a non-app write makes one.
- [HEL-568/HEL-2252 may call a deleted or changed method] -> compile error at merge.

## Planner Notes

Self-approved: the floor, the context cap, the bucket design, the saved-but-503 answer. No dependency, wire change or migration.
