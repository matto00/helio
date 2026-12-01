## Standing Constraints

## 1. Tooling

- [x] 1.1 Record the pre-deletion tree-wide search (literal path and basename, whole tree incl. dotfiles) to evidence
- [x] 1.2 Plant an inline-FQN violation in a backend Scala file, run `npm run check:scala-quality`, capture the non-zero exit as `.txt` evidence, revert; verify `git status --short` is clean of the plant
- [x] 1.3 `git rm backend/scripts/check-scala-quality.mjs`; verify the file is gone
- [x] 1.4 Re-run the tree-wide search; verify zero hits outside `openspec/changes/archive/**` and record archive hits with why they are left

## 2. Tests

- [x] 2.1 Run `npm run check:scala-quality` after deletion; verify exit 0, captured to evidence
- [x] 2.2 Repeat the planted-violation run after deletion; verify non-zero exit, revert, verify the plant is never committed
- [x] 2.3 Commit through the pre-commit hook (no `-n`); verify the hook ran `check:scala-quality`
