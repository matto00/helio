## Skeptic Report — design gate (round 5, skeptic-design-5.md)

Reviewed at HEAD cc62a4d389e06610d458d77d16057f74771b2e61. ticket.md, proposal.md, design.md and tasks.md are
uncommitted revisions in the worktree; I reviewed the working-tree copies. Read-only checks only: no install, no
`npm ci`, no lockfile change.

### What I verified (with evidence)

- **Spawn guard.** `READY ambient=/home/matt/Development/helio branch=task/bump-frontend-glob-1406/HEL-1909`.
- **Owner answer.** Main checkout `.concertino/runs/HEL-1909/events.jsonl` line 31: `escalation.answered`,
  `answer_source: human`, for escalation `HEL-1909-1796102494849-588b69` (my round-4 raise, line 29):
  "widen-brace-expansion-and-path-scurry-3.0.2: bump every brace-expansion copy (5.0.13 / 2.1.8 / 1.1.22) and
  path-scurry to 3.0.2 in root and frontend lockfiles, lockfile-only. Stop rule: after this round any newly found
  advisory not yet in the global advisory DB is named in the PR (driver files the follow-up), never escalated;
  anything that turns the CI audit red still escalates (owner)". ticket.md Restated scope 5 matches it.
- **Fold-in 1 (apply the answer everywhere): DONE.**
  - ticket.md Restated scope 5: per-copy targets, the override left unchanged, the escalate-on-range rule, and the new
    stop rule.
  - proposal.md: What Changes has a brace-expansion/path-scurry bullet. Non-goals has "no override or override edit"
    and "no further repo-only advisory widening".
  - design.md: Decision 7 has an exact target per copy, and Decision 8 has the stop rule.
  - tasks.md: C2 lists the exact targets, and C3 restates the stop rule. Task 1.5c covers the resolve, task 2.1 verifies
    every target with `npm ls`, and task 2.5 covers the PR content (the 11.x interpretation and any repo-only advisory).
  - workflow-state.md CONSTRAINTS C2/C3 carry the same text.
- **Fold-in 2 (general collateral rule in Decision 6): DONE.** Decision 6 now says only the targeted entries
  (minimatch 11.x, plus brace-expansion/path-scurry per Decision 7) may change. Any other movement
  (`@isaacs/nonrecursive-glob-match`, balanced-match, lru-cache, minipass, ...) is a stop to report. Decision 7 has
  its own clause: "Any non-target collateral move is listed (stop if unexplained)". These are consistent in practice:
  - The target releases have the same dependencies as the installed ones (`npm view ... dependencies`): brace-expansion
    5.0.12/5.0.13 `balanced-match ^4.0.2`, 2.1.7/2.1.8 `balanced-match ^1.0.0`, 1.1.21/1.1.22 `balanced-match ^1.0.0`
    plus `concat-map 0.0.1`, and path-scurry 3.0.0/3.0.2 `lru-cache ^11.0.0` plus `minipass ^7.1.2`. Engines are
    unchanged.
  - So no collateral move is explained by the targets, and any such move is a stop under both clauses.
  - The round-4 interaction is closed: if the minimatch cutoff resolve pulls brace-expansion 5.0.13, that version is
    now a target.
- **Design facts against the lockfiles at HEAD (parsed `packages`).**
  - Root:
    - `node_modules/brace-expansion` 5.0.12, required `^5.0.12` by both 11.x minimatch copies.
    - `node_modules/minimatch/node_modules/brace-expansion` 2.1.7. minimatch 3.1.5 declares `^1.1.7`, and the root
      override `"minimatch@3.1.5": {"brace-expansion": "^2.1.4"}` governs it, so 2.1.8 is admitted without an edit.
    - `node_modules/path-scurry` 3.0.0, required `^3.0.0` by glob.
  - Frontend:
    - `node_modules/minimatch/node_modules/brace-expansion` 5.0.12 (`^5.0.12`).
    - `node_modules/brace-expansion` 2.1.7 (filelist minimatch 5.1.9, `^2.0.1`).
    - `node_modules/test-exclude/node_modules/brace-expansion` 1.1.21 (`^1.1.7`).
    - `node_modules/path-scurry` 3.0.0 (`^3.0.0`).
    - The frontend has no brace-expansion override.
  - There is no 3.x copy anywhere, and helio-mcp has no brace-expansion or path-scurry.
  - Every range admits its target with no override, which matches Decision 7 and Restated scope 5.
  - The minimatch 11.x facts in Decision 6 also hold: root typescript-estree copy 11.0.5 under override `^11.0.1`,
    root glob-nested copy 11.0.8, frontend hoisted copy 11.0.5.
- **Target dates and newer lines (`npm view ... time`).**
  - brace-expansion: 5.0.13 (2026-11-11T12:27Z), 2.1.8 (12:30Z), 1.1.22 (12:32Z). 5.1.0/5.1.1/5.1.2 exist and are
    admitted by `^5.0.12`, but Decision 7 forbids any line newer than the named one.
  - path-scurry: 3.0.2 (2026-11-29T04:21:29Z). **3.0.3 exists (2026-11-29T04:30:09Z)**. See note 2.
- **Advisories are still repo-only.** `api.github.com/advisories/GHSA-6jwq-xf8q-xcwh` and
  `/GHSA-86h8-372j-hxmj` both return 404, which matches the stop-rule classification.
- **No other placeholders and no task left uncovered.** No TODO or TBD. Every Restated scope 5 criterion maps to a task:
  - resolve: 1.5c
  - verify: 2.1
  - diff vs base: 1.6
  - audits: 1.7
  - PR content: 2.5

### Verdict: CONFIRM

Both round-4 fold-in items are addressed and the design is implementable as written. The one stale sentence below is
overridden by binding constraint C3 and by the newer, dated Decision 8, so it does not block. Fix it before executor
dispatch anyway.

### Non-blocking notes

1. **Stale contradictory sentence: fix before execution.** design.md line 61 (end of Decision 5) still says
   "Any further advisory: stop and escalate." This contradicts Decision 8 and C3 for repo-only advisories. ticket.md
   line 90 (Restated scope 4) has the same text, but it is historical and is explicitly superseded by Restated scope
   5's dated stop rule. Change the design.md sentence to "Any further advisory: per Decision 8 / C3." That is a
   one-line edit and needs no re-review.
2. **path-scurry cutoff.** 3.0.3 was published 9 minutes after 3.0.2.
   - A date-cutoff resolve must use `--before` in the window 2026-11-29T04:21:30Z..04:30:08Z, for example
     `--before=2026-11-29T04:25:00Z`.
   - Alternatively, pin exactly. Decision 7's "if they exist" should read "3.0.3 exists".
   - The minimatch cutoff `--before=2026-11-12` must not be applied in a step that re-resolves path-scurry: it would
     reject or revert 3.0.2.
   - Task 2.1's exact-version `npm ls` check is the backstop.
3. **Collateral baseline.** Decision 6's "lru-cache ... is a stop" refers to each resolve step's own delta, not the
   delta vs base 3c2bff186. The vs-base diff (task 1.6) will legitimately show cc62a4d38's accepted lru-cache 11.5.3 and
   path-scurry hoist. Diff each step against the previous lockfile state.
4. **Wording drift.** These read as if only glob and cross-spawn are in scope:
   - proposal.md Non-goals: "beyond what these two bumps force"
   - proposal.md Why and Impact: name only glob and cross-spawn
   - design.md Non-Goals: "any other upgrade"

   The scope is now glob, cross-spawn, minimatch 11.x, brace-expansion and path-scurry. This is cosmetic, because
   What Changes, the Decisions and C2 are explicit.
5. **Attribution.** Restated scope 5 says the 11.x-only minimatch reading "is accepted". The recorded owner answer
   (events.jsonl line 31) does not say so. It may have been said in chat, but it is not in the record. The mitigation
   is already planned: task 2.5 states the interpretation in the PR so the owner sees it.
6. **PR content.** Task 2.5 should also name GHSA-6jwq-xf8q-xcwh and GHSA-86h8-372j-hxmj as the advisories this
   change fixes. They are repo-only, so no audit transcript will show them cleared. List the before and after versions
   against each range.
