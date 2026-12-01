## Context

See proposal.md (Why). The spec builds a real run against a lane database and a `FakeInsightModel` that records each
request; `model.requests(i).user` is the full user prompt, which embeds a JSON document between
`InsightPrompts.OpenTag`/`CloseTag` (`backend/src/main/scala/com/helio/domain/insights/InsightPrompts.scala`). That JSON
carries random Output UUIDs, `capturedAt` instants (microsecond fractions) and the cited data values. Four assertions
match a bare digit string against the whole prompt: lines 222 (`include("600")`), 288 (`not include "222"`), 298
(`include("222")`), 318 (`include("902")`). A fixed three-digit string occurs in a random UUID at about 30 x 16^-3 = 0.7 % per distinct UUID;
render 1's prompt carries two distinct UUIDs plus microsecond timestamps, so about 1.5-2 % per run.

## Goals / Non-Goals

**Goals:** a probe-confirmed root cause; assertions that depend only on the data values the render read; no loss of
what the ER1 tests prove (render 1 reads only run 1's committed data; the tick pass catches up run 2's data).

**Non-Goals:** production changes, timeout changes, restructuring the ER1 latch/gate choreography (it is already
latch-controlled: `releaseRender1`, `reached`, `commitGate`).

## Decisions

1. **Probe before edit (systematic-debugging law), on a replayed prompt.** Output ids are minted by
   `outputRepo.insertInternal` (`InsightRenderFixture.scala:149`) and cannot be seeded without repository changes, which
   are out of scope, so the probe does NOT use a live run. It replays the verbatim attempt-1 prompt from the CI log
   (`run-46598503208-a1.txt:11902`, saved as a committed `.txt` test resource or inline string in a probe test): the OLD
   `should not include "222"` fails on it, while its cited `amount` values are {10, 20} (run 1's). Separately, the
   unmodified spec file runs repeatedly under bounded CPU pressure (C4 cap, stated count) to check for any OTHER failure
   mode (for example latch timing). If a non-substring failure appears, stop and report it before editing.
   Alternative rejected: bumping timeouts. The evidence shows no timing failure.
2. **Assert on parsed values, pinned per site.** A spec helper takes a prompt, extracts the JSON between
   `InsightPrompts.OpenTag`/`CloseTag`, parses it with spray-json and returns the set of numeric `value`s (as Doubles) of
   citations whose `field == "amount"`. Nothing else (no `amount.current`, no derived fields). Each site asserts exact
   set equality: :222 -> {500, 600}; :288 -> {10, 20} (stronger than "does not contain 222": it also fails on reading
   nothing); :298 -> {111, 222}; :318 -> {901, 902}. `amount.current` is not asserted anywhere.
   Alternative rejected: hex-free sentinel values (every digit is hex). Alternative rejected: anchored regex
   (`"value":222.0`); brittle to number formatting and still a string match.
3. **Apply to all four sites**, not only line 288, since the positive checks can pass vacuously the same way.
4. **Mutations (red-first evidence).** Each evidence `.txt` names the file:line that went red; the expected red line is
   stated here in advance. Line numbers refer to the pre-change file; the executor maps them to the rewritten lines.
   (a) **Render 1 reads run 2's data** (test-side mutant of the ER1-overlapping test): move `commitGate.success(())` and
   `awaitDb(run2)` to BEFORE `releaseRender1.success(())`, and give run 2 a no-op `InsightRunTrigger` in the mutant so
   render 2 cannot send first. Render 1 then reads run 2's committed rows. Expected red: the rewritten :288 assertion
   ({111, 222} != {10, 20}). A red on any other line does not count; if it lands elsewhere, report and adjust the mutant.
   (b) **ER1 catch-up broken** (production mutant): `InsightSchedule.scala:40`, drop `.minus(overlapGrace)` (or pass
   `Duration.ZERO`). Expected red: :297 `model.sends shouldBe 2` (the catch-up never sends). This proves the test still
   catches the ER1 defect; it cannot reach :298 and is not claimed to.
   (c) **Vacuity of the old positive checks, and teeth of the new ones** (replayed prompt, no live run): on the CI-log
   prompt (data {10, 20}, an id containing `222`), the OLD :298-style `include("222")` passes (vacuous) while the NEW
   {111, 222} check fails. This is the red-first evidence for the :298 replacement's independent guard (the catch-up
   render's data is run 2's). Same construction shows :222 and :318's old checks are equally open.
   Revert every mutation; record outputs as `.txt` evidence in the change dir.
5. **Determinism proof.** Run the full spec file repeatedly (a stated count, at least 30 runs of the ER1 test,
   e.g. a looped `testOnly`) with up to 3 nice'd CPU-burning workers stopped by exact PID. The determinism claim rests on
   removing the random input from the assertion; the repeated runs only check for other failure modes and cannot alone
   rule out a 2 % flake. The report's wording says so.

## Risks / Trade-offs

- [Helper parses prompt format] -> it uses `InsightPrompts` tags, the same constants production uses, so a format
  change breaks the helper loudly rather than silently.
- [Repeated runs cannot prove a 1-2 % flake gone by count alone] -> the parsed-value assertion removes the random
  input from the assertion entirely; repeated runs only check for any other failure mode.

## Planner Notes

- Self-approved: test-only scope, `skip_specs: true`, no escalation (no production race in the evidence).
- The known-flake list lives in the driver brief; this change reports its removal rather than editing a file.
