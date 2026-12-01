## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed HEAD 85774540b741208c0e7cfe500d2043851d4ae485 (planning artifacts untracked in the change dir).

### What I verified (with evidence)

**Round-1 change requests:**

1. **CR1 (mutation b), addressed.** Decision 4b now names the production mutant (`InsightSchedule.scala:40`, drop
   `.minus(overlapGrace)` or use `Duration.ZERO`) and expects the red at :297 `model.sends shouldBe 2`. It says outright that
   :298 is not reached. I checked this against `catchUpDue` (`InsightSchedule.scala:34-41`). With the mutation the predicate
   becomes `!run.isBefore(att)`. Run 2's `last_run_at` is earlier than render 1's attempt, so the predicate is false and no
   catch-up send happens. Lines :289-294 do not call `catchUpDue`, so :297 is the first assertion that can go red. 4c names
   the separate red-first evidence for the :298 replacement.
2. **CR2 (expected red lines stated in advance), addressed.** Mutation (a) gives the exact reorder: `commitGate.success` and
   `awaitDb(run2)` move before `releaseRender1.success`, and run 2 gets a no-op trigger. The expected red is the rewritten :288
   assertion, and the plan says a red on any other line does not count. I traced it. `renderForRun`
   (`InsightRenderService.scala:92-101`) does not check whether the run is the latest one. No earlier render exists, so the
   digest skip cannot apply. Render 1 therefore sends once, :287 holds, and it reads the committed head {111, 222}, which
   makes :288 red. `InsightRunTrigger.NoOp` exists (`InsightRunTrigger.scala:16-19`), so the no-op trigger is easy to supply.
   Tasks 2.3 requires every mutation's evidence to name its red file:line.
3. **CR3 (replayed prompt, no seeded ids), addressed.** The seeded-id option is gone. Probe 1.1 and mutation (c) replay the
   CI prompt. I confirmed that `run-46598503208-a1.txt:11902` holds the full `<insight_data>` JSON with an id containing
   `9222` and `amount` citations of exactly {10.0, 20.0}.
4. **CR4 (pinned sets, no open-ended clause), addressed.** "Plus the derived ones as needed" is removed. The helper
   contract is: `field == "amount"` citations, a `Set[Double]`, compared by exact equality, with :222→{500,600},
   :288→{10,20}, :298→{111,222} and :318→{901,902}. `amount.current` is not asserted anywhere. The round-1 collision-rate
   figure is corrected (0.7 % per UUID, about 1.5-2 % per run), and Decision 5 now limits what the repeated runs claim.

**Fresh review:**

- **The four sites still match the file.** `grep '\.user'` on the spec returns only :222, :288, :298 and :318.
- **The helper's filter is sound.** It does not match derived fields. In `InsightContextBuilder.scala:136-206`, compare
  citations are `amount.current/baseline/delta/pct/currentAt/baselineAt`, window citations are `<label>.t/.value`, and head
  citations are `head.capturedAt`, `headRowCount` and `rank`. A citation has the bare field `amount` only when it comes from a
  head-row cell (`rowJson`/`valueCell`). So the `{amount}` set is exactly the numeric cell values of the head rows the render
  read, which is the data the ER1 tests care about. The baseline (run 1's sum) in the catch-up prompt is `amount.baseline`, so
  it cannot pollute the :298 set.
- **What the test proves is kept or strengthened.** :288 changes from "not 222" to "exactly {10, 20}", which also fails if the
  render read nothing. The positive checks become exact equality, so they are no longer open to collision.
- **No production race in the evidence.** Both attempt-1 logs show render 1 read run 1's data. Scope stays test-only, and the
  escalation path is kept.
- **Placeholders and contradictions.** I found no TODO or TBD. Proposal, design and tasks agree with each other. Every
  acceptance criterion is covered: the probe (1.1 and 1.2), determinism (2.1, 2.2 and 2.4 with a stated count), the
  mutation evidence (2.3), and the flake-list removal reported to the driver (proposal Non-goals and Planner Notes).

### Verdict: CONFIRM

### Non-blocking notes

- **Replay fixture.** The CI log line carries a GitHub Actions timestamp prefix, sbt `[info]` markers and ANSI escapes.
  Strip them and record how. Keep at least the `<insight_data>` tags and the JSON exactly as they are.
- **Probe 1.1.** Decide whether the replay probe stays in the suite. If it does, it should assert the new helper on the
  replayed prompt; a committed test must never assert that an old assertion fails. Otherwise keep it as scratch and commit
  only its `.txt` output.
- **Missing tags.** When `InsightPrompts` tags are absent, the helper should fail loudly (`fail(...)`) rather than return an
  empty set, so a prompt format change gives a clear message.
- **:318.** That site requires the failed third run (`breakPipeline`) to leave the {901, 902} head snapshot untouched.
  The old `include("902")` already depended on this, but exact equality will expose any partial write. If it fails there,
  treat it as a finding, not a fixture tweak.
