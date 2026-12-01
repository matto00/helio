## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD 85774540b741208c0e7cfe500d2043851d4ae485 (artifacts untracked in the change dir).

### What I verified (with evidence)

- **Root cause (orchestrator claim): CONFIRMED from the attempt-1 logs.**
  `.concertino/scratch/HEL-1918/run-46598503208-a1.txt:11899-11903` and `run-46611088988-a1.txt:1165-1169`
  both fail at `InsightRenderServiceSpec.scala:288` (`included substring "222"`). In both, the prompt's data is run 1's
  (citations `amount` 10.0 / 20.0, `amount.current` 30.0, head rows `"10"`, `"20"`). The only "222" is inside an Output id:
  `c6f9c15c-146b-4734-9222-a04c4fe5e784` and `28d78eb0-0450-460b-88a4-f9e980c0c222`. No production race is visible.
- **Timeout hypothesis from the ticket: REFUTED.** `render exceeded 600 milliseconds` appears once in every log, both the
  failing attempt-1 logs and the passing reruns (`job-142473513289.txt`, `job-142516213899.txt`). In run 46611088988 it is
  at line 1135, immediately followed by the passing "never-answering model hits the render timeout" test (line 1136).
- **The four sites.** `grep '\.user should'` on the spec gives exactly :222 `include("600")`, :288 `not include "222"`,
  :298 `include("222")` and :318 `include("902")`. The design covers all four. The `InsightRendererSpec:75-76` checks are
  different: `'999'` is quoted, so they are out of scope.
- **Helper feasibility.** `InsightPrompts.scala:6-7,39`: the prompt ends `OpenTag\n<json>\nCloseTag`. spray-json is
  already imported in the spec (`JsonParser`). Citations carry `field` and a numeric `value` (`"field":"amount","value":10.0`),
  so filtering on `field == "amount"` with exact-set equality is sound.
- **Fixture.** `InsightRenderFixture.scala:131-151`: Output ids come from `outputRepo.insertInternal`, so a test cannot
  seed them without changing repository code.
- **Catch-up logic.** `InsightSchedule.catchUpDue` (`InsightSchedule.scala:34-41`) is the ER1 guard: `overlapGrace`,
  default 10 min, `InsightRenderService.scala:31`.
- Scope matches the ticket: test-only, no timeout change, escalation path kept for a production race, and the flake-list
  removal is reported to the driver. No placeholders apart from the ones listed below.

### Verdict: REFUTE

Root cause, direction and scope are sound. The mutation plan, which is the evidence the driver brief explicitly requires,
states acceptance signals that cannot happen or are ambiguous as written. An executor following them literally would
have to fake a red or record one from the wrong assertion.

### Change Requests

1. **Mutation (b) cannot turn the line-298 replacement red (design.md Decision 4b, tasks.md 2.3b).** Breaking the
   catch-up ("make the tick pass skip the overlapping run") leaves `model.sends` at 1, so the test fails at line 297,
   `model.sends shouldBe 2`, and never reaches line 298. Revise to:
   (i) name the concrete production mutation, which is the actual ER1 guard: `overlapGrace` to `Duration.ZERO`, or drop
   `.minus(overlapGrace)` at `InsightSchedule.scala:40`;
   (ii) state that the expected red line is 297, the send count;
   (iii) state what the line-298 replacement independently guards, namely that the catch-up render's data is run 2's
   {111, 222}. Its red-first evidence comes from mutation (c) or a test-side data mutation, not from (b). Do not require
   a red that the control flow makes impossible.
2. **Every mutation's evidence must name the assertion (file:line) that went red, and each design entry must state the
   expected line in advance.** For (a), depending on how the lines are reordered, render 2 from `trigger2` can fire before
   render 1 is released. The red could then land on `model.sends shouldBe 1` (:287) or the row-count check, not on the
   rewritten :288 assertion. A red on an earlier line does not show that the new assertion has teeth. Specify the exact
   reorder for (a) and require the red to be on the rewritten :288 assertion; otherwise justify the alternative line.
3. **Mutation (c) and probe 1.1 must say they run on a replayed or synthetic prompt string, not a live run.** Decision 1
   offers "a seeded Output id containing 222" as an option, but Output ids are minted by `outputRepo.insertInternal`
   (`InsightRenderFixture.scala:149`) and cannot be seeded without editing repository code, which is out of scope. Remove
   that option, or specify how an id would be injected without touching production or repository code. The CI-log
   replay (a verbatim prompt from `run-46598503208-a1.txt:11902`) is the clean choice: the old :288 assertion fails on it
   and the new parsed-value check passes, because the cited amounts are {10, 20}.
4. **Remove "plus the derived ones as needed" (Decision 2) and pin the expected set per site.** That phrase leaves the
   helper's contract open. State exactly which citations are compared at each site: `field == "amount"`, a set of
   Doubles. :222 → {500, 600}; :288 → {10, 20}, which is stronger than "does not contain 222"; :298 → {111, 222};
   :318 → {901, 902}. If `amount.current` (the sum) is also asserted anywhere, say where.

### Non-blocking notes

- The collision rate is overstated. A fixed 3-digit string appears in a random 32-hex UUID at roughly
  30 x 16^-3 ≈ 0.7 % per distinct UUID, not 1-2 %. Render 1's prompt has two distinct UUIDs plus microsecond timestamps,
  so the per-run rate is about 1.5-2 %. The conclusion holds; fix the figure.
- Decision 5's 30 repetitions cannot statistically rule out a 2 % flake, which the Risks section already admits.
  The determinism claim rests on removing the random input from the assertion. Keep the report's wording to that.
