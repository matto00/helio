## Skeptic Report — final gate (round 2, skeptic-final-2.md)

I reviewed HEAD `839811ea379a3757c4942e1b3158aea53cdfe615`. The base was resolved live by `resolve-review-base.sh` (exit 0): `9b18f183544550c27bfcf53ad47de0c0ad86f19f`.

### What I verified (with evidence)

- **Cwd guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/verify-guard-scan-imports/HEL-1950`.
- **Diff scope:** `git diff BASE...HEAD`. The only code change is `helio-mcp/scripts/verifyPayloads.test.ts` (197 lines, under 400). Everything else is change artifacts and evidence. `verify.ts`, `verifySupport.ts` and the tools are untouched, so the change is test-only.
- **Round-1 CR1 (subdirectory containment): fixed.**
  - The `dirname(resolved) !== scriptsDir` filter is gone.
  - In its place, `rel = relative(scriptsDir, resolved)` is skipped only when `rel.startsWith("..") || isAbsolute(rel)`.
  - The `existsSync` throw is kept.
  - The doc comment now says "this scripts/ directory and its subdirectories". It also states that dynamic `import()` is not followed (round-1 non-blocking note).
- **Round-1 CR3 (relative names and exact exemption): fixed.** Failure entries use `relative(__dirname, m)`. The exemption is `relative(__dirname, m) !== "verifyPayloads.ts"`.
- **Round-1 CR2 (mutation-3 evidence): present and consistent.**
  - 6a: green at `3b51963dd` with `verifyparts/writer.ts` imported. This is the miss.
  - 6b: red at the fix, with `"verifyparts/writer.ts: create_dashboard"`, exit 1.
  - 6c: green again, 13/13.
  - I did not rely on these alone; the probes below reproduce the result independently.
- **Guard green at HEAD:** 13/13, exit 0, run with `nice -n 19 npx jest --maxWorkers=3`. Transcript: scratch `skeptic2-head.txt`.
- **Independent probes:** run in a detached scratch worktree at the reviewed SHA, with `node_modules` symlinked. The worktree was removed afterwards, nothing was committed, and the reviewed worktree's `git status` is clean.
  - **Probe A (deeper than the executor's test):** a write literal two directories down (`parts/deep/writer.ts`), reached only transitively via `verifySupport.ts` → `parts/hub.ts` (an `export ... from` re-export). It also includes a decoy `parts/verifyPayloads.ts` holding a write literal. Result: red, exit 1. Received `["parts/deep/writer.ts: create_dashboard", "parts/verifyPayloads.ts: delete_pipeline"]`. This shows that transitive subdirectory walking, the `export from` form and exact-path exemption all work. Ref: `skeptic2-probeA-deep-transitive.txt`.
  - **Probe B:** a subdirectory specifier that resolves to no file (`./nowhere/missing.js`). The suite fails loudly with "verifySupport.ts imports ./nowhere/missing.js, which resolves to no .ts file", exit 1. There is no silent skip. Ref: `skeptic2-probeB-unresolved.txt`.
  - **Probe C (AC2, mutation proof):** a write literal (`update_panel`) appended directly to `verifySupport.ts`. Red with `"verifySupport.ts: update_panel"`, exit 1. Green again, 13/13 and exit 0, once reverted. Refs: `skeptic2-probeC-ac2-red.txt`, `skeptic2-probeC-ac2-green.txt`.
- **AC1:** met, using the better option. The scanned set is derived transitively from `verify.ts`'s relative imports under `scripts/`, subdirectories included, with no hard-coded list.
- **AC2:** met (Probe C, plus committed evidence 3/3b).
- **Spec delta scenarios:**
  - Imported-module write caught and named: Probes A and C.
  - New split-out module covered without editing the check: Probe A and evidence 4/6b.
  - Broken walk cannot pass vacuously: the `toContain("verify.ts")` check and length > 0, plus Probe B.
- **C1:** the non-vacuous test asserts only `length > 0`, `toContain("verify.ts")` and `toContain("verifySupport.ts")`. There is no exact list.
- **Labelled guard:** the describe block is titled "guard proven failable by mutation" and its comment cites the evidence directory.
- **Static gates on the changed file:**
  - `eslint --max-warnings=0`: exit 0.
  - `prettier --check`: exit 0.
  - helio-mcp `npm run typecheck`: exit 0.
  - Ref: `skeptic2-static.txt`.
- No UI and no backend were involved, so no servers were started and no DB was touched. No mtime-ordering evidence is relied on.

All scratch refs are under `/home/matt/Development/helio/.concertino/scratch/HEL-1950/`.

### Verdict: CONFIRM

### Non-blocking notes

- The unresolved-import error message still uses `basename(file)` for the importing file. Two same-named importers in different subdirectories would be ambiguous there. This is cosmetic: the failure is still loud and names the specifier.
- The scan only matches `name: "<tool>"` with double quotes. This pattern predates this ticket and is out of its scope.
