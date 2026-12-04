## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `3b51963dde8a86a6ec6d5a7ebb50278741af8913` over the live-resolved base `9b18f183544550c27bfcf53ad47de0c0ad86f19f` (`resolve-review-base.sh`, exit 0).

### What I verified (with evidence)

- **Cwd guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/verify-guard-scan-imports/HEL-1950`.
- **Diff scope:** the only code change is `helio-mcp/scripts/verifyPayloads.test.ts` (+59/-2). The rest is change artifacts and evidence. `verify.ts` and the tools are untouched, so the change is test-only as required.
- **Guard is green at HEAD:** `npx jest --maxWorkers=3 helio-mcp/scripts/verifyPayloads.test.ts` under `nice -n 19` passed 13/13, exit 0. Transcript: `.concertino/scratch/HEL-1950/skeptic-final-run1.txt`.
- **C1 (no exact module list):** `verifyPayloads.test.ts` "derives a non-vacuous module set" checks only three things: the set has more than 0 entries, contains `verify.ts`, and contains `verifySupport.ts`. There is no `toEqual` against a list. C1 holds.
- **AC1 (scan verifySupport.ts / every imported module):** `deriveHarnessModules` walks the relative imports from `verify.ts` transitively. This is met for flat siblings in `scripts/`. Control probe: I added `scripts/verifyFlat.ts` with `name: "create_dashboard"` and imported it from `verify.ts`. The guard went red with `"verifyFlat.ts: create_dashboard"` (1 failed, exit 1). Ref: `/home/matt/Development/helio/.concertino/runs/HEL-1950/evidence/.concertino/scratch/HEL-1950/skeptic-final-flat-control.txt`.
- **AC2 (mutation 1):** the committed evidence `3a-...-red.txt` / `3b-...-green.txt` is consistent with this. My own flat-module control reproduces the same detection path.
- **The ticket's stated goal (the next split cannot reopen the gap): NOT met for a split into a subdirectory.**
  - At `verifyPayloads.test.ts`, `deriveHarnessModules` does `if (dirname(resolved) !== scriptsDir) continue;`. Any module resolved under a subdirectory of `scripts/` (for example `scripts/verifyparts/writer.ts`) is skipped silently. It is neither scanned nor reported as an error.
  - Probe: in a detached scratch worktree at the reviewed SHA, I added `helio-mcp/scripts/verifyparts/writer.ts` containing `export const mutantCall = { name: "create_dashboard", arguments: {} };` and imported it from `verify.ts`. The guard stayed **green, 13/13, exit 0**.
  - I re-ran it after the flat control and got the same green, 13/13, exit 0. That is a stable reproduction, not a flaky reading.
  - The flat control in the same probe tree went red, which proves the probe tree's test is the one being run.
  - Refs: `/home/matt/Development/helio/.concertino/runs/HEL-1950/evidence/.concertino/scratch/HEL-1950/skeptic-final-subdir-probe.txt`, `/home/matt/Development/helio/.concertino/runs/HEL-1950/evidence/.concertino/scratch/HEL-1950/skeptic-final-subdir-probe-rerun.txt`.
  - I removed the probe worktree afterwards (`git worktree remove --force`). Nothing was committed, and the reviewed worktree is unchanged.
- **Spec and design divergence:**
  - The spec delta scenario "A write call in a module the harness imports is caught" covers modules reached "through its relative imports **under** the harness scripts directory, directly or transitively".
  - design.md Decision 1 says "keep only files that resolve **inside** `helio-mcp/scripts/`", and also "A specifier that cannot be resolved ... fails the test (no silent skip)".
  - The implementation keeps only files whose *immediate* parent is `scripts/`. A module in `scripts/<subdir>/` is under/inside `scripts/` and is dropped silently. This is exactly the silent-miss-on-a-future-split this ticket exists to prevent. Moving split-out parts into a subfolder is a common way to split a growing script.
- **Evaluator's mutation 2** used a flat sibling (`scripts/verifyMutantWrite.ts`), so it could not expose this. The PASS is accurate for what it tested.
- No mtime-ordering evidence is relied on. Every claim above rests on test outcomes and cited code.

### Verdict: REFUTE

### Change Requests

1. In `helio-mcp/scripts/verifyPayloads.test.ts`, inside `deriveHarnessModules`, replace the filter `if (dirname(resolved) !== scriptsDir) continue;`.
   - Use a containment check that keeps every file inside `scripts/`, subdirectories included. For example, compute `const rel = relative(scriptsDir, resolved);` and `continue` only when `rel.startsWith("..") || isAbsolute(rel)`.
   - Keep the existing `existsSync` throw, so a subdirectory specifier that resolves to no `.ts` file still fails loudly.
   - Update the doc comment ("kept to this scripts/ directory") to say "this scripts/ directory and its subdirectories".
2. Add a mutation-3 transcript to `evidence/`. It should run the original guard state (or this HEAD) with a write-literal module at `helio-mcp/scripts/<subdir>/x.ts` imported from `verify.ts`.
   - Red after the fix, naming the module and tool.
   - Green once the mutation is removed.
   - Ideally also show it green (the miss) before the fix.
   - Revert the mutation and do not commit it.
3. The failure message currently uses `basename(m)`. With subdirectories, use the path relative to `scripts/` so two same-named files in different folders are distinguishable and the "names the module" scenario stays true. The `verifyPayloads.ts` exemption should then match the top-level `verifyPayloads.ts` exactly, not any file with that basename.

### Non-blocking notes

- Dynamic `import("./x.js")` is not matched by `RELATIVE_SPECIFIER`, because the `\s*` does not admit `(`. design.md lists this as a declared Non-Goal, so it is acceptable. One sentence in the helper's comment would make the boundary visible to the next splitter.
- The disclosed `verifyPayloads.ts` whole-file exemption gap stays as documented in the test comment. That is fine.
