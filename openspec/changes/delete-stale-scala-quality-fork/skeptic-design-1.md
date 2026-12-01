## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 5e6f512ac55932382be03530eadfb52dbefd4c6f (branch task/delete-stale-scala-quality-fork/hel-1920, = main tip; only the untracked change dir differs).

### What I verified (with evidence)

- **Spawn-cwd guard:** `assert-cwd.sh` → `READY ambient=/home/matt/Development/helio branch=task/delete-stale-scala-quality-fork/hel-1920`.
- **Artifacts read:** ticket.md, proposal.md, design.md, tasks.md, .openspec.yaml (`skip_specs: true`), workflow-state.md. No TODO/TBD/placeholders.
- **Claim: `package.json:41` maps `check:scala-quality` to the root copy.** Confirmed: `"check:scala-quality": "node scripts/check-scala-quality.selftest.mjs && node scripts/check-scala-quality.mjs"`.
- **Claim: hook and CI run `npm run check:scala-quality`.** Confirmed: `.husky/pre-commit:19` and `.github/workflows/ci.yml:135`.
- **Claim: zero live references to the fork.** `git grep -n "backend/scripts/check-scala-quality" -- . ':!openspec/changes/archive'` → no output. Basename search (`git grep -n "check-scala-quality"`, archive excluded) hits only root `scripts/*`, `package.json`, a comment in `WorkspaceContextComputations.scala:11`, and `openspec/specs/backend-file-size-compliance/spec.md:46`; all of these name `scripts/check-scala-quality.mjs` (the root copy). An untracked-inclusive `grep -r` (`.env*`, node_modules, .git, target excluded) outside openspec found the same set and nothing else. No config, glob, or workflow path filter names `backend/scripts` except the unrelated `.sql` files (README, migration V90, schema description).
- **Claim: the fork imports only `node:` built-ins.** Confirmed: lines 18-20 import `node:fs`, `node:path`, `node:url`. Nothing else in `backend/scripts/` is a helper used only by the fork, so the AC's "any helper only it uses" means nothing else is deleted.
- **Claim: last changed by HEL-851, diverged from the live copy.** `git log -- backend/scripts/check-scala-quality.mjs` → `e14be4d0d HEL-851 ...` only. The fork is 141 lines and the root copy is 219, and `diff` shows they differ starting at line 10.
- **AC coverage:** AC1 (remove the file and any only-used helper) → task 1.3, plus the proposal's import analysis. AC2 (no remaining reference; hook and CI still run the root check) → tasks 1.1, 1.4 and 2.1-2.3. Driver additions: the tree-wide search plus the archive-hit rationale (1.1, 1.4, Decision 2), a passing run (2.1), a planted violation that is never committed (1.2, 2.2), and verifying the premise before deleting (1.1 before 1.3). Every AC and driver addition maps to a task.
- **Scope:** no drift. Non-goals explicitly exclude the root check, archived history and the other `backend/scripts/*` files.
- **Contracts:** none affected (no API or schema change). `skip_specs: true` is justified.

### Verdict: CONFIRM

### Non-blocking notes

- Task 1.4 says "zero hits outside `openspec/changes/archive/**`". Before archival, the live change dir `openspec/changes/delete-stale-scala-quality-fork/` (ticket, proposal, design, tasks, this report) contains the literal path. The executor should state that those hits are this change's own artifacts and exclude them with that reason, so the evidence does not read as a contradiction.
- Name the exact planted line and file in the evidence for 1.2 and 2.2 (e.g. a `java.util.UUID.randomUUID()` inline FQN in a backend main-source file). That way the red run is tied to the inline-FQN rule rather than to some incidental failure. Also confirm the red run's output names the planted file.
