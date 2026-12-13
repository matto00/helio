## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed tree: base 277464faf5492b1281fc1a85af1881ac841f52d3 (nothing committed; change dir untracked). Probes live in
`/home/matt/Development/helio/.concertino/scratch/HEL-2117/` (`skeptic-design-probe2.cjs`, `skeptic-design-count.cjs`,
`skeptic-jestprobe/`), run against the main checkout's installed `eslint` 9.39.3 / esquery 1.7.0 / typescript-eslint.

### What I verified (with evidence)

1. **The three bare fetch sites are real, and the set is complete for fetch/stream sinks.** A grep of non-test
   `frontend/src` for `fetch(`, `EventSource`, `sendBeacon`, `window.open`, `location.(href|assign|replace)` and `new URL(`
   finds bare `/api` only at `pipelineRunFanout.ts:203` and `:271` and `usePipelineRunEvents.ts:194`. Every other raw
   fetch already prefixes `${API_BASE_URL}`: `draftPreviewClient.ts:160`, `preferencesSaveQueue.ts:35`, `track.ts:94`,
   `landing/betaRequest.ts:19`, `useGoogleSignIn.ts:9`. `main.tsx:33` and `navigateTo.ts` navigate to SPA paths or to the
   server-supplied `authorizationUrl`/`LEGACY_KICKOFF`. No `/api` in `frontend/*.html`, `public/` or CSS. The only other
   axios instance is `httpClient` (`axios.create` appears once). Backend-emitted root-relative URLs: the only one is
   `UploadRoutes.scala:63` (`/api/uploads/image/<id>`), which HEL-2104 already covers. The design's sweep does not list
   this sink class (see note).
2. **The guard can be expressed with `no-restricted-syntax`.** I ran both selectors
   `Literal[value=/^\/api(\/|$)/]:not(:matches(CallExpression[callee.name='apiUrl'], CallExpression[callee.object.name='httpClient']) > Literal)`
   and the `TemplateLiteral[quasis.0.value.raw=...]` twin through `ESLint.lintText` with a `files: ["frontend/src/**/*.{ts,tsx}"]`
   + `ignores: [test globs]` block. Result: **mismatches=0 over 19 cases.** It flags fetch, template fetch, EventSource,
   window.open, JSX `src`, bare const, `"/api"`, ternary branches, and a nested object literal inside an httpClient call.
   It passes `apiUrl(...)`, `httpClient.get<T>(...)` with type args, comments, `"/apiary"`, the `` `/api/${string}` `` type
   (TSTemplateLiteralType is not TemplateLiteral), and test paths. The regex literal in `pwaConfig.ts:67` is not flagged.
3. **The disable-count escape hatch is sound.** Running the designed rule over the real tree flags **20** sites
   (`skeptic-design-count.cjs`): the 3 bugs; `uploadImageUrl.ts:8` (to be converted); 3 `httpClient.ts:45-47`
   `url.includes` checks; `shellRouting.ts:10`; 11 httpClient-bound consts or ternaries (`askService` 57/58,
   `assistantConversationsService:15`, `refinementService:12`, `resourceFolderService:11`, `pipelineServiceRuns` 32/33,
   `dataSourceService` 77×2/96/97); and 1 co-located test fixture. That leaves about 16 classifications after the fixes,
   which is well under the ~25 stop threshold. The threshold is meaningful. ESLint 9 also reports unused disable
   directives, so with `--max-warnings=0` stale disables fail lint.
4. **The red-proof approach as specified does NOT run (reproduced twice).** Design Decision 3 / task 1.2 put the guard
   test at `frontend/src/services/apiUrlLintGuard.test.ts` using `new ESLint({ overrideConfigFile })` → `lintText`. Under jest:
   - `overrideConfigFile: <path>` → `TypeError: A dynamic import callback was invoked without --experimental-vm-modules`
     (`eslint/lib/config/config-loader.js:186`, in both node and jsdom envs).
   - the frontend jest env is `jsdom` (`frontend/jest.config.cjs:6`). There, even `require(config)` + `overrideConfig`
     fails: `ConfigError ... structuredClone is not defined`.
   - Only `@jest-environment node` + `overrideConfigFile: true, overrideConfig: require(<root eslint.config.cjs>)` passed.
   `eslint` and `typescript-eslint` are root devDependencies, not frontend ones. A frontend jest test therefore depends on
   the root `node_modules`, and so does `npm --prefix frontend run lint` (`eslint src`). Task 1.1 installs only `frontend/`.
   The repo already has a working precedent for an ESLint-config guard: `scripts/check-eslint-ts-rules.mjs` plus its
   `:selftest`, wired into `package.json:65-66`, `.husky/pre-commit` and `ci.yml:89-90`. The literal lint mutation in 3.5
   (re-add the bare fetch, run lint, see red) is a genuine red.
5. **The env strip can only partly be tested as designed.** `^.*/config/env$` maps to `envMock.ts`
   (`jest.config.cjs:12`), so `config/origin.ts` stays unmapped and its pure `stripTrailingSlashes` is directly unit-testable.
   That part is genuine. The `env.ts` wiring (`API_BASE_URL = stripTrailingSlashes(...)`) never executes under jest,
   though. Decision 4's trailing-slash case ("passed through the real strip function" inside a mock, or a mutable mock)
   applies the strip in the test's own mock. Deleting the call from `env.ts` would leave that test green. The spec
   scenario "API base with trailing slash → run-events targets …/api/…" would then rest on evidence that cannot fail.
6. **The CORS risk is handled adequately as a verification task.** `ApiRoutesTree.scala:88-89` wraps the tree in
   `handleRejections(corsRejectionHandler) { cors(corsSettings) {`. `corsSettings` (`ApiRoutesServiceWiring.scala:317-319`)
   allows the configured origins and GET. All three fetches are simple GETs with `credentials: "include"` and no custom
   headers, so they need no preflight. Task 2.2's confirm-or-escalate is the right shape.
7. **Placeholders, contradictions, scope:** no TBDs that block work. The sweep inventory is deliberately executor-filled
   with defined columns and a row-count re-check, which is acceptable. Every AC maps to a task: run-events (3.3); sweep
   (2.1); guard plus mutation (3.4/3.5); trailing slash (3.1); dev/e2e (4.2). There is no scope drift. File lengths:
   `pipelineRunFanout.ts` is 367 lines and `usePipelineRunEvents.ts` is 261, so both stay under 400 with a one-line import.

### Verdict: REFUTE

### Change Requests

1. **Pin a red-proof harness that actually runs** (Decision 3, task 1.2). The specified
   `frontend/src/**.test.ts` + `overrideConfigFile` cannot run under this repo's jest (finding 4). Pick one approach and
   write it into design.md and tasks.md:
   (a) a `scripts/check-api-url-guard.mjs` + `.selftest.mjs` pair, modelled on `check-eslint-ts-rules.mjs`, wired into
   root `package.json`, `.husky/pre-commit` and `ci.yml` beside `check:eslint-ts-rules`. Recommended: it is node-native
   and needs no jest workaround.
   (b) a jest test with a `/** @jest-environment node */` docblock that loads the real root config via
   `overrideConfigFile: true, overrideConfig: require("<repo>/eslint.config.cjs")`, plus a statement of how the CI
   frontend-jest job resolves root `eslint`.
   Either way, the harness MUST lint against the real `eslint.config.cjs` (so it is red with the rule absent and red if
   a later block overrides `no-restricted-syntax`). Exempt cases MUST assert "no `no-restricted-syntax` message", not
   "no messages", because other rules fire on fixture snippets.
2. **Make the trailing-slash proof failable by mutation** (Decision 1/4, spec "API base trailing slash is ignored").
   Either put the strip in code jest executes, or add a separate proof that fails if the `env.ts` call is removed and
   record it as the mutation. For example, a module outside the `config/env` mapper that imports the raw value and
   exports the stripped `API_BASE_URL`, so a test that mocks `config/env` with `"https://api.example.test/"` hits the
   production strip. A test whose mock applies the strip itself must not be presented as proof of the spec scenario. If
   the wiring is left untestable, design.md must name that residual explicitly.
3. **Install root dependencies in task 1.1.** `eslint`/`typescript-eslint` are root devDependencies, so tasks 1.2, 3.4,
   3.5 and 4.1 (`npm --prefix frontend run lint`) need `nice -n 19 npm ci` at the worktree root as well as in `frontend/`.

### Non-blocking notes

- Add a "backend-emitted root-relative URLs" row class to the sweep inventory. I found only `UploadRoutes.scala:63`
  (HEL-2104-covered) and `OAuthBindingCookie.Path` (a cookie path, not a URL). Recording it closes the "server hands the
  client a `/api` URL" gap explicitly.
- The guard's test exclusions miss co-located fixture dirs: `features/dashboards/test/PublicDashboardViewerPageLayoutFixtures.tsx:33`
  is flagged. Either add `frontend/src/**/test/**` to the block's `ignores` or classify it in the inventory.
- `no-restricted-syntax` is a single rule key. A later config block that sets it for overlapping files would silently
  replace these selectors. Change Request 1's real-config harness catches that. A one-line comment in
  `eslint.config.cjs` naming the hazard would help.
- `apiUrl.ts` must import only `config/env`, never `httpClient`/axios. `landing/betaRequest.ts:12-14` deliberately keeps
  axios out of the landing bundle, and `scripts/check-landing-build.mjs` exists.
- The guard does not flag a hand-rolled `${API_BASE_URL}/api/...` template (its first quasi is empty). That is harmless
  because the URL is correct, but it is the reason converting the existing sites to `apiUrl` is a convention, not
  something enforced. Say so in the PR alongside Risk 3.
