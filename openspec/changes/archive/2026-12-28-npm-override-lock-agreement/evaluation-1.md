## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit 2579d6c2a6182b761439e8582a10145923f117c9 against base 6240aa146. My own trials ran on scratch copies with
npm 10.9.9 and `--ignore-scripts`.

### Phase 1: Spec Review — PASS

Issues: none.

- **Cause reproduced.** The check fails on scratch copies of main's trees (with the override) and of #1615's, both naming
  `brace-expansion@1.1.22` under `minimatch`. The bundle inputs in `evidence/bundle-install.txt` are #1615's current head
  2eb51e7be: the root manifest and lock match GitHub's blob hashes. I did not repeat the `npm ci` runs on that bundle; the
  design skeptic got the same four results independently.
- **Override removal is safe.** GitHub's advisory list today: the highest fix in the 1.x line is 1.1.21; 1.1.22 is locked.
  `evidence/audit.txt` uses the same three `audit-ci` commands as `ci.yml`, all exit 0.
- **No lock file changed** (`git diff` against the base is empty for all three).
- **Evidence matches its claims.** `green.txt` is byte-identical to the recorded gate log; `red-main.txt` shows the same
  failure I got from main's trees; the `--include=dev` red shows only the `NODE_ENV=production` case failing.
- The three spec scenarios are covered by the self-test. All tasks are done, no scope creep.

### Phase 2: Code Review — PASS

Issues: none blocking.

**CONTRIBUTING.md.** File sizes, comments (they give reasons and hazards; the HEL-2314 references state the reason
inline), the dependency runbook's place and the test rules are all followed. No browser test was added.

**Gates.** Reused through `gate-run.sh check` (same code key): `check:npm-lock`, `check:npm-lock:selftest`,
`check:dependabot`, `format:check`. Lint, typecheck and the jest suites (1425 suites, 14223 tests) passed in the commit
hook log; not run again. Spot checks run by me: ESLint on the two new scripts (0), the check (0.8 s) and its self-test,
`check:openspec`, `check:spec-structure`: all pass.

**Can the check pass when it should fail?** Run against main's trees with the override, under 20 environment settings:

- Still fails: `NODE_ENV=production`, `omit=dev`, `only=prod`, `production`, `global`, `legacy-peer-deps`, `force`,
  `workspaces`, `package-lock=false`, `parseable`, `long`, `json=false`, `prefix`, `local-prefix`, `loglevel=silent`,
  `install-strategy=nested`, `offline`, `unicode=false`.
- **Passes wrongly: `npm_config_depth=0` and `npm_config_link=true`.** See suggestion 1 for why this does not block.

Other disagreements it reports correctly, on copies of the real trees: another override dropped, a direct range moved
without the lock, a locked package removed, a dependency added only to `package.json`.

**Is each self-test case red for the right reason?** Deliberate faults in a copy of the check:

| Fault                                            | Cases that go red                          |
| ------------------------------------------------ | ------------------------------------------ |
| Non-zero exit without a listed problem ignored   | unreadable lock file only                  |
| `report.problems` ignored                        | both override cases (reason text differs)  |
| Only the root directory checked                  | all but "missing npm"                      |

**Runbook followed literally:**

- Root, override put back: `npm install` alone leaves the lock byte-identical and the check red, as the text says. After
  deleting the `node_modules/brace-expansion` keys and running `npm install`, 2.1.8 is locked, the check passes and
  `npm ci` passes.
- `frontend/` with a trial override: the same steps work with `npm --prefix frontend install`.
- `npm update brace-expansion` moves a 1.1.16 lock entry to 1.1.22 with no change to `package.json`.

### Phase 3: UI Review — N/A

No UI, backend or schema file changed. (`openspec/changes/**` is not a trigger.)

### Overall: PASS

### Change Requests

None.

### Non-blocking Suggestions

1. `scripts/check-npm-lock.mjs:15`: add `"--depth=Infinity"` and `"--no-link"` to `NPM_ARGS`. A `depth=0` or `link=true`
   npm setting makes the check print OK on main's mismatch, and design decision 2 says the result must not depend on the
   caller. Not blocking: `ci.yml` runs the check with no such setting, no `.npmrc` is tracked, and with `depth=0` in the
   environment the self-test, which runs in the same job, goes red. I confirmed that `--depth=Infinity` fixes the `depth`
   case; I did not try `--no-link`.
2. `docs/dependency-management.md`, runbook step 2: say to run `npm update <package>` in the directory that holds the lock
   file (`npm --prefix frontend update <package>`). Step 3 gives per-directory lines, step 2 does not.
3. Same page, "CI CVE gate": the sentence just above the new paragraph says `frontend/.audit-ci.jsonc` has an empty
   `allowlist`. It has many entries now. This was already wrong before this change.
4. PR text: say that #1615 may still have other failures once it installs.

Note: the agent guard refused two of my calls that edited files from the shell: `sed -i` on scratch copies, and a
correction to this report. I used the routes it names (`git apply` on a patch, and the Write tool).
