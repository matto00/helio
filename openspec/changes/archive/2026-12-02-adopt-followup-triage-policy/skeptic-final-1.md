## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 85d6b170144e7737da2d97f4a19195e4952ae749 against the live-resolved base 176c5473eb020489403c0a37bbe6f533e0e49362 (`resolve-review-base.sh`, exit 0).

### What I verified (with evidence)

- **Spawn-cwd guard:** `READY ambient=/home/matt/Development/helio branch=task/adopt-followup-triage-policy/HEL-1955`.
- **Diff scope:** 6 tracked docs (CLAUDE.md, CONTRIBUTING.md, `.claude/commands/linear-create-ticket.md`, `.github/PULL_REQUEST_TEMPLATE.md`, `.cursor/rules/agent-workflow.mdc`, `.cursor/skills/linear-ticket-delivery/SKILL.md`) plus the change dir. No frontend or backend code changed.
- **The five rules:** CONTRIBUTING.md `## Follow-ups` (lines 343-361) states all five, faithful to ticket.md. The additions are definitional: what a "round" is, how to link, and the Readiness project name. Rule 1's "a file already over the limit that the PR grows is split in the PR" goes beyond the ticket text. It traces to the owner's 2026-12-02 fix-in-causing-PR rule, which skeptic-design-2 checked and design.md Decision 4 discloses, so it is not an invented rule. CLAUDE.md carries a titles-only pointer. The other four docs carry one-line pointers. There is one copy of the ladder.
- **Sentences reconciled in the diff:** CONTRIBUTING.md:24 (propose a split → split in the same PR), :236 ("informational only" → the limit still binds) and :381 (spinoff → sized by rule 2). linear-create-ticket.md Project and its checklist now point follow-ups to the ladder.
- **Rendered files:** none edited. 0 overlap between `git diff --name-only` and the 81 entries in `scripts/concertino/.instrumentation-manifest.json`.
- **Nothing mutates Linear:** the diff contains no script and no workflow. The stale-close proposal is prose only.
- **pr-notes.md:** has (a) the exact upstream text for the Concertino orchestrator. I checked its anchor: "Triaging a suggested follow-up" is at `~/Development/concertino/core/roles/orchestrator.md:993`, and the `effort=small` definition is at :1020. It also has (b) the stale-close options (a)/(b)/(c) with trade-offs, a recommendation and the `updatedAt` caveat, and (c) the source of the Readiness name.
- **Cleanup-epic id:** 0 hits in `git diff BASE...HEAD`, 0 in `git log --format=%B BASE..HEAD`, 0 in pr-notes.md.
- **Gates, run by me:** `prettier --check` on every changed file: "All matched files use Prettier code style!" (rc 0). `node scripts/check-openspec-hygiene.mjs`: "openspec/ is clean". CONTRIBUTING.md is 387 lines.
- **Contradiction sweep beyond the executor's evidence scope:** I grepped every tracked `.md`/`.mdc` outside archived changes and source trees for `spinoff|follow-up ticket|separate ticket|propose a split|Readiness|400 lines|~400`. The hits in docs/ (agent-native.md:114, contrast-audit.md:282, live-draft-preview.md:774) are historical records, not instructions. One hit is a live contradiction, and this PR caused it (CR 1).

### Verdict: REFUTE

### Change Requests

1. **`openspec/specs/backend-file-size-compliance/spec.md:47-48` still quotes the sentence this PR removed.** It reads: "(~400 lines is CONTRIBUTING.md's separate "must propose a split" trigger, not the post-split target.)"
   - **Why it matters:** After this PR, CONTRIBUTING.md has no "propose a split" trigger. Rule 1 says a change that pushes a source file past ~400 lines, or grows one already over it, is split in the same PR. The spec now attributes a weaker, superseded rule to CONTRIBUTING.md. That violates AC 1 ("no repo doc contradicts them"). Agents read the main specs when planning, and this is the capability spec the file-length cleanup tickets work in.
   - **Why the evidence missed it:** The executor's grep scope (tasks.md 1.1) left out `openspec/specs/`. The pattern `~400` matches this line.
   - **Fix:**
     - Update the parenthetical so it matches rule 1, e.g. "~400 lines is the CONTRIBUTING.md limit past which a change must split the file in the same PR (see `## Follow-ups`, rule 1), not the post-split target." Use the mechanism `check:openspec` accepts: a MODIFIED-requirement delta under this change's `specs/backend-file-size-compliance/`, or a direct edit if hygiene permits.
     - Widen the evidence grep to tracked `openspec/specs/**` and top-level `docs/*.md`, and re-commit grep-before.txt (base tree), grep-after.txt and reconciliation.txt. Classify each new hit as reconciled or unrelated.
   - **Size:** one round under rule 2, so it belongs in this PR.

### Non-blocking notes

- **Task 4.1 is still open.** The orchestrator owns the upstream-proposal escalation, which is the second half of AC 2. `PENDING_ESCALATION: null`, and I found no escalation event for HEL-1955 in `.concertino/runs/HEL-1955/events.jsonl`. It must be raised and recorded before delivery.
- **The pr-notes.md step 2 text appends to a definition that already exists.** Upstream already defines `effort=small` as "no new design-gate-worthy decisions". The proposal adds the rounds definition beside it. Concertino should decide whether the two definitions are combined or one replaces the other. That is fine to leave to the upstream review.
- **The design-gate line numbers have drifted.** skeptic-design-2 cited orchestrator.md:1040; the section is now at :993. pr-notes.md cites the section by name, so nothing needs to change.
