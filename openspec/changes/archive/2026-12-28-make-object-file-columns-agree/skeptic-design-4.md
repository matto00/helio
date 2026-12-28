## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at 6563f97e76abd7bcac883da70b3411fd3579ee5d, with the amended artifacts uncommitted. By reading the code and running `openspec` (validate, and an archive in a scratch copy). No sbt was run; the new texts, D7 and its test do not exist yet.

### What I verified (with evidence)

- `prior-reports.sh`: READY count=3; all three reports read in full.
- `openspec validate make-object-file-columns-agree --strict`: "is valid", exit 0.
- `openspec archive --yes` in a scratch copy: exit 0. All four main specs update (+2, ~3, -1), and `openspec validate --specs --strict` afterwards gives 639 passed, 0 failed. The scratch copy is removed.
- `schema-inference` delta: compared with the main requirement, the only edits are the "every data row (blank lines excepted)" clause and the replaced sampling scenario. The code agrees: `fromCsvLines` folds over every non-blank line.
- Webhook texts: `WebhookPayloadReader.columnsOf` maps every shared refusal to its own text; none advises a root selector. A webhook source has an optional `rootSelector` (`WebhookPayloads.scala:11`), so D4's "(a REST or webhook source can set a root selector)" is true.
- D7: `fieldsAndUntyped` matches `JsNull` before the type, and `widenJson(StringType, x)` is always `StringType`, so the skip cannot change a name, type, null count or "untyped" name. It is the only fold on the connector route (`inferSchemaFromRows` to `fromJson` to `fieldsOver`). The other callers are `EnginePreReadOps:129` and `WebhookPayloadReader:175`; both use only names, or the same types.
- The time target is reachable: the probe changed this same fold and gave text 0.350 s against 0.346 s for the old window, and numbers 0.397 s against 0.104 s. Both add under 1 s.
- The ruling `skip-known-text` is in the run's event log as `escalation.answered`, `resolution_channel: self-approved`. The design labels it as not the owner's.
- `SchemaInferenceEngine.scala` is 362 lines, so D7 fits below 400.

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
- skeptic-design-2.md: a CONFIRM with no change requests.
- skeptic-design-3.md #1: "**The new `schema-inference` delta is not valid and cannot be archived.** `openspec validate --strict` exits 1 [...] Use a form the tool accepts, for example a `## REMOVED Requirements` entry for `CSV schema inference` (reason and migration) plus the corrected text under `## ADDED Requirements` with a new title such as `CSV schema inference reads every row`. [...] Run the validation again and see exit 0." — RESOLVED (REMOVED plus ADDED form; validate exits 0 and the scratch archive succeeds).
- skeptic-design-3.md #2: "**`nested-json-flattening` delta: "REST and webhook refusals SHALL keep advising the root selector" is false for webhooks.** [...] Write that a REST refusal keeps advising the root selector and that a webhook delivery's refusals do not change." — RESOLVED (the delta says exactly that, and it matches the code).
- skeptic-design-3.md #3, first argument: "**D7 and task 5a.2 do not say which folds change, so the proof can miss one.** [...] Name the fold or folds that change" — RESOLVED (D7 and 5a.1 name `fieldsAndUntyped` only and say the other two are not touched).
- skeptic-design-3.md #3, second argument: "have 5a.2 compare each changed fold with the reference and show each red on its own planted fault." — RESOLVED (one fold changes; 5a.2 compares it with an unskipped reference and requires one planted fault to be red. Its example fault, skipping once `TimestampType`, turns the dates-then-text case red).

### Criterion drift

Unchanged: D1 holds the recorded sentence word for word. D7 changes time only, not results.

### Verdict: CONFIRM

The amended design is sound, its claims match the code, the deltas can be archived, and each open task has an acceptance signal.

### Non-blocking notes

- The proposal's "Impact" list does not name `SchemaInferenceEngine`, which D7 changes, though "What Changes" does. Add it when the artifacts are next touched.
- D7 is proved for the engine's result. The array-then-date case should also hold the reverse order (date then array), since only one order starts the skip.
