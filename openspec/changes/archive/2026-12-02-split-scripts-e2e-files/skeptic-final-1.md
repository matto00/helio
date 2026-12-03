## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `2845aca6649a73e504640fe269065a372548fe55` against base `7ac718671905ce190b3d61a332ab05d5da144f84`, resolved
live with `resolve-review-base.sh` (exit 0). Worktree clean apart from the untracked `evaluation-1.md`. No env file
was read and the environment was not dumped. Skeptic scratch: `/home/matt/Development/helio/.concertino/scratch/HEL-1946/skeptic-final/`.
UI review does not apply: the only `frontend/**` changes are three one-line comment edits.

### What I verified (with evidence)

**C8 owner condition: full mutation set of the credential guard's selftest, base vs head (independent).**
- I extracted `git archive 7ac718671` and `git archive 2845aca66` into scratch (`arch-base`, `arch-head`), tracked
  files only. In those scratch copies only, I instrumented `runMutatedScript` (base: in the selftest; head: in
  `check-no-credential-in-agent-surface-selftest/harness.mjs`) and `check()` to log every mutation run (find, replace,
  resolved file, exit status, first output lines, whether the `-mods` dir existed during the run) and every check
  result. Then I ran `node scripts/check-no-credential-in-agent-surface.selftest.mjs` in each tree. Tools are in
  `skeptic-final/tools/instrument.mjs` and `analyze.mjs`.
- Result (persisted: `/home/matt/Development/helio/.concertino/runs/HEL-1946/evidence/.concertino/scratch/HEL-1946/skeptic-final/mutation-analysis.txt`):
  - Both trees exit 0 with `check-no-credential-in-agent-surface.selftest: OK`. Each has 14 top-level mutation runs
    (plus 28 inside the HEL-996 recursive self-runs) and 97 checks.
  - `mutation sets identical in order: true`: every find/replace pair is byte-equal at base and head.
  - Every case gets the same exit status at both trees. The checks that follow each run have the same names and all
    pass. The failure text is the same: the same SURFACES `throw`s, the same COVERAGE DRIFT messages for openspec,
    notes and e2e-evidence, the same entry-guard FATAL, and the same high-entropy FAIL on the HEL-846 plant.
  - 12 of the 14 runs resolve in a MODULE at head (`constants.mjs` 10, `checks.mjs` 1, `coverage.mjs` 1). Only the entry-guard pair (#5, #6) resolves in the entry. Head stack traces name
    `scripts/.hel956-selftest-mutated-surfaces-mods/collect.mjs` and `.hel846-selftest-mutated-checks-mods/collect.mjs`,
    so the mutated module COPY ran, not the real modules. The option R retarget is exercised and is not vacuous.
  - Kill semantics. 10 runs are killing mutants: the mutated copy exits 1 and the case asserts that. 2 are identity
    controls (#4, #6): the copy exits 0 and the case asserts that. 2 are the pre-existing non-vacuity probes (#9,
    #10: "removing the check ... silently stops detecting the plant"): the copy exits 0 by design and the case asserts
    that. All 14 behave identically at base and head.
- Absent find string still throws, and removal is by exact path. I ran a direct probe of the head harness in
  `arch-head` (`tools/harness-probe.mjs`; persisted:
  `/home/matt/Development/helio/.concertino/runs/HEL-1946/evidence/.concertino/scratch/HEL-1946/skeptic-final/harness-probe-head.txt`):
  - An absent find string throws `expected exactly one occurrence`, and so does a string present in the entry AND
    the modules (`"import "`). No copy or `-mods` dir is written after a throw.
  - A module-resolved mutant (status 1) writes `-mods/{checks,collect,constants,coverage,run}.mjs`.
    `removeMutatedCopy` then removes the entry copy and that directory.
  - Two decoy siblings I planted (`...-surfaces-mods-decoy/`, `...-mutated-other-mods/`) SURVIVE. The removal is not
    a pattern match.
  - `mutatedModsDir` rejects a path outside `scripts/`, a nested path and a `.js` path.
  - At base, `runMutatedScript` throws unless `occurrences === 1` (source read).
  - After both full selftest runs, no `.hel*` mutated file or `-mods` dir is left in either tree's `scripts/`, or in
    the worktree after my in-worktree selftest run.
- The guard's modules never import the entry (`grep 'from "'`: only `./constants.mjs`, `./collect.mjs` and similar
  sibling imports). The entry's 2 module specifiers are both `from "`, so the rewrite-count equality holds. Each new
  `-mods/` path has a `.gitignore` line (`.gitignore:69,82,93,94,99`).

**Guard CLI parity.** From the archive trees, the guard is `OK` at both, and only `delivery-evidence` differs:
16835 → 16955 (+120). `git diff --no-renames --name-status 7ac718671 2845aca66` has exactly 120 `A` entries under
`openspec/` and none under docs, notes, helio-mcp or the fixture roots. The arithmetic matches D6(a).

**Other script CLI parity (independent, from the archive trees).** Stdout, stderr and exit code are byte-identical
at base and head for: `check-schema-drift`, `check-dependabot-groups` (normal mode), `e2e-shard` (no args, bad
`run`, bare `weights`) and the credential guard's stderr and code. The single difference is the
`check-dependabot-groups` bad-root stderr: stack-trace line numbers `:396/:429` → `:57/:90`, with the same message
and exit 1. That is declared item (8).

**AC1 (line counts).** I re-ran `git ls-files 'scripts/**' 'e2e/**' | xargs wc -l`. At head only the two
prod-capture JSON fixtures (658, 927) are over 400 (design D1; the ticket's "7 in scripts" count excludes them). At
base, 54 files were over 400. Outside `scripts/` and `e2e/`, the PR changes 7 files, each by ±1 to 3 comment lines
plus 5 `.gitignore` lines. None grows.

**AC2 (titles kept, weights).**
- Titles: see AC4.
- Weights: I regenerated them myself with `node scripts/e2e-shard.mjs weights --list <my fresh head --list
  --project=dev json> <the 5 run dirs>`. The output is **byte-identical** to the committed `e2e/shard-weights.tsv`,
  with 0 `ambiguous` errors.
- `gh run view` shows all 5 runs (47020015785, 47010064797, 46991017246, 46989586352, 46982236806) are `CI` /
  `main` / `push` / `success`.
- `plan 8` at head: spread 4s (1673-1677), the same as base's 4s.

**AC3 (selftests kill mutants; CLI and exit codes).** For the credential guard: the C8 run above. At head in the
worktree, all of these exit 0: `check:schemas`, `check:schemas:selftest`, `check:dependabot`, `:selftest`,
`check:openspec:selftest`, `check:no-credential-leak`, `:selftest`, `check:e2e-user-cleanup-core:selftest`,
`check:state-contrast:selftest`, `check:e2e-shard:selftest`, `check:e2e-user-cleanup`, `check:e2e-evidence-paths`,
`check:e2e-prod-build-projects` and `check:e2e-types`. `npm run lint` (eslint over the whole repo, max-warnings 0)
and `format:check` both exit 0. The per-script moved-code mutants are covered by the executor's evidence and the
evaluator's four independent mutants. I did not repeat them beyond the credential set.

**AC4 (same `--list` titles).**
- I ran fresh `playwright test --list --reporter=json` at base (the archive tree, with `node_modules` linked by
  symlink only) and at head, for the default config and for `HELIO_E2E_PROD_BUILD=1`. Each was reduced to
  `project | describe chain > title`, sorted.
- Default config: **1151 = 1151, byte-identical (`cmp`)**. Prod-build: **6 = 6, byte-identical**. There are no
  duplicate lines, and both reports have 0 load errors.
- My own coarse independent check over all 35 removed specs (`tools/scope-lines.mjs`, `scope-lines.txt`): the set of
  scope-affecting lines (`describe.configure`, `test.use`, `setTimeout`, `slow`, `skip`, `fixme`, hooks, tags and
  `mode:`) in base equals the set across that spec's parts plus its new support module in **35/35** files. Literal
  `test(` counts are equal in every file.
- "CI is green" can only be shown on the PR.

**AC5 (HEL-1849 fold-in).** HEL-1849 names one split, `e2e/hel1794-viewer-read-only.spec.ts`. That file is now
`hel1794-viewer-read-only-*.spec.ts`, with titles preserved per AC4. The escalation that lists HEL-1849 (task 6.1) is
the orchestrator's delivery step and is still open. HEL-1849 is untouched in Linear (status Backlog).

**The parent epic's identifier** has 0 hits in the diff, in the commit messages, in the branch name and in the
change directory, the untracked `evaluation-1.md` included.

**hel1780 (C9, driver ruling).**
- I extracted the base `beforeAll` body and the head `seedSharedWorld` body and diffed them. The only differences
  are: 7 assignments became `const` (the 5 actor/owner lines, `sharedId`, `tablePanelId`), one `postJson` call was
  reflowed by Prettier onto one line, and the `return {...}` was added. The constants and helpers moved verbatim and
  gained `export`. The `afterAll` is byte-identical.
- **Judgement on the evaluator's mid-seed-failure note.** At base, an actor created before a seed failure was
  already assigned, so `afterAll` closed its context. At head, those contexts are only closed when the worker's
  `browser` fixture tears down. Three things are the same either way:
  - The test outcome: a failed `beforeAll` fails the whole describe at both.
  - DB residue: `registerUser` records each user at registration (`e2e/support/auth.ts:65-66`), and global teardown
    deletes the recorded users. The world is never half-cleaned.
  - The happy-path cleanup.
- The only difference is which mechanism closes browser contexts on an already-failing run. I judge this to be within
  "same afterAll cleanup" (the hook is unchanged and every observable outcome is the same). It is not a
  structure-only violation that should block. It should be disclosed in the PR body (non-blocking note 1).

**The executor's e2e failures.**
- I started the servers myself with `ANTHROPIC_API_KEY=` and the lane DB exported in the same command
  (`start-servers.sh`, then `assert-phase servers` PASS).
- I ran `hel1743-insight-refresh` (the untouched control that failed in the executor's run with "expected failed,
  got ok"), every `hel1744-insight-panel-*` part, every `hel1746-ask-ui-*` part and `hel1780` with 2 workers:
  **25 passed, 0 failed** (log: `skeptic-final/e2e-subset.log`).
- The untouched control passing keyless confirms the executor's backend had a model key. The failures were
  environmental and not caused by the split. CI is keyless.
- hel1750 :102 and hel1752 :265 are in files this PR does not touch, and both passed on the executor's isolated
  rerun.
- I stopped the servers with `stop-servers.sh` (`STOPPED ports=7378,10285`), and `ss` shows both ports free.

**Judgement on design D5(e) "as implemented" items 5-19.** Each item preserves behaviour, and the parity above backs
that:
- (5) The counters became a mutable object. ESM cannot reassign an imported binding.
- (6) `e2e-shard.selftest` runs its case modules on import. This is deterministic in ESM. The base's per-case
  `try/finally` temp-dir cleanup moved with the cases, and an assertion throw still exits non-zero.
- (7) `check-schema-drift`'s top level is wrapped in functions called in the original order. Output and code are
  byte-identical.
- (8) A stack-trace line number changed (shown above).
- (9) and (10) Test-registering functions are composed. `--list` and the scope chains are identical.
- (11) to (17) Hoisted constants, hooks repeated per part, and single-part helper modules. The scope-line sets match
  35/35. Repeating the seed hook per part (hel1773 and others) seeds once per part, not once per file. That costs
  some time but cannot change titles or assertions.
- (18) hel1780 (above).
- (19) The C8 harness retarget, verified directly above.

None of these hides a behaviour change I could find.

### Verdict: CONFIRM

### Non-blocking notes
1. PR body: say that hel1780's seed now returns the world only after seeding completes. On a mid-seed failure, the
   contexts already created are closed by worker teardown instead of `afterAll`. Test outcome and DB cleanup are
   unchanged, because users are recorded at registration.
2. PR body: say that the executor's full-run failures (hel1743/1744/1746) came from a backend holding a model key.
   Keyless reruns pass: the evaluator's 19/19, and this gate's 25/25 including the untouched hel1743 control.
3. Task 6.1 (orchestrator): the escalation listing HEL-1849 is still owed before delivery, per AC5 and the driver
   ruling. The "CI is green" part of AC4 can only be shown on the PR.
4. Several specs now run their seed hook once per part (design item 12). This adds a little per-leg time, and the
   regenerated weights reflect it.
