## Context

See proposal.md (Why). The live guard is `scripts/check-scala-quality.mjs`: `.husky/pre-commit:19` runs `npm run check:scala-quality`, which (root `package.json:41`) runs `node scripts/check-scala-quality.selftest.mjs && node scripts/check-scala-quality.mjs`; CI runs the same npm script (`.github/workflows/ci.yml:135`). `backend/scripts/check-scala-quality.mjs` is an older fork (last changed by HEL-851, predates HEL-1332/HEL-1386's prefix widening, two-pass scan and selftest) with no caller anywhere in the tree.

## Goals / Non-Goals

**Goals:** the live guard flags inline `org.scalatest.<Name>`; the selftest makes that failable; the tree stays clean.

**Non-Goals:** deleting or re-syncing `backend/scripts/check-scala-quality.mjs` (scope; candidate follow-up); adding other test-library prefixes (`org.scalatestplus.`, `org.mockito.` etc.) — not asked, and `org.scalatestplus.` is a different namespace that `org.scalatest.` does not match (the regex requires a `.` right after `scalatest`).

## Decisions

1. **Prefix `org.scalatest.`** appended to `FQN_PREFIXES` — it ends in `.`, so `assertPrefixesEndInDot` accepts it and it can fire. Alternative "edit both copies": rejected, the backend copy is dead code; editing it would imply it matters.
2. **Fix the one existing hit** in `InsightRenderServiceSpec.scala` by adding `import org.scalatest.BeforeAndAfterEach` next to the existing `import org.scalatest.BeforeAndAfterAll` and writing `with BeforeAndAfterEach` on line 34. Behaviour-preserving (same trait).
3. **Proof (C12):** red first. (a) A planted-name run: plant an inline `org.scalatest.` name in a scratch fixture tree passed as the CLI's repo-root argument (the CLI accepts `process.argv[2]`), run `node scripts/check-scala-quality.mjs <fixtureRoot>` before the change (exit 0 = red: the defect) and after (exit 1), then remove the planted line and run again (exit 0). (b) Selftest red case added first and run against the unchanged guard (selftest fails), committed as `.txt` evidence before the prefix is added. (c) Mutation: after the fix, temporarily drop the prefix and confirm `npm run check:scala-quality` exits non-zero; restore.
4. **Scan the tree** with the widened guard (`npm run check:scala-quality` on the branch): must be clean after the one fix; the premise grep found exactly one non-import hit.

## Risks / Trade-offs

- A concurrent lane adding an inline `org.scalatest.` name would hit the hook after this merges — intended. Sibling lanes HEL-1894 (frontend) and HEL-1902 (`RestPaginatedRunSpec`) are re-scanned at Delivery; `RestPaginatedRunSpec` should be grepped on main at merge time.
- The InsightRenderServiceSpec edit is an import move only; it is verified by compiling and running that spec file (sbt, lane DB) once.

## Gate-Chain Implications Checklist

Both changed files are invoked by `.husky/pre-commit` through `npm run check:scala-quality` (`node scripts/check-scala-quality.selftest.mjs && node scripts/check-scala-quality.mjs`). This change adds one prefix string to the guard and two cases to its selftest; it adds no new I/O, process, git or environment use.

**What does it execute?** Node only: the guard reads `backend/src/{main,test}/scala/**/*.scala` under its own repo root (resolved from the script's location, or `argv[2]`) and prints findings; the selftest calls the guard's pure scan function in-process, then spawns `node scripts/check-scala-quality.mjs <tmpRoot>` once on a fixture tree it creates. No git command, no shell, no network.

**What environment does it inherit, and from where?** The pre-commit hook's environment (husky -> npm run, including git's `GIT_*` variables). Neither script reads any environment variable; the only implicit input is `os.tmpdir()` (i.e. `TMPDIR`) for the selftest's fixture root.

**Does it write anything outside its own sandbox?** No. The guard writes nothing. The selftest writes one `mkdtemp` fixture directory under `os.tmpdir()` and removes it (`rmSync` in a `finally`). Unchanged by this diff.

**Does it behave differently from a linked worktree than from a main checkout?** No. Paths come from `import.meta.url` (the checkout the script sits in) or an explicit argument; no git state, `GIT_DIR` or worktree metadata is consulted.

**What happens on its first run?** The same as every run: there is no cache, state file or initialisation step. The first run on a tree that still holds an inline `org.scalatest.` name would fail the hook, which is why the one existing hit is fixed in this same change.
