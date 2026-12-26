## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at 92dcc42bf55baaf23b767e3e7d27f3cdebdd0295 (no code on the branch). `prior-reports.sh`: `READY count=2`.
Paths are under `backend/src/main/scala/com/helio/` unless they say otherwise.

### What I verified (with evidence)

- **D9's route list is complete.** Read in the code: `DataSourceRoutes` (create dispatch at 243, schema PATCH, rows POST and
  PUT, row PATCH), `DataSourcePreviewRoutes:68` (refresh) and `PanelRoutes:151` and `:186` (form submit, both forms). No
  other HTTP route takes dataset values except proposals and patch sets, which D9 leaves out with a reason. The MCP row and
  schema tools use these same routes. The "only a dataset body gets the escape" rule can be built in the one create dispatch.
- **D10's four parsers are the right four:** `RestRequestIssuer.scala:214` (BigQuery and Sheets share it),
  `JsonDocumentRows:30`, `NdjsonRows:37`, `ParquetRows:59`. `ConvertFormatStep` parses with Jackson, not spray.
- **The spec's MODIFIED requirement** was diffed again against the base: only the intended sentences differ.
- **Heap of D10's escape (new).** It is not covered by the design; see change request 1.
  Probe: Java against spray-json 1.3.6 doing decode, the D5 replacement, parse. One JSON string filling an 8 MiB body.
  Smallest `-Xmx` that survives, bracketed on both sides, two runs with the same boundaries:

  | body | fails at | passes at |
  | --- | --- | --- |
  | ASCII, no replacement (control) | 32 MB | 36 MB |
  | CJK, no replacement (control) | 36 MB | 40 MB |
  | all U+FFFF, replaced | 56 MB | 64 MB |
  | one CJK character, then all U+FFFF, replaced | 88 MB | 96 MB |

  `SourceReadLimits.estimateParseBytes` prices each of these bodies at 4.25 x 8 MiB, about 34 MB.

### Stated selection criterion

"what a dataset accepts can be read back; one rule; clear refusals; already stored U+FFFF is readable." (design.md, Goals)

### Prior change requests

- skeptic-design-1.md #1: "The number rule accepts numbers that a pipeline run cannot read back, and the spec says it can."
  - "(a) decide on purpose about numbers with no finite `Double`" — RESOLVED (D1, `numberFits`; `1e-390` is stated)
  - "(b) restate the read-back promise so it is true" — RESOLVED (spec: "a pipeline run SHALL read a number as its nearest
    double")
  - "(c) fix the `1e399` scenario, the refusal text and the boundary values in 3.1 to match" — RESOLVED (spec scenario, D2,
    task 3.1)
- skeptic-design-1.md #2: "D4 leaves its main choice open, and the code already answers it."
  - "State that this path checks storability only, before inference, with the same `row N: field 'x' — ...` text from one
    shared renderer." — RESOLVED (D4)
  - "Task 2.5 and a test must pin that a first run with a mixed column and with an object cell still creates the dataset."
    — RESOLVED (tasks 2.5, 3.3b)
- skeptic-design-1.md #3: "D5's reader list misses two stored copies of values that D2 now accepts."
  - "`patch_set_applications.edits`" — RESOLVED (D5, task 2.2)
  - "`panels.form_config`" — RESOLVED (D5, task 2.2)
  - "the `JsonParser(schemaText)` calls in `PatchSetApplyService` (260, 341) and `PatchSetUndoDatasetLaterWork` (48)" —
    RESOLVED (D5)
  - "Add a test for undo of a dataset create whose default is `1e150`, and for a form with a `1e150` initial value." —
    RESOLVED (task 3.3b)
- skeptic-design-1.md #4: "Numbers inside an object cell are not clearly covered." — RESOLVED (D1 "at EVERY depth", spec
  scenario, task 3.1)
- skeptic-design-1.md #5: "A stored bad default is written into new rows without a check." — RESOLVED (D2, spec scenario,
  tasks 2.3 and 3.3)
- skeptic-design-1.md #6: "The spec delta contradicts the requirement it leaves in place." — RESOLVED (MODIFIED entry)
- skeptic-design-2.md #1: "A U+FFFF typed or pasted in the app never reaches the new rule, so the promised refusal is not what
  a user sees."
  - "a design decision for request bodies" — RESOLVED (D9)
  - "the multipart `values` part parsed through it, with a parse failure as a `400` that logs no body" — RESOLVED (D9, task
    2.6b, spec scenario)
  - "State which routes get it (patch-set apply and other JSON creates of a dataset included, or why not)." — RESOLVED (D9
    lists them and gives the reason for the others)
  - "Tasks 1.2 and 3.2 must send BOTH forms, raw and escaped." — RESOLVED (tasks 1.2b, 3.2)
- skeptic-design-2.md #2: "The same gap makes the `node-snapshot-persistence` promise false."
  - "either escape at these four parses" — RESOLVED (D10, task 2.6c)
  - "(check it against the parse-size estimate in `RestRequestIssuer.decode`)" — UNRESOLVED. No artifact mentions the
    estimate, and the probe above shows the escape breaks it.
  - "In both cases D8 must list the raw and the escaped result separately for REST, S3 and GCS" — RESOLVED (D8 "the raw and
    the escaped form apart")
  - "task 1.3 and 3.5 must probe both" — RESOLVED (task 1.3 names both forms; 3.5 follows D8)

### Criterion drift

Unchanged: the Goals sentence is the one rounds 1 and 2 recorded.

### Verdict: REFUTE

One narrow point is left. The rest of the plan is sound.

### Change Requests

1. **D10's escape uses up to about 2.5 times the memory the REST read has reserved.** `RestRequestIssuer.decode` reserves
   `estimateParseBytes` BEFORE it decodes, and that number is documented as an upper bound (HEL-1961, "at least 1.10 x the
   measured reading of every shape"). U+FFFF is 3 bytes in the body and becomes 6 characters, which is 12 bytes in a string
   that also holds one non-Latin character. Measured above: a priced-at-34 MB body needs 88 to 96 MB, where the same code
   without the replacement needs 36 to 40 MB. A remote server chooses the body, so several such pages at once pass the
   384 MB pool while holding far more. The opt-in reads (16 MiB) and the object parsers (Parquet child output up to 40 MiB)
   have the same growth and only a value count and a permit in front of them.
   Required, in D10 and task 2.6c:
   - say how the growth is bounded at each of the four parses. Small ways: add a cost per raw U+FFFF to the claim, from the
     allocation-free scan of the bytes that already runs there; or refuse with a curated message a fetched body that holds
     more than a small fixed number of them (then the node-snapshot spec must state that limit); or an equivalent that does
     not grow the text;
   - add the "one wide character, then all U+FFFF" shape to `DefaultReadHeapSpec`, so the estimate is shown to hold.

### Non-blocking notes

- The replacement is exact for jsonb text (D5), not for text from outside. A backslash directly before a raw U+FFFF is
  invalid JSON, and after the replacement it parses as a backslash plus the five letters `uffff` (probe: `a`, backslash,
  U+FFFF gives a 7-character string). A dataset route would then store different text instead of answering `400`. No real
  client sends it. If the request and fetch parses do not replace a character that follows an odd run of backslashes, the
  answer stays "not valid JSON".
- `openspec validate dataset-cells-read-back --strict` exits 1: tasks 2.x and 3.x sit under heading 1. Number the
  `### Backend` and `### Tests` headings as `## 2.` and `## 3.`.
- The refresh route falls through to its body-less branch when the JSON unmarshaller rejects an empty body. D9's
  unmarshaller must keep that rejection, or a CSV refresh breaks.
