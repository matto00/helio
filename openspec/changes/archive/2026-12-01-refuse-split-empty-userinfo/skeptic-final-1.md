## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `8dfe0d8779d50db8b3e71c80c615fbaee90196c9`, base resolved live via `resolve-review-base.sh` = `0bccee9cfa419ead7e47b946b10c4c1803070108`.

### What I verified (with evidence)

- **Spawn-cwd guard**: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=bug/refuse-split-empty-userinfo/hel-1935`.
- **Diff scope**: `git diff --stat BASE...HEAD`: code changes are confined to `helio-mcp/src/config.ts` (+6/-2), `config.test.ts` (+10) and `httpConfig.test.ts` (+10), plus the change dir. No UI or backend change, so step 4 does not apply and no servers were started.
- **AC1 (strip `[\t\n\r]` before the raw `@` check)**: `config.ts:57-58` now runs `const parsedText = raw.trim().replace(/[\t\n\r]/g, "")` and then `rawAuthority(parsedText).includes("@")`. This is inside `validateApiBaseUrl`, which both `loadConfig` (`config.ts:87`) and `loadHttpConfig` call.
- **AC2 (the three ticket forms are refused in stdio and HTTP mode with the fixed message)**: all three forms, plus `\r`, `\r\n` and backslash+tab variants, are in `USERINFO_CASES` in both test files. Those tests assert the variable name, the word "userinfo", no echo of the value and no needles. Fresh run at HEAD (`npx jest --maxWorkers=2` on both files, nice 19): `Tests: 92 passed, 92 total`, exit 0.
- **AC3 (red first)**: I swapped in the base `config.ts` (`git show 0bccee9cf:helio-mcp/src/config.ts`), re-ran the tests and got `Tests: 12 failed, 80 passed`, exit 1. The 12 failures are exactly the 6 new tab/newline/CR cases times the 2 loaders. The 2 GUARD (leading/trailing `\u0001`) cases pass on base, as their label says. This matches the committed `red-run.txt` (`12 failed, 80 passed, 92 total`). I restored the file with `git checkout HEAD -- helio-mcp/src/config.ts`, and the tree is clean apart from the evaluator's untracked `evaluation-1.md`. The red run sharing a commit with the fix (the pre-commit hook refused a separate commit) is allowed by the AC's "or kept as evidence" clause.
- **AC4 (accepted forms still load)**: `https://h/a@b` is asserted to load at `config.test.ts:52` and `httpConfig.test.ts:54`, and it passes. My independent fuzz (below) found 0 false refusals.
- **AC5 (no new "credential")**: `git grep -i credential` under `helio-mcp/src` gives 96 lines at HEAD and 96 at base.
- **Driver addition: mutation**: `mutations.txt` records (a) strip removed -> 12 red and (b) strip only `\t` -> 6 red. My own base-swap above is a stronger form of mutation (a), and it reproduced.
- **Driver addition: other parser normalizations**: I ran an independent oracle fuzz (`.concertino/scratch/HEL-1935/fuzz.mjs`). For each input it inserts a marker `Z` before the `@` and asks `new URL` whether the marker lands in `username` or `password`, then compares that answer with the HEAD logic copied from `config.ts`.
  - Inputs: 7 scheme variants (case, a tab inside the scheme, a leading space or C0), followed by 3 separator characters drawn from `/ \ \t \n \r space \u0001 \u0000 \u000b \f :   %2F . ? #`, followed by 4 tails.
  - Result: `checked 48818 discrepancies 0`, with no misses and no false refusals.
  - The leading/trailing C0 and backslash cases are pinned by tests. `probes.txt` shows that the `%40` and fullwidth `@` forms throw during parsing.
- **Hygiene**: helio-mcp `tsc --noEmit -p tsconfig.typecheck.json` exit 0, `prettier --check` on the 3 files is clean, and `eslint --max-warnings=0` on the 3 files exit 0. No configured concertino gate's `when` matches `helio-mcp/**`, so these are sanity checks rather than gates.
- **Spec delta**: `specs/mcp-request-path-safety/spec.md` adds the tab/newline normalization sentence and a scenario that matches the behavior.

### Verdict: CONFIRM

### Non-blocking notes
- `stripTrailingSlashes(raw)` still returns a value with any tab or newline left inside an accepted path. This is explicitly a non-goal in design.md and out of scope here.
