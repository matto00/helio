## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD `1d03d8b9fe18424fe3a6397cb50608cdcb6a1d45` (the change directory is uncommitted). `prior-reports.sh`: `READY count=2`, both read in full.

### What I verified (with evidence)

- `openspec validate read-many-objects-as-one-source --strict`: valid.
- D5 and D7 against `ObjectStorageDriverCore.scala`: one deadline outside the permit, one read path for the SPI and `fetchInUnit`, `cap + 1` rows to
  prove truncation. The union branch fits there, and the `exact` branch can stay as it is.
- D8's clause against `PipelineRunService.truncationReadClause` / `composeTruncationNotice`: same number style, same shared consequence sentence. The
  clause now states objects, rows, bounds and "the total number of rows is not known".
- D8's threading against `FetchOutcome`, `SourceReadStats`, `TruncatedRead`, `PipelineRunSupport.truncatedReadsToJson` and `PipelineRunQueries`:
  `pagesFetched` is an optional field on that whole path and absent when unset, so `objectsRead` can follow it.
- `readNotice` on `/infer`: `SchemaShells.inferred` copies the response and replaces only `fields`, so an added optional field survives the streamed form.
- D10 against `git grep`: the only surfaces that name the row cap from the bare boolean are the three it lists, plus `describeSampleLabel`.
  `SourceSampleService` returns the real head rows, so `sample.rows.length` is the right source for the label's first number.
- The `pipeline-source-sample-store` and truncation deltas compared with the live requirements: no scenario lost, only intended sentences changed.
- Sweep of all of `openspec/specs` for sentences this change could contradict, by term: object storage, `gcs`, `s3`, row cap, truncation, `rowCapNotice`,
  `FetchOutcome`, infer envelope, `fetchError`, sample label, "partial", preview, connection test. I read `connector-spi`, `source-read-limits`,
  `object-storage-format-parse`, `schema-inference` (envelope and widening), `schema-inference-facade`, `fetch-error-envelope`, `source-sample-api`,
  `pipeline-run-execution` (truncation) and `rest-source-pagination` (create/infer notices) for this. Four places are left (notes 1 to 4).

### Stated selection criterion

"Both read paths (SPI and `fetchInUnit`) already go through that core, so the union lives there once." For the config: "Rejected: wildcards
inferred from `objectKey` (breaks real keys that contain `*`)."

### Prior change requests

- skeptic-design-1.md #1, first argument: "**D5's concurrent groups contradict the spec's early-stop scenario, and the failure rule beyond the stop is
  undefined.** [...] The scenario, and the red spec in task 1.2 written from it, cannot pass against D5." — RESOLVED. Scenario "The row cap stops the read
  early" allows requests up to 7 places behind the stop, which matches groups of 8.
- skeptic-design-1.md #1, second argument: "The outcome is also undefined when object 2 fills the cap and object 5 of the same group answers 412, or is
  over a limit. [...] State the rule, and add a test for a failing object behind the stop in the same group." — RESOLVED. D5 "The rule for the outcome",
  scenario "A failing object behind the stop", task 7.3.
- skeptic-design-1.md #2, wording: "Required: decide the wording in the design (cause-neutral text for the badge and accessible names is enough, no new wire
  field needed; the sample label must not claim 1,000 rows when fewer came back)." — RESOLVED. D10.
- skeptic-design-1.md #2, contract: "Add the delta for the pinned text at line 259, and tasks and tests for these files." — RESOLVED. The delta has
  ", partial (source not fully read)"; task 6.3.
- skeptic-design-1.md #3, "s3 "Size is capped before and while reading": the size and ETag SHALL be read "from the `HEAD` response", and a zero size SHALL be
  a refusal." — RESOLVED, MODIFIED in the s3 delta.
- skeptic-design-1.md #3, "gcs "Size is capped before and while reading": the size SHALL come "from its metadata"; here it comes from the listing." —
  RESOLVED, MODIFIED in the gcs delta.
- skeptic-design-1.md #3, "the config field lists have no `objectMatch`, and creating "SHALL read the object"." — RESOLVED, MODIFIED in both deltas.
- skeptic-design-1.md #3, "truncation "Source creation warns that runs will be truncated": a kind that cannot observe the true row count SHALL "emit no
  advisory"." — RESOLVED, MODIFIED with an exception and a scenario.
- skeptic-design-1.md #3, "the scenario "Only HEAD and GET leave the server" [...] must say "a single-object source"" — RESOLVED, it does.
- skeptic-design-2.md #1, first item: "D8 and the ADDED requirement: the clause also states the rows read and that the total is not known." — RESOLVED. D8
  gives the exact clause; the ADDED requirement says "how many objects and how many rows were read" and "that the total is not known".
- skeptic-design-2.md #1, second item: "MODIFY the live requirement so its "SHALL name the row cap" sentence covers reads the row cap cut, and points to the
  objects clause otherwise." — RESOLVED. MODIFIED "The truncation notice states the consequence, not just the fact", with scenario "Notice when objects were left out".
- skeptic-design-2.md #1, third item: "Task 7.7 (or 4.1): pin the full clause text, in the count/byte form and in the "may have been" form." — RESOLVED. D8 now
  has one clause, true for every bound, so there is one form; task 7.7 pins "the whole D8 clause".
- skeptic-design-2.md #2, first item: "add a `pipeline-source-sample-store` delta that MODIFIES "Sample label rules" (head = rows returned; unknown total =
  that number and "+"), and list that capability in proposal.md." — RESOLVED, both done.
- skeptic-design-2.md #2, second item: "The rule also changes a REST or SQL source whose own `rowCap` is below 1,000 [...] say so and test it in 6.3." —
  RESOLVED. D10, task 6.3 and scenario "A row cap below the sample size".
- skeptic-design-2.md #2, third item: "The scenario's label should be the whole live label ("sample · first 200 of 200+ rows · fetched <age>")" — RESOLVED,
  scenario "A truncated sample holding fewer than 1,000 rows".

The non-blocking notes of round 2 were also taken up: "after D4's up-front checks have passed" and the per-object `readBound` cap are in D5 and task 7.3, and
`docs/live-draft-preview.md` is in D10 and task 6.3.

### Criterion drift

Unchanged: both quoted sentences are still in design.md (Context, D1).

### Verdict: CONFIRM

The design is sound, decided and testable, and every prior request is resolved. The sweep found four places where a live spec is narrower than what the
change does. None changes a decision or can mislead the implementation: design.md is explicit on each, and the new requirements are the more specific
ones. They are listed first below, to be fixed together in the first commit. The final gate should check that they are in the deltas.

### Non-blocking notes

Spec wording to align (the complete list from the sweep):

1. `pipeline-run-truncation-reporting`, "The run row cap is reported, never silently applied". Scenario "A source smaller than the cap reports no truncation"
   says any source of 250 rows gives `sourceTruncated: false`; the new scenario has 250 one-row objects giving `true`. The first sentence also ties truncation to
   the row cap only. MODIFY it: add "or, for a multi-object read, by an object bound", and make the scenario "a source containing 250 rows, all of them read".
2. `connector-spi`, "fetch returns normalized JsObject rows": the outcome says "whether the read was truncated by `maxRows`". D8 sets `truncated = true` with
   fewer than `maxRows` rows. MODIFY it: truncated by `maxRows` or, for a multi-object read, by an object bound, then with `objectsRead`. Update the
   `FetchOutcome` doc comment too: `truncated` is documented as "whether more rows existed", but at the list bound it only means "may have".
3. `object-storage-format-parse`, scenario "The error reaches the fetch-error envelope": the parse error arrives "unmodified". D9 prefixes it with
   `Object n (in name order): `. Either MODIFY the scenario (for a multi-object read, prefixed with the object's position), or state the prefix in the
   `multi-object-storage-read` requirement and scope the live scenario to a single object. The prefix is in no delta now.
4. `readNotice` on `POST /api/sources/infer` is in D8 and task 4.2 but in no requirement, and `schema-inference` "InferredSchemaResponse wire format" lists
   `fields` only (already out of date: it lacks `pagingNotice`). Add one sentence and a scenario to the `multi-object-storage-read` delta.

Implementation notes:

5. `describeSampleLabel` from `rows.length`: existing unit fixtures and the `e2e/hel1628` route mocks may declare a truncated sample with only a few rows. Give those
   fixtures the 1,000 rows they claim; do not weaken the expected "first 1,000 of ..." text to fit them.
6. D8 fixes the run's clause but not the create/infer notice text. It should follow the same rules: "may have been left out", no total, and the row-cap wording when the
   row cap cut. Avoid "the first 1 matching objects" when one object was read.
7. The Purpose lines of both connector specs, and of `pipeline-source-sample-store` ("a 1,000-row prefix"), cannot be changed by a delta. Fix them at archive time.
