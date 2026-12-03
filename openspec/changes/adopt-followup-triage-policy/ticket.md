# HEL-1955: Adopt the follow-up triage policy in agent instructions

## Description

Put Helio's follow-up triage policy where every agent working on Helio follows it, so follow-ups get filed where they
matter without becoming a second queue.

Policy doc: a claude.ai artifact (Matt's rules from Dec 2), not fetchable by agents. The "policy, in short" section
below is the authoritative text for this change.

## The policy, in short

1. **Fix it now:** lint errors, scan findings and file-length issues are fixed in the current PR, never filed as
   follow-ups. A change that pushes a file past the line limit gets split in the same PR. Files already too long are
   covered by the file-length cleanup epic.
2. **Size in Concertino rounds:** 1 or 2 rounds goes in the current PR (especially on the same code). More than 2
   becomes a follow-up linked to the ticket that found it.
3. **Placement ladder** (stop at the first fit): blocks the current release goal → current version; polishes or fixes
   something shipped → next minor; new capability or bigger rework → later major; unclear → plain backlog, no project,
   skimmed weekly. Readiness and security follow-ups (hardening, scans, release hygiene) go in the standing Readiness
   project.
4. **Assigned queue first:** follow-ups are picked up right behind it. Only a follow-up that blocks a release goal can
   jump ahead.
5. **Stale close:** a follow-up untouched for 14 calendar days is closed with a one-line reason.

## Scope

- Add the policy to the repo's agent instructions (CLAUDE.md / AGENTS.md / CONTRIBUTING.md, whichever the agents
  actually read) and to any Concertino prompts that file follow-ups.
- Widen "Helio v0.12 — Readiness" into a standing Readiness and security project across versions, and rename it so it's
  not tied to v0.12. (Driver: done in Linear; owner ruling 2026-12-02, name "Helio — Platform Readiness". This change
  only uses the name in docs.)
- Open: how the 14-day auto-close runs. Propose a mechanism (Concertino step, CI job or scheduled script) in the PR;
  don't wire a scheduled routine.

## Acceptance criteria

- Every repo doc an agent reads states the five rules or points to the one place that does, and no repo doc
  contradicts them (grep evidence before and after).
- Concertino-owned prompt changes are proposed upstream (PR body + follow-up triage escalation), never hand-edited here.
- The PR proposes a 14-day stale-close mechanism with trade-offs, and wires nothing that mutates Linear.
