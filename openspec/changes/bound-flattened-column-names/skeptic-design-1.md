## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD c4752535723f43631d372a0e052f1965a4f422f5 (the planning artifacts are uncommitted; `git status` shows only the change dir).

### What I verified (with evidence)

Method: I read the code, then compiled the real `JsonFlattener`, `SchemaInferenceEngine` and `TimestampParsing` in `/home/matt/Development/helio/.concertino/scratch/HEL-2205/skeptic-design/` (`Probe.scala`, `Conc.scala`). `out` is today's code. `out2` is the same code with HEL-2203's hashed dedupe and a linear `splitCamel`, which stands for the planned end state.

- **The defect is real, and the red shape is safe.** On today's code, one 2,000-character key over 17,000 fields (a 178 KB body) infers in 16.3 s, allocates 141 GB in total and retains 108 MB. It finishes under `-Xmx1536m`. Its excess cost is 33.0 M, so it is refused under D1.
- **D5 is correct.** `splitCamel` is quadratic. The 141 GB is almost all from it: with the linear version, an 8,600-field batch at the limit infers in 140 ms.
- **The caller list is complete.** `git grep` over `backend/src/main` finds `detectMapPaths` only in `EngineSourceLoadOps` (three times), `SchemaInferenceEngine` and `previewHead`. `inferSchemaFromRows` is called only from the REST driver (twice) and the SQL driver (once). Object formats use `jsonRows` only.
- **D3 and D4 hold.** `SourceInferTestOps`, `PipelineProposalAnalyze`, refresh and preview all map a `Left` through `SourceReadRefusal`. Create passes it to `fetchError`. A run surfaces `SourceReadLimitException`. One new `isLimitError` prefix is enough.
- **Counting past 64 characters** leaves the 25,000 x 60 x 40 case at zero cost, as claimed.
- **Claims that did not hold** are in the change requests.

### Verdict: REFUTE

The approach (count first, `Either`, one gate) is sound. The limit's safety argument is wrong for this ticket's own threat, and two other statements would mislead the executor.

### Change Requests

1. **The limit is justified by a false claim, and small replies can still exhaust the heap** (design D1, Risks bullet 3, task 3.4).
   - Risks says each concurrent read is "bounded and proportional to the reply". It is not. The bound is a constant that a reply of about 50 KB reaches.
   - Measured on the planned end state, with one 4,000-character CJK key over 4,250 fields (a 53 KB body, cost 16,752,390, admitted): the leaves retain 35 MB, leaves plus schema retain 104 MB, and leaves, schema and the JSON text retain 173 MB. The UTF-8 response is another 102 MB.
   - Infer, print and encode, run concurrently on an otherwise empty `-Xmx1536m` heap: 2, 4 and 6 at once pass. **At 8 at once, 3 of 8 hit `OutOfMemoryError`.** That is about 430 KB of replies in total, and the real backend's heap is not empty.
   - Nothing existing stops this. The rows pool does not price names. The four per-principal slots are released when the read's future completes (`RestApiConnectorDriver.withReads`), before the response is serialised or the schema is persisted.
   - Task 3.4 would not notice. It measures one read, and only that it "flattens".

   Required:
   - (a) Correct the Risks statement.
   - (b) Choose the limit from a measurement of the whole inference path at the limit (names, display names, response or persisted JSON, non-Latin-1 key), at a stated concurrency. Either lower the number or price the names in an existing pool. "Existing number" is a preference, not a safety argument. The large ordinary batch costs 0, so there is room to go lower.
   - (c) Give task 3.4 a pass condition for that path and that concurrency under `-Xmx1536m`.
   - (d) Update the number in D1, the spec delta and task 2.1 if it changes.

2. **Task 3.4 cannot be run in the planned order** (tasks 3.4 and 3.6; Risks bullet 4).
   - The corner "the most fields the limits admit with 64-character names" is hundreds of thousands of fields in one object.
   - `leaves` dedupes through a `ListMap`, which is quadratic. Measured today: 20,000 fields take 0.6 s, 40,000 take 3.0 s and 80,000 take 11.5 s. A 900,000-field object would take tens of minutes or more per call.
   - The hashed map comes only from HEL-2203 (its D3a), which has no implementation on its branch yet. This plan merges main in 3.6, after 3.4.

   Required: either make the hashed dedupe part of this change (one line, same output, because the result is then sorted by path), or state that 3.4 runs only after HEL-2203 is merged in, and what happens if HEL-2203 has not landed.

3. **D2's claim that "(a) never refuses a batch that (b) would accept" is false.**
   - `mapPaths` is keyed by string, so a literal dotted key can hide a nested object of the same path.
   - Run on the real code: six rows of `{"a.b": {"id<i>": i}, "a": {"b": {"LONG": {"c0": {...}, "c1": {...}}}}}` give `mapPaths = Set(a.b)`, and `leaves` returns only `a.b`. Pass (a) still visits and charges `a.b.LONG.*`, while pass (b) charges none of it. With a long enough key, (a) refuses a batch whose cost under D1 is near zero.
   - Refusing is safe and the same for every caller, so the behaviour can stay. The stated rule cannot.

   Required: correct D2, and make the spec delta say that a batch is refused when either count passes the limit. Today it says a batch at or under the visited-name cost SHALL be flattened, which contradicts this case. Alternatively, make (a) skip what (b) would skip.

### Non-blocking notes

- An empty top-level key gives an empty prefix, so `{"": {"x": 1}}` builds no name for `x`. Say whether such a name counts as top-level (cost 0), and put it in the boundary tests.
- D7 covers inference refusing where a run loads. The reverse also exists: a paged source's preview sees only page one, while a run sums every kept page and may refuse. Mention it.
- The red specs take about 16 s per inference on today's code. Give them an await long enough that they fail on the assertion and not on a timeout.
- D5: lower-case each whole word, not each character (Greek final sigma depends on its position in the word). Include that in the old-vs-new inputs.
