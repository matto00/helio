## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at HEAD e7acd522a12a0f1c58f791158a48349b845ef7ae (the change dir is untracked). I re-derived the findings
below from the repo and `gh`. The round 1-3 reports were treated as claims, not facts.

### What I verified (with evidence)

- **Spawn guard:** `READY ambient=/home/matt/Development/helio branch=task/regenerate-e2e-shard-weights/HEL-2074`.

- **Round 3 CR1 ("shard balance is measured in CI", `openspec/specs/e2e-ci-sharding/spec.md`) is addressed by design
  D7.** I re-read the requirement text. D7 does each of the following:
  - It states that the requirement applies and cites the 2026-11-18 precedent.
  - It picks option (b), disclosure, and keeps the parts that need no waiting. `profile.md` gives, for the five D1
    before runs, per-leg median and max of job wall and of the `Run e2e` step, plus the before imbalance using the
    spec's exact definition. The PR CI runs are added as an indicative after sample.
  - It lists each unmet clause: at least 5 after runs, the 25-run before set, the count-based control (none since
    HEL-1361) and the 15 s line (already accepted as unmet at HEL-1361). Each comes with a reason, the owner urgency
    ruling of 2026-12-11.
  - Task 3.2 produces `profile.md`.
  - proposal.md no longer implies compliance.

- **Round 3 CR2 ("legs keep headroom under the job timeout") is addressed by design D8.**
  - D8 says plainly that main misses the 20-min line today and gives the max leg per run with run ids.
  - It says the 22.5-min bar is this ticket's AC bar, not compliance with the requirement.
  - It commits the orchestrator to a Delivery follow-up escalation under the "A leg slower than 20 minutes" scenario,
    naming leg count or per-leg cost as the lever and never the timeout.
  - The proposal cross-references D8.

- **Run candidates match ground truth.** `gh run list --branch main --workflow ci.yml`, run now:
  - 48741413898 (e7acd522a, attempt 2) is still in progress.
  - 48733750326 (attempt 2), 48723777012 (attempt 2), 48699523617, 48693336002 and the fallback 48683549612
    (e1b5d362b) are all success.
  - `origin/main` is still e7acd522a, so no new specs have landed since planning.
  - D1's expected set and its fallback are correct.

- **The D1 gate claim is true.** `scripts/e2e-shard/reports.mjs:13-25` rejects a run unless it has exactly the
  expected number of reports, and rejects any report with `unexpected > 0` or `flaky > 0`.

- **D4 and task 2.5 match the e2e README.** The command is `e2e/README.md:143-146` (`weights ... --list`, with
  `--project=dev` for the list), and the README forbids hand edits.

- **D6 (the CLAUDE.md sentence) matches e7acd522a.** I checked `schemas/panels/panel.schema.json:49-52`:
  - `outputKind` is present only on a live, resolvable Output panel.
  - It is omitted on other panel types, on removed or unbound Output panels, and on other routes.
  - It is exposed to every caller the route admits and is never persisted.
  - The commit includes `PanelListUndecodableKindSpec`, which task 1.1 checks.
  - The target entry is at `CLAUDE.md:164`.

- **No placeholders or TBDs.** Every task has an acceptance signal (an evidence file or a threshold), and tasks map
  onto the ticket ACs and the driver-brief evidence list. Nothing is scoped beyond the ticket plus the folded-in line.

### Verdict: CONFIRM

### Non-blocking notes

- D8's follow-up should also give what the "A leg slower than 20 minutes" scenario asks for: the slow leg's CPU model
  (from its runner-record artifact) and its leg factor against the run's other legs. Without these, the escalation is
  only partly in the scenario's format.
- D7 says the unmet clauses are stated "in design.md and the PR", but no task covers the PR-body text. Task 3.3, or the
  orchestrator's Delivery step, should carry that disclosure into the PR description.
- D7's profile should list the measured run ids explicitly, per the "Before/after report" scenario. They are implied
  by "the D1 set".
