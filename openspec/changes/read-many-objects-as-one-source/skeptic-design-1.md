## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD `1d03d8b9fe18424fe3a6397cb50608cdcb6a1d45` (the change directory is uncommitted). `prior-reports.sh`: `READY count=0`.

### What I verified (with evidence)

- `openspec validate read-many-objects-as-one-source --strict`: valid.
- The premises in ticket.md and the design's Context hold against the code. One `objectKey` per config (`SourceConfigs.scala`); no list
  operation (`ObjectStoreClient.scala`); both read paths go through `ObjectStorageDriverCore`; `LargeReadPermits = 1`; caps 15 MiB / 300,000 cells
  (`CsvLimits.scala`); single-object infer reads 100 rows; `PipelineRunService.scala` is at 400 lines and `SourceReadLimits.scala` at 394.
- D1: both codecs write optional fields only when set (`GcsConfigCodec.encode`), so an absent `objectMatch` can round-trip byte for byte.
- D3: `GuardedObjectFetch.get` takes a `rawTarget`, so a signed query can go out as signed. `AwsSigV4.sign` already takes a `canonicalQuery`.
- D6: `JsonFlattener.detectColumns` does all four checks claimed for it (maps, column count, name length, same hash). The rows-not-objects
  null-fill argument is right: `classify` treats a null at `a` as a non-object, which records a column `a`. `widenJson`'s catch-all is as described.
- D8/D9: `pagesFetched` is threaded exactly as the design says, and `isLimitError`/`isBusyError` strip only `Page n: ` today, so the prefix work is real.
- Every surface that renders a truncated read was traced in `frontend/src` (change request 2).
- Every ticket acceptance criterion has a task. HEL-587 stays a seam. No migration and no new flag.

### Stated selection criterion

"Both read paths (SPI and `fetchInUnit`) already go through that core, so the union lives there once." For the config: "Rejected: wildcards
inferred from `objectKey` (breaks real keys that contain `*`)."

### Verdict: REFUTE

The approach is sound. Three points would make the implementation contradict its own spec, or show users something false. All are narrow.

### Change Requests

1. **D5's concurrent groups contradict the spec's early-stop scenario, and the failure rule beyond the stop is undefined.**
   - The spec scenario "The row cap stops the read early" says: first two objects already hold more rows than the cap, THEN "later objects are not
     fetched". D5 fetches up to 8 consecutive objects at once and stops only "between groups and before each parse". With small objects, objects 3
     to 8 are already fetched. The scenario, and the red spec in task 1.2 written from it, cannot pass against D5.
   - The outcome is also undefined when object 2 fills the cap and object 5 of the same group answers 412, or is over a limit. "The first failure
     in key order wins" and "An object that changed or disappeared after the listing SHALL fail the read" say fail. "Reading stops once `cap + 1`
     rows are held" says succeed. If it fails, the result of a read depends on how objects happen to be grouped.
   - Required: make design, spec scenario and tasks agree. For example: no further group is fetched after the stop, no object after the stop is
     parsed, and a fetch failure of an object after the stop is ignored. State the rule, and add a test for a failing object behind the stop in
     the same group.

2. **"Objects left out" will be shown as "row cap reached", because the UI surfaces are not in the plan.** The truncation delta says the signal
   appears "on every surface that reports the row cap" and that the clause "SHALL NOT blame the row cap". Only the server-composed sentence is
   handled (D8, 4.1). D10 and section 6 do not mention these, which are all driven by the bare truncated boolean:
   - `frontend/src/features/pipelines/ui/TruncatedRowCountBadge.tsx:9-10`: "Partial: this row count was truncated by the run's row cap" (pipeline
     list, run history, spine heading, run status).
   - `frontend/src/features/pipelines/ui/spine/SpineRunStatus.tsx:85`: " · Partial (row cap reached)".
   - `frontend/src/features/pipelines/ui/spine/SpineStepRow.tsx:129`: ", partial (row cap reached)". This text is also pinned by
     `openspec/specs/pipeline-run-truncation-reporting/spec.md:259`.
   - `frontend/src/features/sources/utils/describeSampleLabel.ts:26-28`: a truncated sample with no total always reads "first 1,000 of 1,000+ rows".
     For the spec's own example (250 one-row objects, 200 read) the pipeline page would state "first 1,000 of 1,000+ rows" over 200 rows.
     `SourceSampleService.scala:145` passes `truncated` with no count, so this is what D8 produces.
   Required: decide the wording in the design (cause-neutral text for the badge and accessible names is enough, no new wire field needed; the sample
   label must not claim 1,000 rows when fewer came back). Add the delta for the pinned text at line 259, and tasks and tests for these files.

3. **Existing requirements that this change breaks have no delta, so the archived specs would contradict each other.** Each is a universal SHALL:
   - s3 "Size is capped before and while reading": the size and ETag SHALL be read "from the `HEAD` response", and a zero size SHALL be a refusal.
     A multi-object read makes no `HEAD`, takes both from the listing, and skips zero-byte objects.
   - gcs "Size is capped before and while reading": the size SHALL come "from its metadata"; here it comes from the listing.
   - s3 "An s3 source names one object..." and gcs "A gcs source names one object...": the config field lists have no `objectMatch`, and creating
     "SHALL read the object".
   - truncation "Source creation warns that runs will be truncated": a kind that cannot observe the true row count SHALL "emit no advisory". D8 emits
     `rowCapNotice` for a row-cap cut proven only by `cap + 1` rows.
   - In the s3 delta itself, the scenario "Only HEAD and GET leave the server" (every request is "of that bucket and object key") must say
     "a single-object source", since list requests carry no object key.
   Required: add MODIFIED requirements, or scope each to single-object sources and point to `multi-object-storage-read`.

### Non-blocking notes

- D4: a store may return pages shorter than 1,000 with a token, so 10 pages can be fewer than 10,000 names. Messages and the notice should not
  state "10,000 names" as a fact when the page bound ended the listing, nor claim that matching objects were left out when only names went unlisted
  ("may have been").
- D3: S3 ETags arrive in XML as `&quot;...&quot;`. Set the StAX reader to coalesce text (or concatenate events) and make `S3Stub` send them escaped,
  so the `If-Match` value is tested whole.
- D9: `ForbiddenMessage`, `NotFoundMessage` and `ChangedMessage` of the current sessions are worded for one object. State where they are mapped to the
  multi-object texts, including 404 on the list request (no such bucket).
- D5: 200 is not reachable for Parquet, which will time out instead of being truncated. The plan documents this; put it in the form hint or the
  timeout text as well, since that is what a user sees.
- `FlattenSameHashMessage` advises setting "the root selector", which object sources do not have. It is an existing text, but a union makes it
  easier to reach.
