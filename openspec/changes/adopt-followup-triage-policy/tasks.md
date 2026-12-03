## Standing Constraints

## 1. Evidence (before)

- [x] 1.1 Run the policy-site grep (pattern in design.md Context) over CLAUDE.md, CONTRIBUTING.md, MISTAKES.md, concertino.config.json, tracked `.claude/commands/*.md`, `.cursor/**` (tracked), `openspec/specs/**`, top-level `docs/*.md` and `.github/PULL_REQUEST_TEMPLATE.md`; commit output as `openspec/changes/adopt-followup-triage-policy/evidence/grep-before.txt`

## 2. Docs

- [x] 2.1 CONTRIBUTING.md: add `## Follow-ups` (five rules per design.md Decisions 1-5); verify the file stays under 400 lines (`wc -l`)
- [x] 2.2 CONTRIBUTING.md: rewrite the ~400-line sentence (General), the "informational only" sentence (Pre-Commit Policy) and the spinoff line (AI Collaborators) per Decisions 3-4; verify by re-reading each
- [x] 2.3 CLAUDE.md: add a `### Follow-ups` pointer (at most 4 lines, rule titles only, no rule text) under Development Rules, naming CONTRIBUTING.md and "Helio — Platform Readiness"; verify no rule text is duplicated
- [x] 2.4 `.claude/commands/linear-create-ticket.md`: follow-ups use the placement ladder for Project; area rule kept for original work; verify step 5 and the acceptance checklist agree
- [x] 2.5 One-line pointer to CONTRIBUTING.md `## Follow-ups` in `.github/PULL_REQUEST_TEMPLATE.md` (Notes), `.cursor/rules/agent-workflow.mdc` and `.cursor/skills/linear-ticket-delivery/SKILL.md` (near the "follow-up notes" line); verify each by re-reading
- [x] 2.6 Never name the file-length cleanup epic by id; verify its id (given in the orchestrator brief, not written here) has 0 hits in `git diff $BASE_SHA...HEAD` and `git log --format=%B $BASE_SHA..HEAD` (BASE_SHA from `resolve-review-base.sh`), and in `pr-notes.md`

- [x] 2.7 `specs/backend-file-size-compliance/spec.md` MODIFIED delta: the apply-proposal requirement's parenthetical no longer cites the removed "must propose a split" trigger; `openspec validate adopt-followup-triage-policy --type change` exits 0

## 3. Evidence (after)

- [x] 3.1 Re-run the grep (same widened scope, before = base tree via `git grep`); commit `evidence/grep-after.txt` plus `evidence/reconciliation.txt` classifying every before/after hit (reconciled / unrelated, with reason)
- [x] 3.2 Run `npm run format:check` (Prettier covers Markdown) and `npm run check:openspec`; both pass
- [x] 3.3 Write `pr-notes.md` in the change dir: upstream Concertino proposal (Decision 6), stale-close proposal (Decision 7) and the Readiness name's source (Decision 8), for the PR body

## 4. Orchestrator-owned

- [x] 4.1 Orchestrator raises the upstream Concertino proposal (Decision 6) as a follow-up triage escalation to the driver; done when `escalation.raised` is emitted and its answer recorded in workflow-state.md (raised 2026-12-02 via `emit-event.sh escalation --raise-only`; the answer is pending with the driver and is recorded outside this archived change)
