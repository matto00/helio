## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD `1d03d8b9fe18424fe3a6397cb50608cdcb6a1d45` (the change directory is uncommitted). `prior-reports.sh`: `READY count=1`, read in full.

### What I verified (with evidence)

- `openspec validate read-many-objects-as-one-source --strict`: valid.
- D3, D5 against `GuardedObjectFetch.scala`, `GcsObjectStoreClient.scala`, `S3ObjectStoreClient.scala`, `ObjectStorageRead.scala`, `LargeReadGate.scala`:
  each request has its own connection, deadline and `rawTarget`; the permit is released when the read's future ends. "All of a group's requests
  have ended before the permit is released" is achievable with today's code.
- D6 against `SchemaInferenceEngine.widenJson` / `inferJsonType` and `JsonFlattener.detectColumns`: `IntegerType`/`FloatType` and
  `TimestampType`/`StringType` are the only explicit joins; everything else falls in the catch-all, as the design says.
- D9 against `SourceReadLimits.scala`: only `Page n: ` is stripped today; `HeaderSameHashMessage` and `FlattenSameHashMessage` are as described.
- D8 against `PipelineRunService.composeTruncationNotice`, `SourceSampleService`, `CreateSourceEnvelope.rowCapNotice`. Both object forms already
  show `rowCapNotice` as a toast (`GcsSourceForm.tsx:131`, `S3SourceForm.tsx:134`), so the create advisory reaches the user.
- All MODIFIED requirements compared with the live specs: no scenario was lost, and only the intended sentences changed.
- Every remaining requirement of `pipeline-run-truncation-reporting`, and every spec that pins the sample label, was read for sentences the change
  breaks. Two are left (below).

### Stated selection criterion

"Both read paths (SPI and `fetchInUnit`) already go through that core, so the union lives there once." For the config: "Rejected: wildcards
inferred from `objectKey` (breaks real keys that contain `*`)."

### Prior change requests

- skeptic-design-1.md #1, first argument: "**D5's concurrent groups contradict the spec's early-stop scenario** [...] The scenario, and the red spec
  in task 1.2 written from it, cannot pass against D5." — RESOLVED. The scenario "The row cap stops the read early" now says "no later object is
  parsed or adds rows or columns, no request is made for an object more than 7 places behind the one that filled the cap", which fits D5's groups of 8.
- skeptic-design-1.md #1, second argument: "The outcome is also undefined when object 2 fills the cap and object 5 of the same group answers 412, or
  is over a limit. [...] State the rule, and add a test for a failing object behind the stop in the same group." — RESOLVED. D5 "The rule for the
  outcome"; the pinned-read requirement has "unless it lies behind the object that filled the row cap"; scenario "A failing object behind the stop";
  task 7.3 covers both sides.
- skeptic-design-1.md #2, wording: "**"Objects left out" will be shown as "row cap reached", because the UI surfaces are not in the plan.** [...]
  Required: decide the wording in the design (cause-neutral text for the badge and accessible names is enough, no new wire field needed; the sample
  label must not claim 1,000 rows when fewer came back)." — RESOLVED. D10 gives all four texts; `git grep` finds no other surface.
- skeptic-design-1.md #2, contract: "Add the delta for the pinned text at line 259, and tasks and tests for these files." — RESOLVED. The delta changes
  that sentence to ", partial (source not fully read)"; task 6.3.
- skeptic-design-1.md #3, "s3 "Size is capped before and while reading": the size and ETag SHALL be read "from the `HEAD` response", and a zero size
  SHALL be a refusal." — RESOLVED, MODIFIED in the s3 delta, split by single-object and `objectMatch`.
- skeptic-design-1.md #3, "gcs "Size is capped before and while reading": the size SHALL come "from its metadata"; here it comes from the listing." —
  RESOLVED, MODIFIED in the gcs delta.
- skeptic-design-1.md #3, "the config field lists have no `objectMatch`, and creating "SHALL read the object"." — RESOLVED, MODIFIED in both deltas.
- skeptic-design-1.md #3, "truncation "Source creation warns that runs will be truncated": a kind that cannot observe the true row count SHALL "emit no
  advisory"." — RESOLVED, MODIFIED with an explicit exception and a scenario.
- skeptic-design-1.md #3, "the scenario "Only HEAD and GET leave the server" [...] must say "a single-object source"" — RESOLVED, it does.

### Criterion drift

Unchanged: both quoted sentences are still in design.md (Context, D1).

### Verdict: REFUTE

The approach is sound and round 1 is answered. Two sentences of the live contract still contradict what the change will do, the same class as
round 1's request 3. The first one also changes the text a user reads. Both are short edits to the artifacts; no design decision needs to be reopened.

### Change Requests

1. **The "objects left out" clause breaks the live notice requirement, and as planned it leaves out the number of rows.**
   `openspec/specs/pipeline-run-truncation-reporting/spec.md:63`, "The truncation notice states the consequence, not just the fact", says of every
   truncated run: the notice "SHALL state how many rows were read", "SHALL explicitly say the total is not known when none was measured", and "Each
   read's clause SHALL name the row cap that was applied to that read"; and "A notice that reports truncation without saying how many rows were read
   does not satisfy this requirement". The new requirement says the clause "SHALL NOT blame the row cap", and both it and D8 list only the source, the
   objects read and the bounds. An implementer following D8 writes a clause that the live requirement calls insufficient.
   Required:
   - D8 and the ADDED requirement: the clause also states the rows read and that the total is not known.
   - MODIFY the live requirement so its "SHALL name the row cap" sentence covers reads the row cap cut, and points to the objects clause otherwise.
   - Task 7.7 (or 4.1): pin the full clause text, in the count/byte form and in the "may have been" form.

2. **The sample label contradicts a live requirement that has no delta.** The new scenario "The sample of such a source" and D10 give "first 200 of
   200+ rows". `openspec/specs/pipeline-source-sample-store/spec.md:43-51` ("Sample label rules") says a truncated non-static source SHALL "always"
   show "first 1,000 of N rows", and "When a truncated live read has no known total, N SHALL read "1,000+"". Both cannot hold.
   Required: add a `pipeline-source-sample-store` delta that MODIFIES "Sample label rules" (head = rows returned; unknown total = that number and
   "+"), and list that capability in proposal.md. The rule also changes a REST or SQL source whose own `rowCap` is below 1,000 ("first 500 of
   3,303 rows" instead of today's false "first 1,000 of 3,303 rows"). That is an improvement; say so and test it in 6.3.
   The scenario's label should be the whole live label ("sample · first 200 of 200+ rows · fetched <age>"), since object sources are live
   (`SourceSampleService.isLive`).

### Non-blocking notes

- D4 and D5 pull in different directions on one case: D4 refuses an oversized object or an unknown extension among the selected objects before any
  content is read, even when it lies far behind the row-cap stop, while D5 says the outcome is "exactly that of reading the objects one by one".
  D4's behaviour is deterministic and acceptable. Add "after D4's checks have passed" to the D5 rule, and one test for it.
- D5: "the bytes held never exceed one single-object read" holds only if each GET is capped at that object's `readBound`, not at `caps.maxBytes` as the
  existing `session.read(stat, caps.maxBytes)` call is. An S3 endpoint is user-controlled and could stream 15 MiB for each of 8 listed 1 KB objects.
  Say it in D5 and include it in task 7.3's "bytes in flight".
- `docs/live-draft-preview.md:199-203` describes the "first 1,000 of N" label; update it with the label.
- The Purpose lines of both connector specs say "reads one object". Deltas cannot change them; fix them at archive time.
