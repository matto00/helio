## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: a1eb38971fc172c425ac36e10e877da28e7d5143. Diff base resolved live by `resolve-review-base.sh` (exit 0): 85774540b741208c0e7cfe500d2043851d4ae485.
Code diff: `InsightRenderServiceSpec.scala` (+44/-4) and one new test resource. No production file changed.

### What I verified (with evidence)

- **Spawn-cwd guard**: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/deterministic-insight-er1-overlap-test/hel-1918`.
- **Root cause, checked against the CI logs myself and not taken from the probe file.**
  - I fetched `gh run view 46598503208 --attempt 1 --log-failed`. Line 11903 reads `included substring "222" (InsightRenderServiceSpec.scala:288)`.
  - I stripped line 11902 (the prefix, ANSI codes and `[info]`). The result is byte-identical (`cmp`) to line 2 of the committed fixture `er1-overlapping-ci-prompt-run-46598503208.txt`.
  - In that prompt, the cited `amount` values are 10.0 and 20.0, which is run 1's data. The only `222` is in Output id `c6f9c15c-146b-4734-9222-a04c4fe5e784`.
  - The second failing run, 46611088988 attempt 1, shows the same thing: amounts 10.0 and 20.0, and the only `222` is in id `28d78eb0-0450-460b-88a4-f9e980c0c222`.
  - So render 1 read the correct data both times, and the failure was a substring collision with a random UUID. There is no production race and no timeout cause. The ticket's 600 ms hypothesis is correctly rejected.
- **The test still proves ER1.** I read the rewritten test at lines 296-341.
  - :327 `amountsRead(requests.head.user) shouldBe Set(10.0, 20.0)` is strictly stronger than the old `should not include "222"`. It also fails if render 1 read nothing or read a mix of both runs.
  - :337 `Set(111.0, 222.0)` replaces `include("222")`, which could pass vacuously.
  - The latch and gate choreography is unchanged.
  - The helper reads only citations whose `field == "amount"` from the JSON between `InsightPrompts.OpenTag` and `CloseTag`. It fails loudly when the tags are missing or a value is not numeric, and a test covers the missing-tag case.
- **Fresh gate run**: `nice -n 19 sbt -J-Xmx3g "testOnly com.helio.services.insights.InsightRenderServiceSpec"` with ANTHROPIC_API_KEY empty. Result: `Tests: succeeded 37, failed 0`, rc=0, including both HEL-1918 helper tests and both ER1 tests.
- **My own mutation run of production mutant (b)**: in `InsightSchedule.scala:40` I changed `att.minus(overlapGrace)` to `att`.
  - Result: RED, `1 was not equal to 2 (InsightRenderServiceSpec.scala:336)`, 36/1.
  - I reverted it with `git checkout -- <file>`. `git status` then shows only the untracked evaluation-2.md.
  - This confirms that the rewritten test still catches the ER1 catch-up defect.
- **Mutant (a)**, where render 1 reads run 2's data: I did not re-apply it. The evaluator's raw log `eval-c2-mut-a.log` in the lane scratch dir shows `Set(111.0, 222.0) was not equal to Set(10.0, 20.0) (InsightRenderServiceSpec.scala:328)`. That agrees with the executor's `mutations.txt`, so it was reproduced independently twice.
- **Determinism**: the raw logs `det-1.out` and `det-2.out` each contain 35 lines `Tests: succeeded 37, failed 0` and 0 `failed [1-9]` lines, which matches `determinism.txt` (70 runs). The baseline was 2 failures in 34 runs on the unmodified spec, both the same `:288 included substring "222"` with UUID collisions. `determinism.txt` correctly says the claim rests on removing the random input from the assertion.
- **Other whole-prompt substring assertions that could collide the same way**: I grepped all backend tests for digit-string `include` and `not include` checks on prompts, messages, bodies and serialized output. Remaining hits:
  - `InsightRendererSpec:75-76` (`include("rejected")` and `include("'999'")`) and `AskDataServiceSpec:254` (`include("99")` on the corrective-turn text). These are positive checks, so a collision cannot make them fail.
  - `AskRoutesSpec:185` `not include "99"` runs on a fixed `{code, reasons}` body with no ids.
  - `PipelineRunServiceSpec:2221` `not include "3303"` runs on a pure function with fixed input.
  - `AskDataServiceSpec:108` and `:383-384` compare full UUIDs, which cannot collide by chance.
  - `InsightContextBuilderSpec:122` and `:138` run on fixed inputs, and their words contain non-hex letters.
  - None of these has the random-UUID collision mode. Within `InsightRenderServiceSpec`, no `include` checks on prompts remain apart from the fixture self-check at :79.

### Acceptance criteria

1. Root cause confirmed by a probe: met. The probe replays the verbatim CI prompt, and the second CI failure plus the 2/34 local baseline show the same signature.
2. Deterministic without weakening what it proves: met. The assertions are exact sets, which is stronger, and mutant (b) is red.
3. Remove it from the known-flake list: the list is held in the driver brief, outside the repo. Per the ticket, the orchestrator must report the removal to the driver. There is nothing to change in the repo.

### Verdict: CONFIRM

### Non-blocking notes
- `InsightRenderServiceSpec.scala` is about 639 lines, past the CONTRIBUTING soft budget. A split could be proposed as a follow-up.
- `AskDataServiceSpec:254` `include("99")` and `InsightRendererSpec:76` are whole-message positive includes. They cannot flake, but if the corrective text ever echoed ids they could pass vacuously. Optional tidy, out of scope.
