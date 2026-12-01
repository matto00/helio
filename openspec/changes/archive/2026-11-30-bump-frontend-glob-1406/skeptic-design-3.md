## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD cc62a4d389e06610d458d77d16057f74771b2e61. The revised ticket.md, proposal.md, design.md and tasks.md
are uncommitted in the worktree; I reviewed the working-tree copies and `git diff` of them.

Verdict: ESCALATION
Question: minimatch 11.0.x, which glob 14.0.6 depends on (`^11.0.5`), has four maintainer-published advisories that
are not yet in the global database. The lockfiles will keep minimatch 11.0.5 (frontend, hoisted, used by glob 14.0.6)
and 11.0.8 (root, nested under glob). Should we proceed as scoped and file a follow-up, or widen?
Options: proceed-as-scoped-and-file-follow-up, widen-minimatch-to-11.0.10-lockfile-only (root and frontend; 11.0.10 was
published 2026-11-30T19:39Z, less than a day ago), halt
Context: The owner's binding rule (ticket.md, Restated scope 2) is "If yet another advisory appears, escalate; do not
widen further". These advisories are the same situation as GHSA-w3gc in round 2: published on the repository, not yet
in the global database, so `npm audit` passes today. When they reach the global database, root and frontend audit-ci
(dev included, moderate threshold) are expected to go red again. One of them, GHSA-c859, concerns `minimatch.escape()`
with `magicalBraces`, which is the mechanism glob 14.0.6 uses to fix GHSA-c6wh. As a result, frontend's glob 14.0.6
running on minimatch 11.0.5 may not fully get that fix. None of these advisories directly affects cross-spawn 7.1.2 or
glob 14.0.6. They affect glob 14.0.6's own dependency, so whether to act is a scope decision for the owner. I am not
making it.

### What I verified (with evidence)

- **Spawn guard.** `READY ambient=/home/matt/Development/helio branch=task/bump-frontend-glob-1406/HEL-1909`.
- **Owner ruling.** In the main checkout's `.concertino/runs/HEL-1909/events.jsonl`, line 21 is `escalation.answered`
  with "retarget-7.1.2: cross-spawn exactly 7.1.2 in root, frontend and helio-mcp lockfiles (owner)" and
  `answer_source: human`. ticket.md "Restated scope 3" matches it.
- **Revision 1 (audit baseline per step): DONE.**
  - ticket.md Restated scope 3, design Decision 5 and task 1.4 each state the expected result for each step:
    - RED before / GREEN after: root, frontend and helio-mcp audit-ci, and the helio-mcp production-only audit.
    - GREEN before and after: the root and frontend production-only audits.
  - The ticket and the design both say that "every step red before" was the orchestrator's mis-statement and not the
    owner's ruling.
  - The superseded items in Restated scope 2 are marked as such.
- **Revision 2 (cutoff and non-goals for 7.1.2): DONE.**
  - Decision 5 uses `npm update cross-spawn --package-lock-only` with an optional `--before=2026-11-29T04:30:00Z`. That
    cutoff sits between the 7.1.2 release (03:57Z, per round 2's `npm view`) and 8.0.0 (05:12Z), and 8.0.0 is outside
    `^7` anyway. The decision also has a "never 8.x" fallback.
  - C2 says "Exact targets: glob 14.0.6, cross-spawn 7.1.2".
  - The proposal non-goal now reads "No cross-spawn 8.x". The old "no move to 7.1.1+" text is gone.
  - Decision 5's stop rule is sound for this lockfile shape. I parsed all three lockfiles at HEAD and each has exactly one
    `node_modules/cross-spawn` (7.0.6): dev in root and frontend, PROD in helio-mcp. `which` 2.0.2, `path-key` 3.1.1 and
    `shebang-command` 2.0.0 are each single entries, so a 7.1.x move is a single-node change.
- **Revision 3 (Decision 1 vs. the committed minimatch move): NOT DONE.**
  - `git diff design.md` shows no change to Decision 1 or to Risks.
  - Decision 1 still says: "If the date-cutoff resolve changes anything besides glob and packages glob 14.0.6 itself
    newly requires, that is a stop". glob 14.0.6 newly requires nothing: round 1 verified that its dependencies match
    14.0.4's.
  - The committed root lockfile still has `node_modules/glob/node_modules/minimatch` 11.0.8, where the base had
    11.0.5. I confirmed this by parsing it.
  - So the design still contradicts the committed lockfile and ticket.md Restated scope 3, which accepts the move.
    tasks.md 1.6 and ticket.md record the move; design.md does not.
  - The orchestrator's brief says Decision 1 was revised. That claim is false.
- **Further advisories (global DB, repository advisories and OSV).**
  - cross-spawn:
    - Global database: GHSA-ghv9 (<7.1.0) and GHSA-3xgq (<7.0.5) only.
    - Repository: w3gc (<7.1.1), m6qr (>=7.0.4 <7.1.0) and ghv9.
    - None affects 7.1.2. OSV returns none for 7.1.2.
  - glob:
    - Global database: qxr8 (<=14.0.5), 3g3m and 5j98. None affects 14.0.6.
    - Repository: a new **GHSA-c6wh-w8c3-cv3g** (low, published 2026-11-30T04:08Z, range `<= 14.0.5`, patched 14.0.6).
      Global: 404. OSV returns none for 14.0.6.
  - minimatch: the repository has four advisories that the global database lacks (all return 404 there):
    - GHSA-cf2h-pxjq-68xw: medium, 11.0.0 to 11.0.6.
    - GHSA-c859-jr93-m5j4: medium, 7.4.0 to 11.0.7. This is the `escape()`/`magicalBraces` one.
    - GHSA-hqmv-qgp3-jx75: medium, 11.0.3 to 11.0.7.
    - GHSA-3924-r96c-gp9w: low, 11.0.6 to 11.0.9, patched 11.0.10.
  - Which lockfile entries those advisories hit:
    - frontend `node_modules/minimatch` 11.0.5 (the copy glob 14.0.6 uses): the three medium ones.
    - root `node_modules/glob/node_modules/minimatch` 11.0.8: the low one only.
    - root `@typescript-eslint/typescript-estree/node_modules/minimatch` 11.0.5: the medium ones. This entry is
      pre-existing.
  - In both lockfiles, glob is the only dependent declaring a minimatch `^11` range (`^11.0.5`).

### Items to fold into the revision once the escalation is answered (I would otherwise REFUTE on these)

1. **design.md Decision 1 (or Risks).** Record that the root glob re-resolve also moved
   `node_modules/glob/node_modules/minimatch` from 11.0.5 to 11.0.8 (dev). Decision 1's stop rule did not allow this
   move. Record that it is accepted by owner ruling (Restated scope 3) and is listed in the PR. Without this, the
   evaluator reading Decision 1 would have to treat the committed lockfile as a stop-rule violation.
2. Apply the answer to this escalation in ticket.md, C2/C3, Decision 5 and the non-goals:
   - Either name the minimatch advisories as known and deferred, with the follow-up ticket id.
   - Or add the minimatch target and its own stop rule.

### Non-blocking notes

- GHSA-c6wh's repository range is `<= 14.0.5`. Read literally, that includes test-exclude's glob 7.2.3, which is dev in
  root and frontend.
  - The report targets glob 14's `src/ignore.ts`, and the reporter says "Earlier versions not checked". glob 7's ignore
    path does not compose the root into a glob string, so the range is probably too broad.
  - Its severity is low, which is below the moderate threshold. If the global database publishes it as medium with that
    range (qxr8 went from low on the repository to medium globally), audit-ci would flag glob 7.2.3, which has no
    in-scope fix.
  - Worth naming in the PR and in any follow-up.
