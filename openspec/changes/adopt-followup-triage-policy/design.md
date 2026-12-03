## Context

Which docs agents read, verified against the tree (see proposal.md for motivation):

- `CLAUDE.md` is auto-loaded into every Claude Code session in the repo: driver, orchestrator and sub-agents.
- `CONTRIBUTING.md` is a canonical doc bound to executor/evaluator/auditor (`concertino.config.json` `canonicalDocs`).
- `MISTAKES.md` is bound to auditor/orchestrator; it says nothing about follow-ups (no change).
- No `AGENTS.md` exists. `concertino.config.json` carries only `followUpLabel: "Follow-up"`, no prompt text.
- `.claude/commands/linear-create-ticket.md` is tracked and is the repo's own ticket-filing prompt.
- `.cursor/rules/agent-workflow.mdc` ("Apply these rules to all agent-assisted changes") and
  `.cursor/skills/linear-ticket-delivery/SKILL.md` (step 11 asks for "follow-up notes" in the PR) are tracked Cursor
  agent instructions; Cursor is not confirmed retired, so both get a one-line pointer.
- Concertino's orchestrator "Triaging a suggested follow-up" step is rendered (gitignored) from the Concertino repo.

Contradictions found by grep (`follow-up|Follow-up|followup|triage|v0\.12|Readiness|spinoff|~400|400 lines`):
- `CONTRIBUTING.md:24`: "crosses ~400 lines, propose a split in the PR description rather than adding to it".
- `CONTRIBUTING.md:236`: file-size warnings "informational only" (true of the script; reads as "limit is optional").
- `CONTRIBUTING.md` AI Collaborators: "Flag latent issues as separate spinoff tickets" (no size test).
- `linear-create-ticket.md` Project: assign by area, which ignores the placement ladder for follow-ups.

## Goals / Non-Goals

**Goals:** one authoritative statement of the five rules (CONTRIBUTING.md), a pointer from every other doc agents read,
and zero contradicting sentences left. **Non-Goals:** see proposal.md.

## Decisions

1. **Single source of truth in CONTRIBUTING.md `## Follow-ups`**, with the rules in the ticket's own words, lightly
   expanded only where an agent must act (what a "round" is, where to file). CLAUDE.md gets a pointer of at most 4
   lines that names the five rules by title only (no rule text) and the Readiness project name, so there is no second
   copy to drift. The `.cursor` files and the PR template get a one-line pointer. Alternative (full copy in CLAUDE.md)
   rejected: two copies of a policy diverge.
2. **"Round" = one Concertino execution/evaluation cycle** (executor fix → evaluator re-check; a final-gate REFUTE
   round counts the same). Estimated cost ≤ 2 rounds → fold into the current PR; > 2 → follow-up with the Follow-up
   label and a `relatedTo` link to the finding ticket (the existing convention in `linear-create-ticket.md`).
3. **Reconciling refactor discipline with Rule 2 (no new rule):** CONTRIBUTING.md's "Flag latent issues as separate
   spinoff tickets" becomes "size a latent issue by Rule 2": 1-2 rounds is fixed in the same PR as its own clearly
   labelled commit, so the refactor commit itself stays behaviour-preserving; more than 2 becomes a follow-up.
4. **Rule 1 wording:** a file a PR creates or grows past ~400 lines is split in that PR, behaviour-preserving. A file
   already over the limit that the PR does not grow belongs to the file-length cleanup epic (named that way, never by
   id: a PR mention closed it once). A file already over the limit that the PR grows is split in that PR: this is the
   owner's standing "fix in the causing PR" rule (2026-12-02), relayed by the driver, which reads Rule 1's "covered by
   the epic" as covering only untouched files. The limit is per **source** file; Markdown docs (CLAUDE.md, CONTRIBUTING.md,
   MISTAKES.md, DESIGN.md) are not source files. This change still keeps CONTRIBUTING.md under 400 lines.
5. **Placement ladder** stated verbatim, with "standing Readiness project" named "Helio — Platform Readiness" (owner
   ruling 2026-12-02), and "unclear → no project". `linear-create-ticket.md`'s area rule applies to original work only.
6. **Concertino prompts:** not edited here (rendered, gitignored; CLAUDE.md forbids hand edits). The exact upstream
   change is written into the PR body and raised to the driver as a follow-up triage escalation. Proposed upstream text,
   for orchestrator "Triaging a suggested follow-up": step 2 adds "`effort=small` means the work fits in 1-2
   execution/evaluation rounds; `effort=large` means more"; step 5 `standalone` adds "set `project` by the consuming
   repo's placement ladder when it declares one (a `followUpPolicy` doc path in config), else leave it unset"; and a
   note that lint/scan/file-length findings are never triaged, they are fixed in the run.
7. **Stale close (rule 5): proposal only.** Options: (a) Concertino driver step (sweep at each dispatch): runs where the
   queue is already being read, but only while a driver runs, and needs a Concertino change; (b) GitHub Actions
   scheduled job with a Linear API key secret: unattended and auditable, but a new secret, a write-capable credential
   in CI and a workflow that mutates Linear, which this ticket forbids wiring; (c) a repo script (`list` default,
   `--close` opt-in) the driver runs at the weekly backlog skim: cheapest, human in the loop, but depends on someone
   running it. Recommendation: (c) first, run at the weekly skim, promoted to (b) only if skims get skipped. No script is
   built in this change (the ticket asks for a proposal). "Untouched" = Linear `updatedAt` older than 14 days on an
   open issue labelled Follow-up; the close comment is one line, e.g. "Closed: untouched 14 days under the follow-up
   policy; reopen if still needed." Caveat: any automated edit (a label sync, a bot comment) bumps `updatedAt`, so a
   script should prefer the newest human comment or state change where the API exposes it.
8. **Readiness project name** "Helio — Platform Readiness" is a driver-relayed owner ruling (the live ticket still
   says "pick a name and confirm"); the PR body states that source.

## Risks / Trade-offs

- [An agent that only reads CLAUDE.md sees titles, not rules] → the pointer says the rules are binding and where they
  live; CONTRIBUTING.md is already a bound canonical doc for executor/evaluator/auditor.
- [Red-first does not apply to prose] → evidence is a grep of every follow-up-policy site before and after (committed
  as `.txt`), each hit classified as reconciled or unrelated.

## Planner Notes

- Self-approved: docs-only, no external dependency, no API change, no `.husky/**` touched (no gate-chain checklist).
- Self-approved: PR template gets a one-line pointer; `ci.yml` "follow-up" comments are historical notes, unrelated.
