## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed HEAD c706c25278d44bfdd5040ae6d843de8bc15140f6. The planning artifacts are untracked in the change dir: ticket.md, proposal.md, design.md, tasks.md and workflow-state.md.

### What I verified (with evidence)

The cwd guard passed: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/home-shelf-e2e-flake/HEL-1850`.

Round-1 change requests (from skeptic-design-1.md), checked one by one:

1. **Non-existent fallback replaced: ADDRESSED.**
   - design.md Decision 1, "What CI evidence exists", now says plainly that HEL-1850 has no trace, no report and no step or network timing. It lists what does exist: worker order, the warm Vite server, and `load.ndjson` saturation.
   - The "Risks" first bullet now sends a non-reproduction to the escalation, never to a fix built on reasoning.
   - Decision 1, "If no condition reproduces", task 1.3a and Standing Constraint C15 all require an `ESCALATION` with the options `instrument-only`, `hel1633-analogue` and `halt`. They forbid a cause-specific fix. This matches the request exactly.

2. **Reproduction harness matches the CI condition: ADDRESSED.**
   - Decision 1 drops "fresh worker / cold Vite" as REFUTED and cites the skeptic-art evidence. I confirmed that directory exists, with both runs' `e2e-runner-shard-4/load.ndjson` and the 45369037442 `results.json`.
   - The decision explains why a CDP throttle alone is not an analogue.
   - It names three conditions: (i) whole-machine contention at `--workers=2` plus a bounded CPU load, under nice and within the cap; (ii) a CI-order replay so `dbf1280light` overlaps `dbf1440light`; (iii) both combined, with an optional 4x throttle.
   - Each condition's runs and failures are recorded in a committed `.txt` (task 1.3).
   - A replay at 2 workers is feasible: the spec sets `test.describe.configure({ mode: "parallel" })` at line 22, while the global config has `fullyParallel: false` at line 186.
   - Task 1.2 cites the evidence rather than re-deriving it, and adds the `seedPipelineRuns` sync check.

3. **AC loops tied to a demonstrated base failure: ADDRESSED.**
   - Decision 1 has a "Base red, recorded" step.
   - The Risks section adds "AC loops must discriminate".
   - Task 3.0 compares base against fix under the reproducing condition, with the same number of runs.
   - Tasks 3.1 and 3.2 record the base under the same loop and label the loop non-discriminating if the base also passes.
   - Task 2.3 is the mutation re-red under the probe conditions.

4. **AC3 covered: ADDRESSED, and the claim is verified.**
   - The design's Risks section and task 3.6 treat AC3 as a driver-process AC: the test is already on the C11 known-flake list, and this PR does not change that list.
   - I checked the claim against ground truth. `openspec/changes/archive/2026-12-03-split-pipelines-state-files/driver-brief.md:47-48` contains `C11: known flakes ... hel1665-home-phone-stability-dark-summary-first:33 "Home data before the web font" (any width/theme, HEL-1850)`. The claim is true.

Whole-plan judgment:
- **Probe-first:** binding (Decision 1 and C12/C15). The diagnostic recorder covers commit, Home mount, `/api/dashboards` issue and response times, body length and status, so a red run separates causes (a) to (d).
- **Fix at the cause:** Decision 2 maps each cause to a fix. The wait for cause (a)/(b) is a bounded wait on the real precondition: `waitForResponse` is registered before `goto` and its message names `/api/dashboards`. No timeout inflation is planned, and the Non-Goals exclude a global expect change.
- **HEL-1633:** treated as a separate hypothesis. Task 1.1 downloads the only trace first (it expires 2026-12-12). It is folded in only if the trace shows the shared mechanism, at the same bar (task 3.3). Otherwise the PR carries a written "not shared" note and no ticket is filed. This matches the driver brief.
- **Scope:** no drift. Product code is touched only if the probe names it, with a red-first unit test and a `home-page` delta. The ~400-line rule is task 2.4.
- **Placeholders and contradictions:** I found no TODO or TBD. The proposal, design and tasks agree.

### Verdict: CONFIRM

### Non-blocking notes

- Task numbering: 3.6 sits between 3.2 and 3.3. This is cosmetic.
- Condition (i) needs a concrete load level. The executor should record exactly what load it used (process count and command) so the reproducing condition can be repeated for 3.0 and 2.3. Total pressure (2 Playwright workers plus the servers plus the busy loop) must stay within the 3-4 worker cap.
- If the escalation path is taken with `instrument-only`, AC2's green loops are by definition non-discriminating. The PR should say so rather than present them as proof of a fix.
- The design's Context bullet "check `index.html` vs `app.html`" was already settled in round 1: both load the font non-blocking. The executor need not re-spend effort on it.
