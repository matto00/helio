## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 176c5473eb020489403c0a37bbe6f533e0e49362. The branch has no commits yet, and the change dir is untracked.

### What I verified (with evidence)

- **Spawn-cwd guard:** `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio branch=task/adopt-followup-triage-policy/HEL-1955`.
- **Round-1 CR 1 (`.cursor/**`) is addressed.** design.md Context now lists `.cursor/rules/agent-workflow.mdc` and `.cursor/skills/linear-ticket-delivery/SKILL.md`. Task 1.1's grep scope includes tracked `.cursor/**`, and task 2.5 adds a one-line pointer to both. I read `.cursor/rules/linear-ticket-skill.mdc` (18 lines). It only routes to the delivery skill and says nothing about follow-ups, so it needs no pointer. The SKILL.md "follow-up notes" line is at :163, as claimed.
- **Round-1 CR 2 (task 2.6 range) is addressed.** The check is now `git diff $BASE_SHA...HEAD` plus `git log --format=%B $BASE_SHA..HEAD`, with the base from `resolve-review-base.sh`, plus `pr-notes.md`. Main's commit 7ac718671 is excluded by construction. Grepping the change dir for the epic id outside the skeptic reports gives 0 hits.
- **Round-1 CR 3 (refactor rule) is addressed.** Decision 3 drops "regardless of size". A latent issue costing 1-2 rounds is fixed in the same PR as its own labelled commit, and more than 2 rounds becomes a follow-up. This follows Rule 2 and keeps the refactor commit behaviour-preserving, without adding a rule.
- **Round-1 CR 4 (pointer shape) is addressed.** Decision 1 and task 2.3 agree: at most 4 lines, rule titles only, no rule text. That leaves no second copy to drift. The earlier contradictory Risks line is gone.
- **Round-1 CR 5 (escalation half of AC 2) is addressed.** Task 4.1 is owned by the orchestrator. It is done when `escalation.raised` is emitted and the answer is recorded in workflow-state.md.
- **Decision 4 (an over-limit file that the PR grows gets split in that PR) is not invented.** I checked the driver's claim against the owner's recorded rule (memory `feedback_fix_in_causing_pr.md`, 2026-12-02): "A file the PR touches that was ALREADY over the limit before the PR is [the cleanup epic's] backlog, not the lane's, unless the PR grows it." Decision 4 matches it, and the design says where the rule came from. This also settles round 1's non-blocking note about this case.
- **Doc inventory against the live tree.** I grepped tracked `.claude/commands/`, `.cursor/`, `.github/` templates, CLAUDE.md, CONTRIBUTING.md, MISTAKES.md, DESIGN.md, README.md, top-level `docs/*.md` and concertino.config.json for `follow-up|followup|spinoff|v0.12|Readiness|~400|400 lines|file-length|stale`. The policy-relevant hits are CONTRIBUTING.md:24 (propose a split), :236 (informational only) and :361 (spinoff tickets), linear-create-ticket.md:127-131 (Project by area), PULL_REQUEST_TEMPLATE.md:17 and SKILL.md:163. The plan covers every one. The hits in `docs/*.md` and DESIGN.md are historical notes, not agent instructions. MISTAKES.md:523 (escalation judgment belongs to the driver) does not conflict. No AGENTS.md exists, and nothing in a tracked doc names "v0.12 — Readiness".
- **No rendered Concertino file is edited.** `git check-ignore -v` confirms `.claude/agents/concertino-orchestrator.md` is ignored (.gitignore:100). Every file the plan edits is tracked: CLAUDE.md, CONTRIBUTING.md, `.cursor/*`, the PR template and linear-create-ticket.md. The upstream proposal targets real anchors: "Triaging a suggested follow-up" at orchestrator.md:1040 and the `effort=small` definition at :1067.
- **Stale close is a proposal only.** Decision 7 builds no script and adds no workflow. No task touches Linear. The trade-offs among options (a), (b) and (c) are written out.
- **Gates.** The `format:check` and `check:openspec` scripts exist in package.json. Prettier ignores `.cursor` and `openspec`, which is harmless. CONTRIBUTING.md is 367 lines, so task 2.1's under-400 check is meaningful.

### Verdict: CONFIRM

### Non-blocking notes

- Task 3.3 cites "Decision 8" for the Readiness name's source, but design.md has only Decisions 1-7. The source is in Decision 5 ("owner ruling 2026-12-02"). The executor should take it from there.
- CONTRIBUTING.md:23, CLAUDE.md:307 and agent-workflow.mdc:18 all say "avoid unrelated refactors". Rule 2 folds small follow-up fixes into the PR. These do not strictly conflict (a refactor is not a finding fix, and the policy acts as the "request"), but the planned grep pattern will not catch them. The executor should list these lines in reconciliation.txt as "unrelated, with reason" so that the "no contradiction" claim covers them explicitly.
- Decision 7's "untouched = `updatedAt` older than 14 days" is bumped by any automated edit, such as a label sync. The PR's stale-close proposal should mention this.
- The "Helio — Platform Readiness" name rests on a driver-relayed owner ruling. The PR body should say so, as task 3.3 already plans.
