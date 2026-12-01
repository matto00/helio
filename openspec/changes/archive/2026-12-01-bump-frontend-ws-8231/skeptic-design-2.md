## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Scope: fold-in re-check of the terser addition (ticket.md AC 4, proposal.md, design.md Decision 5, tasks.md C4 + 2.5-2.7 + 3.1b). Reviewed at HEAD 3d71e443bc94589bfd175d8a68d7b45a5bd805d1 plus the uncommitted plan edits.

### What I verified (with evidence)
- Spawn-cwd guard: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=task/bump-ws-frontend-lockfile/hel-1928`.
- Owner authority for the scope addition is real: `.concertino/runs/HEL-1928/events.jsonl` line 13 is `escalation.answered`, `answer_source: human`, `escalation_id HEL-1928-1796158259484-58efec`, answer `fold-in-terser-5.51.4`. AC 4 text matches that ruling.
- terser appears exactly once in `frontend/package-lock.json` (`node_modules/terser` at line 12925, 5.49.0, `dev: true`). Consumers: `@rollup/plugin-terser` `^5.17.4` (line 3709) and vite's optional peer `^5.16.0` (line 13733). Root and helio-mcp lockfiles: 0 `node_modules/terser` entries. Both ranges admit 5.51.4.
- Registry: `npm view terser dist-tags` -> latest `5.51.4`. `npm view terser@5.51.4 dependencies` = `@jridgewell/source-map ^0.3.3, acorn ^8.15.0, commander ^2.20.0, source-map-support ~0.5.20`, identical to the locked 5.49.0 block. So the "dependency block may change" hedge in Decision 5 will not trigger; the expected diff is version/resolved/integrity only.
- Premise that terser keeps CI red is grounded: `evidence/audit-red-frontend-auditci.txt` lists both `GHSA-37g9-w4hg-h9qr|ws` and `GHSA-6jpm-p5cq-9q44|terser` (exit 1), and the post-ws run `evidence/audit-green-frontend-auditci.txt` still lists `GHSA-6jpm-p5cq-9q44|terser` with `# exit code: 1`.
- Plan coherence: C4, Decision 5, tasks 2.5-2.7 and 3.1b agree (exact 5.51.4, lock-only, no allowlist, mutation, re-run all six audits, build since terser minifies the bundle). No placeholders or TBDs. Every AC has a task. No manifest, override, or CI change is planned.

### Verdict: CONFIRM

### Non-blocking notes
- `evidence/audit-green-frontend-auditci.txt` currently holds a red run (exit 1, terser). Task 2.7 says to overwrite it; the executor must actually do so, and the evaluator should check that every `audit-green-*` file ends in `# exit code: 0`.
- The ws mutation evidence (`mutation-frontend-auditci.txt`) was taken while terser was still red, so its non-zero exit alone does not prove ws is detected. It is only valid if it cites GHSA-37g9 (the plan requires a citation, not just a non-zero exit). Likewise, the terser mutation (2.6) should cite GHSA-6jpm specifically.
- Design Decision 3 still says the lockfile diff changes "only the `node_modules/ws` entry". Decision 5 widens that to include terser, so read the two together. This is a wording point, not a defect.
- `npm update terser` can also re-resolve transitive packages. Diff guard 2.5 catches this; any extra hunk should be reverted.
