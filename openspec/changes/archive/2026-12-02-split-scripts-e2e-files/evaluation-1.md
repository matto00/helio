## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD 2845aca6649a73e504640fe269065a372548fe55 against the base resolved at review time,
7ac718671905ce190b3d61a332ab05d5da144f84 (`resolve-review-base.sh`). 356 files changed.
Eval scratch: `/home/matt/Development/helio/.concertino/scratch/HEL-1946/eval1/`. No env file was read, and the
environment was not dumped.

### Phase 1: Spec Review — PASS
Issues: none blocking.

- AC1 (re-measure, before/after counts): `evidence/line-counts-{before,after}.txt` exist. I re-ran
  `git ls-files 'scripts/**' 'e2e/**' | xargs wc -l` myself. Only the two prod-capture JSON fixtures (658, 927) are
  over 400, which design D1 covers. No file this PR creates or grows is over 400.
  `frontend/.../PipelineDetailPage.draftMode.test.tsx` (805 lines) was already that long; this PR changed one
  comment line and did not grow it.
- AC2 (titles kept, shard weights updated): the title lists are identical (see Phase 2). `e2e/shard-weights.tsv` was
  regenerated with `weights --list` over 5 CI runs and has 0 ambiguous tests. I re-ran `plan 8` and it matches
  `evidence/weights.txt`: leg spread 4s before and 4s after. Every dev-project spec now has a weight. Base had 19
  spec files with no weight; the only head specs without one are prod-build-only (hel1683 parts) or excluded by
  `testIgnore`.
- AC3 (selftests still kill mutants; CLI and exit codes kept): verified independently (Phase 2).
- AC4 (same `--list` titles): verified independently against a base listing I made myself (Phase 2).
- AC5 (HEL-1849 fold-in and escalation): task 6.1 is the orchestrator's job and is still open. It is not part of
  the executor's scope.
- Tasks 1-5 are all checked, and the evidence files exist for each one.
- Constraints C6, C7, C8 and C9 are honoured:
  - C8, option R: `harness.mjs:231-275` requires exactly one occurrence of the find string across the entry and
    every module. It removes the copied modules directory by an exact derived path (`mutatedModsDir` rejects any
    path outside `scripts/`). The specifier rewrite count must be non-zero and equal to the entry's specifier
    count. Each new `-mods/` path has a `.gitignore` line.
  - C7: no guard module value-imports its entry. The selftest modules import the script under test, which is
    what the base selftests already did.
  - C9: diff below.
- The parent epic's identifier appears nowhere in the diff or in any commit message.
- `e2e/support/db.cjs`, `playwright.config.ts`, `package.json`, `.husky/` and the CI workflows are untouched.

### Phase 2: Code Review — PASS
Issues: none blocking.

Gates I ran myself, in WORKTREE_PATH:
- All exit 0: `npm run lint`, `format:check`, `typecheck`, `check:e2e-types`, `check:schemas` (and `:selftest`),
  `check:dependabot` (and `:selftest`), `check:openspec` (and `:selftest`), `check:no-credential-leak` (and
  `:selftest`), `check:e2e-user-cleanup-core:selftest`, `check:state-contrast:selftest`, `check:e2e-shard:selftest`,
  `check:e2e-user-cleanup`, `check:e2e-evidence-paths`, `check:e2e-prod-build-projects` (and `:selftest`),
  `check:precommit-ci-parity`.
- Root jest: 106 suites, 1035 tests passed.
- Frontend: `npm --prefix frontend run build` passed. I narrowed frontend jest to the 3 touched test files (3
  suites, 32 tests passed); the frontend diff is three one-line comment edits.

Parity, re-verified independently:
- **Selftest output parity.** I compared fresh output from all 7 touched selftests with `evidence/selftest-base.txt`
  (committed in fe1e864f1, before any source edit). Six are byte-identical. `check-openspec-hygiene.selftest`
  differs only in its elapsed-ms figure.
- **`--list` parity.** I built a base tree with `git archive 7ac718671` into eval scratch and ran
  `playwright test --list --reporter=json` there and at head, reduced with the executor's reducer. Dev: 1151 = 1151,
  byte-identical. `HELIO_E2E_PROD_BUILD=1`: 6 = 6, byte-identical. Both also match the committed
  `list-before-*.txt`.
- **Proof scripts.** I re-ran both from `.concertino/scratch/HEL-1946/proof/`.
  - `scope.mjs`: 52 files, 261 tests, 0 differences, `expect(` counts equal per file. Matches
    `evidence/scope-proof.txt`.
  - `decl-parity.mjs`: 31 unmatched differences, all in `check-no-credential-in-agent-surface.selftest.mjs`. Each
    one is the C8 harness retarget, the `getFailures()` getter or `selfPath`, which is design item (19). Every other
    file has zero differences or only allowed ones.
- **Moved-code mutants.** I wrote these myself, each different from the executor's mutants, in a throwaway
  `git worktree add --detach` at HEAD. I reverted each one and removed the worktree afterwards. All four were
  killed:
  - `e2e-shard/attribute.mjs`: the single-holder rule disabled. `e2e-shard.selftest` exits 1 with an
    AssertionError.
  - `check-dependabot-groups/yaml.mjs`: `unquote` returns the quoted text. The selftest exits 1 (cases a and b
    FAIL), and the real check fails too.
  - `check-schema-drift/parse.mjs`: bracket depth keyed on `{` instead of `[`. The real check exits 1 (fields
    missing from case classes), and so does the selftest.
  - `check-no-credential-in-agent-surface/coverage.mjs`: `computeDriftErrors` returns `[]`. The selftest exits 1
    with 7 failures, every one a COVERAGE DRIFT case. The unmutated selftest is green in the same tree.
  - The harness's resolution log (`evidence/credential-harness-resolution.txt`) shows find strings resolving in the
    entry (4), constants (20), checks (2) and coverage (2). So option R really does exercise module mutations.
- **Removed spec names.** A zero-hit grep for every renamed or deleted spec file name, outside the archive and this
  change, finds only the pre-declared synthetic fixture `hel1631-draft-mode.spec.ts` in
  `scripts/check-e2e-prod-build-projects.selftest.mjs`.

Code review:
- Facades are small: 3-91 lines for the support modules and scripts.
- New modules carry no TODO/FIXME, `any` or `@ts-ignore`. The three new
  `eslint-disable-next-line @typescript-eslint/no-unused-vars` lines (hel1773 parts) each state a reason. They are
  a consequence of repeating the seed hook per part (design item 12).
- Judgement on the as-implemented D5(e) items 5-19: each is behaviour-preserving and is backed by the CLI, selftest,
  list and proof parity above. Item (6), cases that run on import in static-import order, is deterministic in ESM.
  Item (8) is a stack-trace line number only. I found no unlisted behaviour change.

### Phase 3: UI Review — PASS
Issues: none. Phase 3 applies because the diff touches `frontend/**`. Those changes are comment-only, so there is
nothing to review on screen. The behavioural check here is the e2e failure investigation the orchestrator asked
for.

**Investigation of the executor's full-run failures (hel1743, hel1744, hel1746): they were caused by the
environment, not by the split.**
- I started the servers keyless, with `ANTHROPIC_API_KEY=` and the lane DB exported in the same command as
  `start-servers.sh`. `assert-phase servers` returned PASS. Per `backend/project/DevEnv.scala:66`, a key present in
  the process env, even an empty one, is never overridden from `.env`, and `ClaudeConfig` requires a non-blank key.
- I confirmed by behaviour that the backend was keyless. The control spec `hel1743-insight-refresh.spec.ts`, which
  this change does not touch, passed 1/1. It had failed in the executor's run with "expected failed, got ok",
  meaning that backend had a key.
- Every `hel1744-insight-panel-*` and `hel1746-ask-ui-*` part passed, 19/19 with 2 workers. That includes all 4
  `dashboard-drawer` variants and all 3 `author-and-public-viewer` variants that had failed.
- I also ran the C9-ruled `hel1780-shared-dashboard-panel-features` with the `hel1773-*`, `hel1794-*` and
  `hel1786-*` parts: 20/20 passed.
- hel1750 :102 and hel1752 :265 passed on the executor's isolated rerun, and this change does not touch either file.
- I stopped the servers with `stop-servers.sh`. Nothing is listening on 7378 or 10285.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- hel1780 (C9): the base `beforeAll` assigned `owner`/`viewer`/... one at a time, so if seeding failed partway,
  `afterAll` closed the contexts already created. Now the `let`s are only assigned once `seedSharedWorld`
  returns. A mid-seed failure therefore leaves those contexts to Playwright's worker teardown, not the explicit
  `afterAll`. The happy path is unchanged. This is a failure-path nuance worth one sentence in the PR body, not a
  change.
- PR body: say that the e2e failures in the executor's full run came from a backend with a model key, and that the
  keyless re-run passed (CI is keyless).
- Frontend jest was narrowed to the 3 touched files because the frontend diff is comment-only. CI runs the full
  suite.
