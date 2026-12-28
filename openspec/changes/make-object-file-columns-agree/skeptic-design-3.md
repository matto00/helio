## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at 6563f97e76abd7bcac883da70b3411fd3579ee5d, with the amended artifacts uncommitted. Scope: the amendment (D3 outcome, D4's last part, D7, tasks 5a, the `schema-inference` and `nested-json-flattening` deltas). By reading the code and running `openspec validate`; no sbt was run.

### What I verified (with evidence)

- `prior-reports.sh`: READY count=2; both reports read in full.
- The ruling is real: `escalation.answered` in `.concertino/runs/HEL-2284/events.jsonl` has `answer: skip-known-text`, `resolution_channel: self-approved`. The design labels it as the driver's, not the owner's.
- D7's claim is true. `join(StringType, x)` is `StringType` or `None`, and `widenJson` turns `None` into `StringType`, so once a column is text its type cannot change. `inferJsonType` has no side effect. `JsNull` is matched before the type in both schema folds, so presence, nullability and the "untyped" names stay as they are.
- D7's cause is true: `looksLikeTimestamp` makes four `Try(parse)` calls, each throwing for ordinary text. The probe figures in `measurements.md` match the D3 outcome text (text 2.2 to 2.6 s against 0.27 to 0.35 s, dates about 1.0 to 1.1 s more).
- D4's new constant text: `PatchSetPipelineResolvers:174` and the tests compare the constant, not a literal; no test, schema, doc, frontend or `helio-mcp` file quotes the old text (`git grep` over the tree). `FileSourceMessages.of` maps from the constant, so the file wording still applies. "352 MB" matches the pool.
- `schema-inference` delta content: `fromCsv` does read every row (`fromCsvLines`), and `SchemaInferenceEngineCsvSpec:75` already tests it, so the correction is true. A scripted diff shows only the two intended edits.
- `openspec validate make-object-file-columns-agree --strict`: **exit 1**, reproduced twice (change request 1).

### Stated selection criterion

"All of columns, struct-or-map classification, type and nullability then come from the same rows as a run's, for any file: past the cap a run does not read either."

### Prior change requests

- skeptic-design-1.md #1, first argument: "`openspec/specs/pipeline-run-truncation-reporting/spec.md:170` says a kind that observes no count SHALL "emit no advisory rather than a guess, with one exception: a `gcs` or `s3` source with `objectMatch`". D2 makes a one-file source (no `objectMatch`, no count) emit one." — RESOLVED (delta says "with or without `objectMatch`"; unchanged by the amendment).
- skeptic-design-1.md #1, second argument: "`openspec/specs/multi-object-storage-read/spec.md:97-99` says infer "of such a config" (prefix or pattern) returns `readNotice`, "and SHALL omit it otherwise and for every other source kind". A one-file config now returns it." — RESOLVED (delta covers a one-object config).
- skeptic-design-1.md #1, request: "Add MODIFIED deltas for both requirements, and list both capabilities in the proposal." — RESOLVED (both present and listed).
- skeptic-design-1.md #2, CSV: "CSV types can differ. `CsvObjectRows` gives `JsString`, and `SchemaInferenceEngine.inferJsonType` types a date-like string as timestamp. Dates in rows 1-100 and text in row 120 give timestamp from the sample and string from the run's rows." — RESOLVED (task 4.2, D6).
- skeptic-design-1.md #2, Parquet types: "Parquet types can differ. A DOUBLE column with whole values for 100 rows and `1.5` later is integer, then float (`n.remainder(1) == 0` counts as integer). An optional INT column that is null for 100 rows is string, then integer." — RESOLVED (task 4.2).
- skeptic-design-1.md #2, Parquet columns: "Parquet columns can differ. `ParquetRowJson.writeMap` writes a MAP column as a JSON object, so it goes through the same struct-or-map classification as JSON, and late keys are late columns." — RESOLVED (task 4.2).
- skeptic-design-1.md #2, request: "Drop the parenthetical. Add a CSV or Parquet type scenario to the spec delta, whose only type scenario is numbers then text." — RESOLVED (scenario present).
- skeptic-design-1.md #3: "D4's claim about `SchemaReadLimits.TooWideMessage` is false: "No single file source can reach it (at most 222 MB by that estimate)"." and "Correct the claim, then do one of these: give this text wording that fits a source of any kind, or a file wording where the source kind is known [...] or leave it unchanged with the true reach stated [...]. It must not be reported as unreachable." — RESOLVED (file wording in `PatchSetSourceStates.wordingFor`; the amendment now also makes the constant right for any kind, which closes the open point round 2 recorded).

skeptic-design-2.md was a CONFIRM with no change requests.

### Criterion drift

Unchanged: D1 holds the recorded sentence word for word. D7 changes no result, only time, so it does not bring in another criterion.

### Verdict: REFUTE

The approach is sound. Two spec deltas and one test task need a small correction before execution.

### Change Requests

1. **The new `schema-inference` delta is not valid and cannot be archived.** `openspec validate --strict` exits 1: `MODIFIED "CSV schema inference" omits scenario(s) the current spec still has: "Sampling is capped at 100 rows" [...] archive refuses to drop them`. The delta replaces that scenario by one with another title. Use a form the tool accepts, for example a `## REMOVED Requirements` entry for `CSV schema inference` (reason and migration) plus the corrected text under `## ADDED Requirements` with a new title such as `CSV schema inference reads every row`. I tried exactly this in a scratch copy and it validates. Keeping the old scenario title over the new body also validates, but leaves a title that says the opposite of the scenario. Run the validation again and see exit 0.

2. **`nested-json-flattening` delta: "REST and webhook refusals SHALL keep advising the root selector" is false for webhooks.** Webhook deliveries never gave that advice: `WebhookPayloadReader.scala:156-158` replaces the shared texts with `TooManySameHash` ("...; rename some fields"), `NamesTooLong` ("The payload's nested field names are too long to flatten") and `TooManyColumns` ("A delivery may hold at most 1000 columns"). None names a root selector. The sentence this one replaced ("SHALL NOT change") was right. Write that a REST refusal keeps advising the root selector and that a webhook delivery's refusals do not change. The next sentence (the several-sources text MAY name it) can stay.

3. **D7 and task 5a.2 do not say which folds change, so the proof can miss one.** D7 says "value folds"; the engine has three with the `inferJsonType` + `widenJson` pair: `fieldsAndUntyped` (sources and webhooks), `inferShallowFromJsObjects` (pipeline outputs and write-back) and `columnType` (the type clash check of a prefix or pattern read). The probe changed only the first. "Through the engine" with "one planted fault" is met by testing one entry point, while the design says the claim is "proved and not argued" for all. Name the fold or folds that change, and have 5a.2 compare each changed fold with the reference and show each red on its own planted fault. (Changing only `fieldsAndUntyped` is enough for the missed line of D3 and is the smallest change; `columnType` holds the same repeated cost for multi-object reads of text.)

### Non-blocking notes

- Task 5a.4 states no acceptance. Say it: text and numbers must now meet D3's first line (under 1 s added at the default cap), all-date files are the one accepted miss, and any other miss stops the work.
- `measurements.md` opens with "Work stopped" and proposal and design will be archived beside it; 5a.4 should replace that headline and keep the old figures as history.
- The comparison test's array and nested cases should include a column that is an array in one row and a date in another: an array infers as text, so it also starts the skip.
