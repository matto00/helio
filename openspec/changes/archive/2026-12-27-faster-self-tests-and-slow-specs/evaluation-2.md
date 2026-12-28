## Evaluation Report — EVAL_CYCLES=1 (evaluation-2.md)

Reviewed: `8e63f9c2b9cd54bf05d070a4a2f76505892bfc2c`, as the change since `54d64c5af` (evaluation-1). Everything before that
was judged in evaluation-1 and has not changed.

### Phase 1: Spec Review — PASS

Issues: none.

- The spec delta now states the allow-list, and the guard does what it says.
- Task 6.3 is still open on purpose: the one full backend suite runs after `main` is merged, and before this PR merges.

### Phase 2: Code Review — PASS

Issues: none.

**Scope.** 14 files: the hook's comment, two documents, scripts, planning files and evidence. Nothing under `backend/`,
`frontend/` or `.github/`, and `package.json` is unchanged. In the hook only comment lines differ.

**Change request 1 (parity guard): fixed.** The guard now allows a few line shapes and refuses the rest.

- My first probe (`eval/parity2.mjs`): every skip it let through before is caught now.
- 23 new attempts on the real hook text (`eval/parity3.mjs`), all caught. Among them: a check in the background, piped or
  continued on the next line; `npm` or `node` replaced by a function; a `PATH=` prefix; `kill $$`; a sourced file; a heredoc
  around the checks; `set +e`; `set -en`; the condition negated or given a variable; an `else` branch; the block twice or
  first; a command inside or after the echo; `--if-present`.
- One more edit passes: deleting `npm test` from the hook. That is not a skip. The guard never claimed to hold the
  list of hook checks, the spec does not ask for it, and CI runs jest anyway.
- The selftest has 30 cases and all pass. Against the old guard 15 of them fail (`red-parity-allow-list.txt`); 8 of those
  are faults the old guard let through, 7 only expect the new message.
- The file is back to 357 lines; the new cases are in a file of their own.

**Change request 2 (prose): fixed** in all six places, and in design D7.

**Change request 3 (forced-skip comment): fixed.** It now says that a forced run hides every real failure and that only the
CI branch stops a green run.

**Gates.** Read, not repeated: `check:precommit-ci-parity`, its selftest, `selftest:precommit-scope` and
`check:no-credential-leak:selftest`, all recorded green on this commit. Lint, format and jest have no gate record on this
commit, but the full hook ran when it was committed (`hook-cr-commit.txt` in the run's evidence folder: exit 0, 1431 and
14088 jest tests passed). Full jest suites so far: four, all in commit hooks. Full backend suites: none.

### Phase 3: UI Review — N/A

### Overall: PASS

### Were any earlier suggestions really change requests?

No. I checked the one that came closest: the leg guard accepts a `needs:` that would let a reused `main` run skip
`backend-compile`. That can't go unnoticed. `ci-main-reuse/verdict.mjs` turns `ci-complete` red when `backend-compile` is
skipped, and `structure.mjs` refuses a `needs: reuse` or a job condition on it.

### Non-blocking Suggestions

All four are carried over from evaluation-1:

- Design D3 (lines 37 and 39) still lists the dropped `OutputHistoryBatchedThin` edit and the limiter fault that stayed green.
- `timings.md` says "except the three noted" without marking which three.
- `ci.yml:370` is one 201-character comment line.
- `check-ci-backend-selftest-leg.mjs` could compare the decision step's keys, so that an `env:` or a checkout `ref:` can't
  change its answer.
