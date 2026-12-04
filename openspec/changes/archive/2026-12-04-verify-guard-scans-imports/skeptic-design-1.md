## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 9b18f183544550c27bfcf53ad47de0c0ad86f19f (worktree = base; planning artifacts uncommitted).

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/verify-guard-scan-imports/HEL-1950`.
- Premise, against the live tree (`grep` of import lines in helio-mcp/scripts):
  - verify.ts imports `./verifyFixtures.js` (l.21), `./verifyPayloads.js` (l.30), `./verifySupport.js` (l.38). The rest are package or `node:` imports.
  - verifySupport.ts imports `./rateLimitRetry.js` (l.7). verifyPayloads.ts, verifyFixtures.ts and rateLimitRetry.ts import nothing relative.
  - The transitive set is the five modules design.md names. Confirmed.
- The guard's current scope: `verifyPayloads.test.ts` l.115 reads only `join(__dirname, "verify.ts")`. That confirms the gap the ticket describes.
- The literal scan on today's tree (`grep -nE '\bname:\s*"'`):
  - Every literal in verifySupport.ts is `list_`, `get_` or `analyze_`.
  - verifyFixtures.ts and rateLimitRetry.ts have none.
  - In verify.ts, `name: "helio-mcp-verify"` (l.63) is not matched by `[a-z_]+"` because of the hyphen.
  - verifyPayloads.ts holds `create_pipeline`, `add_outputs_from_shape`, `add_output` and `run_pipeline` by design, so the design's by-name exemption (Decision 2) is needed. Without it the new guard is red on day one. This is sound and correctly justified: the CALLS drift cases and the "lists every exported builder" test bind those literals.
- AC coverage:
  - AC1 (scan verifySupport.ts, better option: every imported module): Decision 1 (transitive walk) and task 2.1.
  - AC2 (mutation red/green): Proof plan mutation 1 and task 2.4.
  - Driver brief:
    - Non-vacuous check: Decision 3 and task 2.3.
    - Mutation 2: task 2.5.
    - Label: task 2.6.
    - Test-only: proposal Non-goals.
  - The pre-change red (task 1.1) demonstrates the gap against the original guard. That is good red-first discipline.
  - No AC is left uncovered, and I found no scope drift.
- Internal consistency: proposal, design, tasks and spec delta agree. The spec delta's "names the module and the tool" is matched by Decision 4 (`"<file>: <tool>"`).
- Spec delta: it restates the base requirement text and its three existing scenarios verbatim (compared against `openspec/specs/mcp-verify-harness/spec.md` l.9-28) and adds three scenarios. `openspec show --json --deltas-only` parses 1 MODIFIED delta with 6 scenarios. `openspec validate verify-guard-scans-imports` (non-strict) prints "is valid".
- Contract: no API or schema is touched, so no contract delta is needed.
- File length: the test is 138 lines today. Decision 6 gives a fallback helper module if the walk pushes it near 400.

### Verdict: CONFIRM

### Non-blocking notes

1. tasks.md layout: the 2.x tasks sit under `### Tests`, which is a sub-heading of `## 1. Red-first evidence`.
   - Because of that, `openspec validate verify-guard-scans-imports --strict` exits 1 with seven "Task 2.x is under group 1" warnings.
   - Non-strict validation passes, and no hook runs `--strict` on change dirs (check-openspec-hygiene.mjs and check-spec-structure.mjs don't).
   - Renaming `### Tests` to `## 2. Tests` fixes it.
   - `## Standing Constraints` is empty. That is fine if the orchestrator fills it.
2. Task 2.1 says "verify the set test lists the five modules". The implementer should check the five modules by inspection or a log line, not by a `toEqual` against a hard-coded five-file list.
   - An exact-set assertion would recreate the hard-coded list the ticket is removing.
   - It would also go red when a write-free module is split out, which contradicts the spirit of the spec scenario "covered without editing the check".
   - Decision 3's contains-and-non-empty assertions are the right shape.
3. A residual gap that already exists and is outside this ticket: the verifyPayloads.ts exemption covers the whole file, so an exported non-`build*` helper there that returns a write literal would escape both the literal scan and the "lists every exported builder" test (`/^build[A-Z]/`). Worth one sentence in the guard's comment. It could also go to the orchestrator for triage, not into this PR.
4. The regex scan is blind to a tool name passed as a variable, or in single quotes or backticks. This was already true, and Prettier enforces double quotes. Acceptable as is.
