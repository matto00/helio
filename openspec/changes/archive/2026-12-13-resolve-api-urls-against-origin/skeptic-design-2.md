## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed tree: base 277464faf5492b1281fc1a85af1881ac841f52d3. Nothing is committed and the change dir is untracked. I reviewed it cold and did not rely on round 1's verdict. Probes are in
`/home/matt/Development/helio/.concertino/scratch/HEL-2117/skeptic-design-2-probe/`.

### What I verified (with evidence)

1. **The trailing-slash strip as specified does not run under jest. Reproduced, and this is load-bearing.**
   Design Decision 1 says the new `frontend/src/config/apiOrigin.ts` "imports `API_BASE_URL` from `"./env"`".
   The jest mapper is `"^.*/config/env$"` (`frontend/jest.config.cjs:12`). It matches the raw import specifier, so it
   does not match `"./env"`; `node -e` prints `false` for `"./env"` and `true` for `"../config/env"`.
   `apiOrigin.ts` would therefore load the real `env.ts`, whose `import.meta` fails under ts-jest's CommonJS output.
   The probe used the frontend's own ts-jest and tsconfig, a copy of the `env.ts` line, the same mapper, and a test that mocks
   `./config/env` with `"https://api.example.test/"`:
   - `apiOriginDot.ts` (imports `"./env"`) → `Test suite failed to run … src/config/env.ts:1:29 - error TS1343: The 'import.meta' meta-property is only allowed when the '--module' option is …`
   - `apiOriginUp.ts` (imports `"../config/env"`) → passes, and the per-file `jest.mock` reaches the module, so the strip runs on the mocked value.

   `httpClient.ts` imports `API_ORIGIN` (Decision 1), so with `"./env"` every jest suite that transitively imports
   `httpClient` would fail to compile. Separately, the per-test `jest.mock(".../config/env")` would not reach
   `apiOrigin.ts`, because it would resolve a different module path. So the claim that the test "runs through the production
   strip in `apiOrigin.ts`" is false as written. With a specifier ending in `/config/env` it holds, and mutation (b) in task 3.5
   (remove `stripTrailingSlashes`) then genuinely turns the trailing-slash fanout test red.
2. **`no-restricted-imports` cannot collide.** `eslint.config.cjs` (128 lines, read in full) has no
   `no-restricted-imports` and no `no-restricted-syntax` entry in any block. Both new entries are free of override hazards
   today. ESLint's `no-restricted-imports` builds its pattern matcher with `allowRelativePaths: true`
   (root `node_modules/eslint/lib/rules/no-restricted-imports.js:312`), so a `group` pattern can match `../config/env`.
   No test file imports `API_BASE_URL` (grep of `*.test.ts(x)` finds none; those files only use it inside `jest.mock` factories),
   so the restriction does not hit test code. The harness asserts both the reporting case and the exempt case.
3. **The guard harness is runnable and genuinely red with the rule absent.** The precedent
   `scripts/check-eslint-ts-rules.mjs` loads `eslint` through `createRequire(<root package.json>)` with `cwd: repoRoot`, and it is
   wired at `package.json:65-66`, `.husky/pre-commit:30-31` and `ci.yml:89-90`. The planned check asserts that six bad snippets each
   produce a `no-restricted-syntax` message under the real config. With the block absent, none do, so the check fails, and the
   failure comes from the rule's absence rather than from the harness. Task 1.1 now installs root dependencies (the worktree has
   no root `node_modules` yet, which I confirmed). The **selftest's content is unspecified**: the design says "plus its selftest"
   and nothing more, and the claim that the harness is "red if a later block overrides it" is never exercised against a
   fixture config (see CR 2).
4. **Sweep completeness.** I re-ran a non-test grep of `frontend/src` for raw sinks (`fetch(`, `EventSource`, `sendBeacon`,
   `window.open`, `location.*`). There are bare `/api` URLs only at `pipelineRunFanout.ts:203` and `:271` and at
   `usePipelineRunEvents.ts:194`. `draftPreviewClient.ts:160`, `preferencesSaveQueue.ts:35` and `track.ts:94` already prefix the
   base. The other `/api` literals are httpClient arguments, httpClient-bound constants and ternaries, `shellRouting.ts:10`,
   `httpClient.ts:45-47` `includes` checks, or comments. That matches design.md's Context, and the disable count stays plausibly
   under the ~25 stop threshold.
5. **AC trace.** AC1 maps to tasks 1.2 and 3.3. AC2 maps to 2.1, with a row-count re-check. AC3 maps to 1.3, 3.4 and 3.5(a)/(c).
   AC4 maps to 1.2, 3.1 and 3.5(b), but only once CR 1 is fixed. AC5 is covered by existing assertions of the root-relative URL
   under the `""` envMock (`pipelineRunFanout.test.ts:121`, `usePipelineRunEvents.test.ts:87`), which must stay green, plus the
   e2e runs in 4.2. File sizes: `pipelineRunFanout.ts` has 367 lines and `usePipelineRunEvents.ts` has 261.
6. **No placeholders or contradictions** beyond the items below. The executor-filled inventory has defined columns and a
   verification step.

### Verdict: REFUTE

### Change Requests

1. **design.md Decision 1 (and task 3.1): change `apiOrigin.ts`'s import specifier.** It must import `API_BASE_URL` from a
   specifier ending in `/config/env` (for example `"../config/env"`), not `"./env"`. Add a one-line comment saying why:
   the jest `^.*/config/env$` mapper matches the raw specifier, and `"./env"` would load the real `import.meta` module
   (TS1343) and bypass the test's `jest.mock`. Also state the acceptance signal in task 3.1: the full frontend jest suite still
   compiles, and the trailing-slash fanout test is green with the strip and red with it removed (3.5(b)).
2. **design.md Decision 3 and task 1.3: specify what `check-api-url-guard.selftest.mjs` proves.** Follow the
   `check-eslint-ts-rules` precedent: the check takes an optional config path, and the selftest asserts (a) green on the real
   `eslint.config.cjs`; (b) red on a fixture config with the guard block removed; (c) red on a fixture config where a later block
   sets `no-restricted-syntax` for `frontend/src/**` with different selectors. Case (c) is the override hazard the design comment
   warns about, and nothing currently tests it. (d) The same applies to the `no-restricted-imports` entry, red when it is removed.
   Fixture configs go under `os.tmpdir()` as in the precedent, never in the repo.

### Non-blocking notes

- Selector `CallExpression[callee.object.name='httpClient']` exempts a literal anywhere among the call's direct arguments, not
  only the first (for example a literal `params` value). That is harmless, but the design text says "an argument", which is
  accurate. Keep it that way in the PR description.
- Make sure the `no-restricted-imports` block is scoped to `frontend/src/**` non-test files, or say explicitly that it also
  covers tests. Either works today because no test imports `API_BASE_URL`.
