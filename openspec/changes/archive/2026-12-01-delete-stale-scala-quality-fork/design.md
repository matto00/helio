## Context

See proposal.md - Why. Verified on main 5e6f512ac:

- `package.json:41` maps `check:scala-quality` to `node scripts/check-scala-quality.selftest.mjs && node
  scripts/check-scala-quality.mjs` (root copy). `.husky/pre-commit:19` and `.github/workflows/ci.yml:135` both run
  `npm run check:scala-quality`.
- `git grep -n "backend/scripts/check-scala-quality" -- . ':!openspec/changes/archive'` returns zero hits.
- The fork imports only `node:fs`, `node:path`, `node:url`; no repo-local module.

## Goals / Non-Goals

**Goals:** remove the fork; prove no live reference remains; prove the live check still runs and still fails on a
planted violation.

**Non-Goals:** see proposal.md - Non-goals.

## Decisions

1. **Delete outright, no stub or redirect.** A stub pointing at the root copy is still a second file to keep in sync.
   Alternative (leave a README note) rejected: the ticket's point is that the file should not exist.
2. **Leave archived openspec hits untouched.** Hits under `openspec/changes/archive/` (e.g.
   `2026-09-22-move-health-routes-to-root`, `2026-12-01-scalatest-fqn-prefix`) describe past state. Editing archived
   history would falsify the record; the ticket's tree-wide search excludes them with a stated reason.
3. **Evidence, not tests.** There is no behavior to unit-test for a deletion. Evidence is: (a) the tree-wide search
   before and after (zero live hits after); (b) `npm run check:scala-quality` exit 0 after deletion; (c) a planted
   inline-FQN violation in a backend Scala file makes the same command exit non-zero, then is reverted and never
   committed; (d) `git status` clean of the plant afterward. The red-first rule (C12) is satisfied by (c): the plant
   is the failing run, captured as `.txt` evidence.

## Risks / Trade-offs

- [Some unlisted tool resolves the fork by a computed path] → search covers the literal path and the bare basename
  across the whole tree (including dotfiles, workflows, hooks, configs); only root-copy and archive hits exist.
- [Planted violation leaks into a commit] → plant, run, revert in one shell invocation; assert `git status --short`
  shows nothing for that file before any commit.

## Gate-Chain Implications Checklist

The change deletes a file that no gate executes; the gate chain (`.husky/pre-commit` → `npm run check:scala-quality`
→ root `scripts/check-scala-quality.mjs`) is not modified.

- **What does it execute?** Unchanged: the root copy and its self-test. The deleted file was never executed.
- **What environment does it inherit, and from where?** Unchanged.
- **Does it write anything outside its own sandbox?** No.
- **Does it behave differently from a linked worktree than from a main checkout?** No; the root copy resolves the repo
  root from its own location, and the deleted file was never invoked from either.
- **What happens on its first run?** Unchanged.

## Planner Notes

- Self-approved: `skip_specs: true` (no behavior change); no escalation needed (no dependency, API or scope change).
