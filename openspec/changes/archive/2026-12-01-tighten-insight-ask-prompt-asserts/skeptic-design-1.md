## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 4e1ae4b2a5ec346a5c6c846b4a51bb444f64fdeb (change dir untracked, no code changes yet).
Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=task/tighten-insight-ask-prompt-asserts/HEL-1919`.

### What I verified (with evidence)

- **Renderer check location and shape.** `InsightRendererSpec.scala:75-76` are
  `client.requests(1).user should include("rejected")` / `include("'999'")`, on the retry user prompt. Confirmed.
- **D1 parse is sound against production code.** `InsightPrompts.user` (InsightPrompts.scala:36-40) builds
  `instruction + custom + note + "\n<insight_data>\n" + pack + "\n</insight_data>"`. The first prompt comes from
  `InsightContextBuilder.scala:34` (`retryNote = None`). The retry comes from `InsightRenderer.withinBudget` (`Some(note)`).
  So the first prompt's pre-`OpenTag` text (`instruction+custom+"\n"`) really is a prefix of the retry's
  (`instruction+custom+"\n"+note+"\n"`). Removing it and trimming gives the note exactly.
  `noteFor` (InsightRenderer.scala:91-92) matches the literal the design pins. The data block is
  `built.pack.serialized` in both requests, so "retry data block == first data block" is a valid invariant.
  The over-budget fallback (`withinBudget` returns `built.user`) yields an empty note. The exact-note assertion
  would catch that.
- **Ask check location and shape.** `AskDataServiceSpec.scala:254` is `include("99")` on
  `t.requests(1).messages.last`. `AskDataService.scala:68` appends `AskPrompts.correction(reasons)` as the last
  user message of the retry. `AskPrompts.scala:22-24` is the header line, then the `- <reason>` lines, then
  `\n` and a non-bullet trailing instruction. D2's helper (require the exact header, collect the bullets, stop at
  the first non-bullet) matches this format exactly.
- **Split premise.** `InsightRenderServiceSpec.scala` is 638 lines. CONTRIBUTING.md:24 sets a ~250-line soft
  budget and says to propose a split above ~400. There are 11 top-level `should` blocks
  (lines 73, 89, 204, 361, 404, 447, 461, 492, 542, 562, 586). The largest, "the guards", runs 204-360
  (~157 lines), so every proposed grouping fits under ~250 with imports. Class-level members are only lines
  36-71 (`ec`, `harnessEc`, lifecycle, `hour`, `wired`, `amountsRead`), which is exactly D4's base-trait
  list. No other class-level helper would be lost.
- **Split safety.** `OutputHistoryApiHarness.startHarness` (line 67) starts a fresh embedded Postgres per class.
  The tick-pass tests already call `isolate(fx)`. No build or CI file names `InsightRenderServiceSpec` (grep over the
  tree, excluding archives). `build.sbt` `testGrouping` hashes classes into groups and lists no names, so new classes
  need no registration.
- **AC coverage.** AC1 (parsed-data assertions plus a mutation for each) maps to D1, D2, D6 and tasks 1.2-1.4.
  AC2 (split, no test lost) maps to D4, D5 and tasks 1.5-1.6. Driver additions are covered: never committing a
  mutation (D6, C5), before/after counts and names (D5), the split being structural only (proposal non-goals, plus
  D5's body-identity check), `amountsRead` reused (D3), and the sibling-lane files avoided (C7, non-goals).
  The reading of "parsed data" as the note and reason list, rather than the data block, is honest: neither
  check targets the data block. The planner recorded this reading in premise-validation.md.
- **No placeholders, contradictions or contract impact.** The change is test-only, `skip_specs` holds, and no
  API or schema delta is needed.

### Verdict: CONFIRM

### Non-blocking notes

1. **D1 expected reasons:** prefer pinning the literal reason string. Deriving it from `InsightValidator.validate`
   or from the `Rejected` outcome reuses the code path being observed, which makes the check partly
   self-referential. Also, there is no "single-attempt" API: `Rejected` carries the second attempt's reasons. They
   only equal the first attempt's because the fixture repeats `bad`.
2. **D6 renderer mutation:** the suggested mutation needs a fixture edit (a `customPrompt` naming `'999'`). That is
   contrived. A pure production mutation keeps both old `include`s green with no fixture change, for example
   `noteFor` dropping "Write it again using only cited values." or changing its wording or order. The executor is
   allowed to choose, so prefer one of these.
3. **Task 1.7 names a "scalafmt" gate,** but the repo has no `.scalafmt.conf`. Use the configured `backend-test`
   gate and `check:scala-quality` instead.
4. **D5 name comparison:** the sorted-name multiset should be built from the sbt/ScalaTest report, not from grep
   over source. Otherwise a test that never runs would still count.
