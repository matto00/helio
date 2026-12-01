## Context

HEL-1918 (`openspec/changes/archive/2026-12-01-deterministic-insight-er1-test/`) replaced whole-prompt digit checks in
`InsightRenderServiceSpec` with `amountsRead(prompt)`: parse the JSON between `InsightPrompts.OpenTag`/`CloseTag`,
return the exact set of cited `amount` values, and `fail` loudly when the block is absent. Two analogous checks remain
(verified on main 4e1ae4b2a):

- `InsightRendererSpec.scala:75-76`: `client.requests(1).user should include("rejected")` and `include("'999'")`.
  `requests(1).user` is `InsightPrompts.user(preset, spec, pack, Some(note))` =
  `instruction + custom + "\n" + note + "\n<insight_data>\n" + pack + "\n</insight_data>"`, with
  `note = "Your previous answer was rejected: " + reasons.mkString("; ") + ". Write it again using only cited values."`
  (`InsightRenderer.noteFor`, sanitized by `InsightPrompts.sanitize`).
- `AskDataServiceSpec.scala:254`: `t.requests(1).messages.last.content.flatMap(_.text).mkString should include("99")`.
  That message is `AskPrompts.correction(reasons)` = `"Your answer was rejected for these reasons:\n" + "- <reason>"`
  lines + a fixed trailing instruction.

Neither check is on the HEL-1918 data block itself: both assert the rejected value reached the retry/correction text.
So `amountsRead` does not apply verbatim; the equivalent is to parse the structured part each check is about.

## Decisions

**D1. Renderer retry check parses the note, and pins the data block.** Add a helper that, given the first and the retry
user prompts, returns `(note, dataBlock)`: `note` is the retry prompt's text before `OpenTag` with the first prompt's
pre-`OpenTag` text removed as a prefix (fail loudly if it is not a prefix, or if the tags are missing), trimmed;
`dataBlock` is the text between the tags. Assert:
`note shouldBe "Your previous answer was rejected: <exact reason list>. Write it again using only cited values."` with
the reason list pinned as a literal string recorded from a run (not derived from `InsightValidator`/`Rejected`, which
would reuse the path under test; skeptic-design-1 note 1),
and the retry data block equals the first request's data block. Rationale: an exact note can only be satisfied by the
note; ids/pack text can no longer satisfy it.

**D2. Ask correction check parses the reason bullets.** Add a helper that takes the corrective turn's text, requires the
exact header line `Your answer was rejected for these reasons:` (fail loudly otherwise), and returns the `- ` bullet lines
as a `Vector[String]` (stopping at the first non-bullet line). Assert the vector equals the exact expected reason list
for `"Revenue fell 99 percent."` (pin the literal reason(s) the validator produces today; the executor records them
from a run, not from memory). The header itself is not re-asserted beyond the helper's loud failure.

**D3. Where helpers live.** `amountsRead` moves out of `InsightRenderServiceSpec` into the base trait of the split
(D4), unchanged. D1's helper stays private to `InsightRendererSpec` and D2's private to `AskDataServiceSpec` unless the
executor finds a second caller (none expected) - no new shared object for a single caller.

**D4. Split of `InsightRenderServiceSpec` (638 lines).** Extract the class-level setup (implicit ec, `harnessEc`,
`beforeAll`/`afterAll`/`beforeEach`, `hour`, `wired`, `amountsRead`) into a trait in the same package, e.g.
`InsightRenderServiceSpecBase` (extends the same mixins: `AnyWordSpec with Matchers with BeforeAndAfterAll with
BeforeAndAfterEach with InsightRenderFixture`). Then move whole top-level `"..." should { }` blocks into new concrete
spec classes, each file under ~250 lines, grouped by subject, for example: run + prompt helper; guards (incl. ER1);
quota + model resolution; coalescing + tick pass + events + manual refresh + inputs (split further if over 250).
The executor picks final groupings and names, keeps block order inside a file, and deletes the original file.
Each new class starts its own embedded-postgres harness; with 4-5 classes this adds a few harness starts per backend
run, which is accepted (other insight specs already do the same).

**D5. No-test-lost proof.** Before the split, run the original spec and record per-file and total test counts and the
full list of test names (suite + full test name) from the sbt report. After, run all new specs and record the same.
Total count and the sorted name multiset (ignoring suite name), both taken from the sbt/ScalaTest run report, never
from grep over source, must be equal. Also a mechanical body check: a script in
scratch extracts each `"..." in { ... }` block's text (whitespace-normalised) before and after and shows they are
identical, so no assertion changed in the move. Both outputs committed as `.txt` in the change dir.

**D6. Mutations (never committed).** For each tightened check, one reverted mutation, recorded as `.txt` with the
old-assertion result and the new-assertion result side by side:
- Renderer: break the note so the old check still passes, e.g. `noteFor` drops the reasons and the needle lands
  elsewhere in the prompt (a fixture `customPrompt` or an Output field naming `'999'`/`rejected`); the old `include`s
  stay green, the new exact-note check goes red.
- Ask: break `AskPrompts.correction` to echo the rejected answer text instead of listing reasons (e.g.
  `"Your answer \"Revenue fell 99 percent.\" was rejected"`); old `include("99")` green, new bullet check red.
Preferred (skeptic-design-1 note 2): a pure production mutation needing no fixture edit, e.g. `noteFor` dropping or
rewording "Write it again using only cited values." while still containing `rejected` and `'999'`. The executor may
choose a different mutation if it states why it is a realistic defect the old check misses. Red
first (C12): the new assertion is written and shown red against the mutation, then green against unmodified code.

## Risks / Trade-offs

- Pinning exact reason strings couples the test to the validator's wording: acceptable, the tests are about the
  wording reaching the model; a wording change shows up as a clear diff.
- More harness starts in CI from the split (D4): small; the alternative (one file over budget) is what the ticket
  rejects.

## Planner Notes

- Self-approved: interpretation of "assert on the parsed data" as parsing the retry note / correction reasons (the
  part each check is about), since neither check targets the data block. Recorded as minor premise staleness in
  `.concertino/runs/HEL-1919/evidence/premise-validation.md`.
- Self-approved: helpers stay private per spec (single caller each); `amountsRead` moves only as part of the split.
- Gate-chain: no `.husky/**` or hook script is touched.
