## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at HEAD 4d3988e12b438b0486e7216ebd26f565c5e656e9 (change dir untracked). Paths are under `backend/src/main/scala/com/helio/`.
No server, DB or test run: findings come from reading the code and from arithmetic on the repo's constants. Heap behaviour is not measured here;
tasks 1.3, 1.4 and 3.2 have to prove it.

### What I verified (with evidence)

- `prior-reports.sh ... skeptic-design` answered `READY count=3`; I read all three reports in full.
- `openspec validate charge-remaining-schema-reads --strict`: valid.
- Drift in SQL is feasible. `copyLastSourceSchemaBaseline` (`PipelineLastRunOps.scala:118-151`) already holds the canonical-type SQL, the owner scope, the
  missing-source case (`[]`) and the bad-shape test. `PipelineSchemaDrift.diff` is by last entry per name with name-sorted output, which the design keeps in Scala.
- The drift arithmetic now fits (Sleeper, pool 352 MiB): list 156.1 + fully added drift 30.1 + two deriving steps 60.1 = 246.3 MiB. Before it was 371.3.
- `assemble` can use the batch read: `pipelineService.listSummaries` is owner-only (`PipelineContextAnalyzeReads` relies on the same), and `buildPipeline` uses only
  position, type, output column names and `validationError` of the analyze answer.
- `listSummaries`-based `assemble`, `pipelineDetail` and the routes are the only callers of `analyze`. `analyzeProposal`, capabilities, expression validation and concise
  analyze are called from `PipelineRoutes` only. `schemaAtNode` is called from the patch-set resolver only. D4 names all of them.
- A patch-set data-source edit is a rename or a delete; its request cannot rewrite a stored list (`PatchSetDataSourceResolvers`), so D7's reuse of the held list
  by later edits cannot go stale inside one set.
- `schemaHold` keeps the unit for a `SchemaResponse` until the bytes are written, with a content length (`SchemaHold.scala`), as D4 needs.
- `ColumnSchemaInference`: `rename` and `cast` copy every entry, `compute` appends one entry and builds a transient name set and type map. D4 and task 1.3 name these shapes.

### Stated selection criterion

"no uncharged whole-list parse left, by construction; concurrent wide reads never exhaust the heap; no refusal for an
ordinary workspace because the pool is full." (design.md, Goals)

### Prior change requests

skeptic-design-1.md
- #1 "**D1 silently empties the refresh response of CSV, text, PDF and image sources, and D8 would not catch it.**" (path; guard) — RESOLVED (D6 bullet 1; D1
  `fromDomain(ds, columns)`; D8; tasks 2.7, 3.4).
- #2 "**D4/D9: the analyze claim ends before the memory it admits is gone, and the heap proof has no pass condition.**" (hold until written; pass condition) —
  RESOLVED (D4 streams from the charged lists on the unit; D9 bullets 2-4; `assemble` now keeps nothing wide after its claim).
- #3 "**D5 takes a claim, a per-user slot and a possible 503 for ordinary source pages.**" — RESOLVED (D3, D4, spec, task 3.1).
- #4 "**D5: the charge covers one batch, but the design allows two.**" — RESOLVED (D5 "No prefetch").
- #5 "**D5: a batch read is not bounded against change, except for split sources.**" (bound, comparison, deletion, mixed row, bad shape) — RESOLVED (D5).
- #6 "**D6: no outcome is given when the previous list cannot be charged after the config was already saved.**" — RESOLVED (D6 bullet 3, which now also releases the
  inference's charge first).
- #7 "**Missing spec delta.**" — RESOLVED (MODIFIED requirement present).

skeptic-design-2.md
- #1 "**D4/D9: wide analyzes are not serialised by the pool, so the heap goal and the spec scenario are not met by this design.**" (choose one; per-step objects; D9
  runs) — RESOLVED (option (a), drift arrays now included; D9 bullets 2, 3).
- #2 "**D4 does not cover the services that call `analyze` outside its route.**" — RESOLVED (D4 last two bullets; workspace-context spec; task 2.5; D9 bullet 4).
- #3 "**D4 puts `schemaAtNode` in the wrong group, which makes some patch sets fail on an empty pool.**" — RESOLVED (own `RowsHold` per check; spec; task 3.1).

skeptic-design-3.md
- #1 "**D4: a Sleeper-sized analyze is refused on an EMPTY pool as soon as the source has drifted and two steps derive a list.**" — RESOLVED (the baseline is never
  read into the JVM; D9 and 3.1 have the drifted case; arithmetic above).
- #2 "**D4: the drift arrays are still built as a JSON tree.**" (stream; charge; skip when equal; test cases) — RESOLVED (D4 drift bullet; task 2.4c; D9 "fully changed
  baseline"; an equal baseline streams back nothing; 3.4 covers the four streamed bodies).
- #3 "**D4/D9: `assemble` (and the assistant's pipeline detail) release the claim before their large allocation, so the Goal is false for them.**" (one of three
  fixes; D9 runs) — RESOLVED (second option: over 20,000 step columns becomes `stepsError`; spec changed to match; D9 bullet 4 runs both three at a time).
- #4 "**D7: a patch set that edits a wide source and also checks an Output on it always fails, and is told to retry.**"
  - "reuse the list the request already holds ... add one spec" — RESOLVED (D7; spec scenario; task 3.1, both orders).
  - "The own-charges rule should apply to every `SchemaUnit` charge in this change" — RESOLVED (D4, `openFor` and `charge`). One claim outside those two methods is note 1.

### Criterion drift

Unchanged from rounds 2 and 3.

### Verdict: CONFIRM

The four points of round 3 are fixed in design, spec, tasks and pass conditions. What is left is narrow, and the spec already decides each case.

### Non-blocking notes

Put notes 1 and 2 into tasks 2.4b, 2.4c and 3.1 before execution. An implementer who follows only the literal text of D4 would get them wrong.

1. **Own-charges rule and `unit.sqlRowsClaim`.** D4 puts the rule in `SchemaUnit.openFor` and `charge`. But inside a request with an open unit, `schemaAtNode` and the
   dry-run reads claim through `unit.sqlRowsClaim`, a separate zero-wait `RowsHold` that does not know what the unit holds. A patch set that renames wide source A (327.6 MiB)
   and adds an Output over a different wide source B (156.1 MiB) gets the busy 503 on an empty pool, every time. The spec says such a charge "SHALL be refused as too wide,
   never as busy". Apply the same check there (unit held + new claim > capacity), and add this case to 3.1.
2. **Wide baseline, ordinary current list.** A user who narrows a Sleeper source (which the too-wide text advises) then has an ordinary list and about 656,000 removed
   columns until the next run. The list step is within the floor, so no unit is open when the drift stream passes 20,000 rows, and today's `SchemaUnit.charge` answers busy
   on a unit that is not open. Count the baseline in the precount, or call `openFor` before the stream, so that the 10 s wait is not spent while a database stream is open.
   D9 has only the narrow-to-wide direction; add wide-to-narrow to 3.1.
3. The drift version check ("one repeat, then busy") also applies to ordinary sources, and every dataset row append writes `updated_at`. Main has no such check. Within the
   floor, prefer accepting the later version, or read list and drift in one transaction, so an append-heavy dataset never gives a 503 on analyze.
4. The derived charge is taken after the whole projection. Its uncharged peak grows with the number of `rename`/`cast` steps (estimate 17.5 MiB per step on Sleeper, twice that
   for a non-owner). Two concurrent pipelines with about 25 or more such steps could pass 1,536 MiB before they are refused. Charging as each step is projected closes it.
5. When every column of a Sleeper-sized source changed name, the drift is about 156 MiB removed plus 30 added. With the list that is about 342 of 352, so one deriving step is
   refused as too wide on an empty pool. C1 says stop and report such a refusal; record it in `measurements.md` as known.
6. Wording: `workspace-context-assembly` says a pipeline over ordinary sources never degrades on a full pool, while D4 answers "only the pipelines within the floor", a
   running total over all pipelines. A workspace of more than 20,000 ordinary columns in total meets the design but not that sentence. Since `assemble` reduces pipelines one by
   one, it can read those per pipeline within the floor; otherwise align the sentence with `pipeline-context-analyze-read`.
7. The 1.3 fit may raise the 48 bytes: `compute`'s transient set and map are likely above 30 MiB on Sleeper. That part is per step, not additive, so charge it as a phase
   rather than in every derived vector.
