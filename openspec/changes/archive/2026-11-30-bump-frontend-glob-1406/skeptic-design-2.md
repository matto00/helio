## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD cc62a4d389e06610d458d77d16057f74771b2e61. The change-dir edits (ticket.md, proposal.md, design.md and
tasks.md) are uncommitted in the worktree.

Verdict: ESCALATION
Question: The owner ruled "exactly cross-spawn 7.1.0", but the cross-spawn maintainer has published a high-severity
advisory against 7.1.0 itself (GHSA-w3gc-668g-rf8f, vulnerable `>= 7.0.0, < 7.1.1`, patched in 7.1.1). Should the
target stay at 7.1.0 or move?
Options: retarget-7.1.2 (fixes w3gc and the 7.1.0 batch-file regression; published 2026-11-29T03:57Z, about 2 days old), retarget-7.1.1 (fixes w3gc only; still has the regression), keep-7.1.0-as-ruled (ships a known high-severity command injection in helio-mcp's production dependency, and the audits go red again once w3gc reaches the global advisory DB), halt
Context: see "What I verified" below. The ticket's binding rule is "If yet another advisory appears, escalate; do not
widen further". A skeptic cannot override an exact-version owner ruling, so this is an escalation and not a REFUTE.

### What I verified (with evidence)

- **Spawn guard:** `READY ambient=/home/matt/Development/helio branch=task/bump-frontend-glob-1406/HEL-1909`.
- **Owner rulings (ground truth).** I read `.concertino/runs/HEL-1909/events.jsonl` lines 5 and 16. Ruling 2 says only:
  "widen-all-three-lockfiles: lockfile-only bump to exactly cross-spawn 7.1.0 in root, frontend and helio-mcp, no
  package.json change, no allowlist". Two other requirements in ticket.md's "Restated scope 2" are NOT in the owner's
  words. The orchestrator added them: "Every audit step the `security` job runs is red before and green after", and the
  list of root minimatch/path-scurry/lru-cache moves.
- **GHSA-ghv9-86vm-4v8m.** `gh api /advisories/...` reports it as critical, `>= 7.0.0, < 7.1.0`, first patched 7.1.0,
  published to the global database 2026-12-01T02:58Z.
- **The blocking finding: 7.1.0 is itself vulnerable.**
  - `gh api repos/moxystudio/node-cross-spawn/security-advisories/GHSA-w3gc-668g-rf8f` returns state `published`,
    severity `high`, "Command injection on Windows when the command is not a plain program name or path". Its ranges are
    `>= 7.0.0, < 7.1.1` (patched 7.1.1) and `>= 6.0.0, < 6.0.8`. It was published 2026-11-28T23:12Z.
  - It is not in the global database yet: `/advisories/GHSA-w3gc-668g-rf8f` returns 404. That is why `npm audit` does
    not flag it today.
  - The precedent suggests this will change soon. GHSA-ghv9 went from repository publication on 2026-11-28 to the
    global database on 2026-12-01, so w3gc can be expected to follow and turn all three cross-spawn audits red again on
    7.1.0.
  - The v7.1.1 release notes say: "7.1.0 fixed how arguments are escaped for batch files, but that escaping only applied
    when cross-spawn detected that the command was a batch file ... allowed running arbitrary commands. Please upgrade."
  - The v7.1.2 notes say: "Since 7.1.0, a batch file run by its name, e.g. `gradle`, got the current directory in
    `%~dp0` on Windows" — a regression in 7.1.0, fixed in 7.1.2.
  - All of these issues are Windows-only. However, cross-spawn is a production dependency of helio-mcp (checked below),
    so pinning 7.1.0 knowingly ships a disclosed vulnerability, and the security gate will go red again soon.
- **Registry.** `npm view cross-spawn time`: 7.1.0 2026-11-28T18:48Z, 7.1.1 23:09Z, 7.1.2 2026-11-29T03:57Z, 8.0.0
  05:12Z. 8.x is ESM-only and needs Node >= 22.13, so it is out. 7.1.0, 7.1.1 and 7.1.2 all have the same
  `dependencies` (`which ^2.0.1`, `path-key ^3.1.0`, `shebang-command ^2.0.0`) and the same `engines` (>=8). Any 7.1.x
  bump is therefore a single-node lockfile change. The same publisher (`satazor`) released every version from 7.0.6 to
  7.1.2.
- **Lockfile premise (cross-spawn).** I parsed all three lockfiles at HEAD:
  - root: `node_modules/cross-spawn` 7.0.6 is dev. Its dependents are audit-ci `^7.0.3`, eslint `^7.0.6` and execa
    `^7.0.3`.
  - frontend: 7.0.6 is dev, via audit-ci and execa.
  - helio-mcp: 7.0.6 is PROD, via `@modelcontextprotocol/sdk ^7.0.5`.
  - No overrides apply. Every range admits 7.1.x. This matches design Context.
- **Impossible "red before" requirement (stable, reproduced twice).** I ran `npm audit --omit=dev --audit-level=moderate`
  on the BASE 3c2bff186 `package.json` and lockfile, copied to scratch (no install):
  - root: exit 0, "found 0 vulnerabilities".
  - frontend: exit 0, "found 0 vulnerabilities".
  - helio-mcp: exit 1, cross-spawn critical GHSA-ghv9.

  A re-run gave the same exits for root and frontend. cross-spawn and glob are dev-only there, so 2 of the 6 audit steps
  CANNOT be red before. That makes ticket.md's "every audit step ... is red before and green after" unsatisfiable as
  written. The design's "Red/green transcripts for all six audit steps" (Decision 5) and task 1.4 do not say what each
  step is expected to show before the change.
- **CI steps.** `ci.yml` 541-580 runs exactly the six steps the tasks name: three audit-ci steps (helio-mcp via
  `--directory helio-mcp`, empty allowlist at the moderate threshold) and three `npm audit --omit=dev` steps.
  `.audit-ci.jsonc` (root and frontend) and `helio-mcp/.audit-ci.jsonc` have no cross-spawn or glob entries.
- **Committed glob work (cc62a4d38), side effects.**
  - frontend: only the version, resolved and integrity of `node_modules/glob` changed (14.0.4 to 14.0.6).
  - root: the three nested glob 14.0.4 copies, together with their nested minimatch 11.0.5, path-scurry 3.0.0 and
    lru-cache 11.5.3 copies, were replaced by:
    - a hoisted `node_modules/glob` 14.0.6;
    - `node_modules/glob/node_modules/minimatch` **11.0.8** (published 2026-11-11, so it is the newest match for
      `^11.0.5` under the `--before=2026-11-13` cutoff);
    - a hoisted `node_modules/path-scurry` 3.0.0 (same version);
    - `node_modules/path-scurry/node_modules/lru-cache` 11.5.3 (same version).
  - The only actual version change besides glob is therefore minimatch 11.0.5 to 11.0.8 (dev). The path-scurry and
    lru-cache moves are layout changes only. Task 1.6 now records all three, which satisfies the original ticket's "Any
    extra change is listed in the PR". However, design Decision 1's stop rule ("If the date-cutoff resolve changes
    anything besides glob and packages glob 14.0.6 itself newly requires, that is a stop") was technically crossed by
    the minimatch bump and has not been reconciled (see the notes below).

### Items to fold into the revision once the escalation is answered (I would otherwise REFUTE on these)

1. **ticket.md "Restated scope 2" / design Decision 5 / task 1.4.** State the expected baseline for each step instead of
   "every audit step red before":
   - **Red before:** root, frontend and helio-mcp audit-ci, and the helio-mcp production-only audit.
   - **Green before and after** (with no allowlist): the root and frontend production-only audits. cross-spawn is dev-only
     in both, so no lockfile change can make them red first.
   - Record that the wording deviates from the restated text. The deviation is the orchestrator's restatement, not the
     owner's ruling.
2. **Design Decision 5 cutoff.** If the target moves to 7.1.2, the `--before=2026-11-28T20:00:00Z` cutoff is wrong. A
   plain `npm update cross-spawn --package-lock-only` already picks 7.1.2, because every range is `^7` and 8.0.0 is
   excluded. Use a cutoff (or an exact resolve) that matches the chosen version, and keep the "never 8.x" check. Update
   C2's "Exact targets" and the proposal's non-goal ("No move to cross-spawn 7.1.1+") to match.
3. **Design Decision 1 stop rule vs. what happened.** Amend Decision 1 (or Risks) to record that the root re-resolve also
   moved minimatch from 11.0.5 to 11.0.8 (dev, nested under glob), and that this was accepted under the original ticket's
   "extra changes listed in the PR" clause. Otherwise the design contradicts the committed lockfile. Apply the same rule
   explicitly to Decision 5 (only `cross-spawn` should change; any `which`/`path-key`/`shebang-command` movement gets
   listed).

### Non-blocking notes

- If keep-7.1.0 is chosen anyway, the PR body should name GHSA-w3gc-668g-rf8f explicitly. A follow-up should exist
  before the global database publishes it, because otherwise main's security job goes red again with no warning.
