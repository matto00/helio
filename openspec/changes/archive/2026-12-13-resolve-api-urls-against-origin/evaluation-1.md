## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `d13fe945d2246d21a3e2dfb43c7400f3a7c0105e`. The base was resolved live with `resolve-review-base.sh` and gave `277464faf5492b1281fc1a85af1881ac841f52d3`. The diff covers commits 2ff9d3137 (red), 171d831a0 and d13fe945d.

### Phase 1: Spec Review — PASS
Issues: none.

- **AC1 (run-events stream uses `API_BASE_URL`):** `pipelineRunFanout.ts:272` and `usePipelineRunEvents.ts:195` now call `apiUrl(...)`. The same bug in `runs/latest` (`pipelineRunFanout.ts:204`) is also fixed. The ticket named only :271, and the plan recorded the other two sites.
- **AC2 (sweep):** I re-ran the grep myself. It finds:
  - 239 non-test lines with a `/api` literal;
  - the 3 bare `fetch` sites, all fixed;
  - 5 hand-rolled `${API_BASE_URL}/api` sites, all converted;
  - no `${...}/api` mid-template URL anywhere;
  - no `/api` URL in `sendBeacon`, `EventSource`, `window.open`, `location.*` or `new URL` sinks;
  - no `/api` URL in `frontend/*.html` or `public/**`.

  Every remaining `/api` literal outside `apiUrl(...)`/`httpClient.<verb>(...)` is either a comment or one of the 10 reasoned disables (`grep -rn "eslint-disable.*HEL-2117" frontend/src` gives 10). This matches the design.md inventory. `ImagePanel.tsx` and `markdownUrls.ts` resolve through `resolveUploadImageUrl` from HEL-2104, so they are safe.
- **AC3 (guard, red by mutation):** confirmed red with my own runs (see Phase 2).
- **AC4 (trailing slash):** `stripTrailingSlashes` lives in `config/apiOrigin.ts` and runs at call time. Tests cover both forms: `.origin` (no slash) and `.trailingSlash` (slash).
- **AC5 (dev/e2e unchanged):** `apiOrigin()` returns `""` there, so URLs stay root-relative. I confirmed this live on port 7549 (Phase 3).
- **Tasks:** all ticked, and each matches the diff.
- **Scope and contracts:** no scope creep, no API, schema or backend change. The spec delta `api-origin-url-resolution` matches the implemented behaviour.
- **CORS:** the evidence in design.md cites `ApiRoutesTree.scala:88-89` and the mount points of both routes inside that CORS scope. I accept it as recorded; this is a frontend-only diff.
- **Constraint C1 is honoured:**
  - the trailing-slash test's `config/env` mock never strips, so only the production strip can make it pass (I proved this by mutation);
  - `check-api-url-guard.mjs` lints against the real root `eslint.config.cjs`;
  - its exempt cases assert only that there is no `no-restricted-syntax` (or `no-restricted-imports`) message.

### Phase 2: Code Review — PASS
Issues: none blocking.

**Gates, all run fresh by me in `WORKTREE_PATH`:**

| Gate | Result |
| --- | --- |
| `npm run typecheck` | exit 0 |
| `npm run lint` (root, `--max-warnings=0`) | exit 0 |
| `npm --prefix frontend run lint` | exit 0 |
| `npm run format:check` | exit 0 |
| `npm run check:api-url-guard` | OK |
| `npm run check:api-url-guard:selftest` | OK |
| `check:eslint-ts-rules` and its selftest | OK (no interference) |
| `npm --prefix frontend run build` | exit 0 |
| `node scripts/check-landing-build.mjs` | OK: landing/privacy/terms chunks are still free of axios and React |
| `npm test` (root jest, then the full frontend jest; lane `DATABASE_URL` exported in the same command, 3 workers) | 133/133 suites, 1373 tests; then 1204/1204 suites, 12232 tests; exit 0 |

**Red commit is genuinely red.** I checked out `2ff9d3137` in a throwaway detached worktree, ran `npm ci`, and ran the 5 new test files. Result: 5/5 suites failed.
- fanout `.origin`: received `/api/pipelines/pipe-origin/...`;
- `.trailingSlash`: received root-relative URLs;
- hook `.origin`: received `/api/pipelines/pipe-hook-origin/run-events`;
- both `apiOrigin*` suites: TS2307, because the module does not exist yet.

The test files and `check-api-url-guard.mjs` are byte-identical between `2ff9d3137` and HEAD (`git diff --stat` is empty), so the green tests are the same tests that were red. The red commit's `--no-verify` is called out in its commit message, as CLAUDE.md requires.

**My own mutations** ran in that throwaway worktree, moved to HEAD. The delivery worktree was never touched; each mutation was reverted and checked with `git diff --stat`, and the throwaway was removed afterwards.

| Mutation | Result |
| --- | --- |
| 3.5(b): `apiOrigin()` returns `API_BASE_URL ?? ""` (strip removed) | `pipelineRunFanout.trailingSlash.test.ts` FAILS, received `https://api.example.test//api/pipelines/pipe-slash/...`. 1 failed / 6 passed. Red as designed. |
| 3.5(a), widened: bare `` fetch(`/api/pipelines/${pipelineId}/run-events`) `` restored in BOTH `pipelineRunFanout.ts` and `usePipelineRunEvents.ts` | `eslint src` reports `no-restricted-syntax` at `pipelineRunFanout.ts:272:28` and `usePipelineRunEvents.ts:195:32`. Jest: all 3 origin suites FAIL (3 failed / 26 passed). |

**Wiring.** The guard and its selftest are wired in three places, each beside the `check:eslint-ts-rules` entries:
- root `package.json`: `check:api-url-guard` and `:selftest`;
- `.husky/pre-commit` lines 32-33;
- `.github/workflows/ci.yml` lines 91-93.

The selftest covers cases (a)-(d) against fixture configs under `os.tmpdir()`:
- (a) green on the real config;
- (b) guard block removed;
- (c) a later `no-restricted-syntax` override;
- (d) the `no-restricted-imports` entry removed.

No earlier config block sets either rule, so the new blocks replace nothing.

**Line-level disables.** All 10 are justified. I followed each constant to its use, and each value reaches only `httpClient.<verb>` or a non-URL check:

| Site | Use |
| --- | --- |
| `askService.ts:55-60` (`askPath`) | goes to `httpClient.post` |
| `assistantConversationsService.ts:15` (`BASE_PATH`) | used in 6 places, all `httpClient` |
| `refinementService.ts:12` (`REFINEMENTS_ENDPOINT`) | its one use is `httpClient.post` at :44 |
| `resourceFolderService.ts:11` (`foldersPath`) | 4 uses, all `httpClient` |
| `pipelineServiceRuns.ts:31-35` | goes to `httpClient.post` |
| `dataSourceService.ts:77` and `:96-100` | go to `httpClient.post`/`get` |
| `shellRouting.ts:10` | location prefix matching, not a URL |
| `httpClient.ts:44-50` | `url.includes` substring checks, not a URL |
| `uploadImageUrl.ts:8` | prefix matched against stored URLs and joined by `apiUrl()` |

**Code quality:**
- **One joiner.** `apiUrl` is the only builder; `uploadImageUrl` now delegates to it. There is no third builder, so the code is DRY.
- **Types.** `apiUrl` takes a `` `/api/${string}` `` path type. There are no `any`s. The `?? ""` tolerance is documented and covered by the test in `apiOrigin.tolerance.test.ts`.
- **Comments** follow the CONTRIBUTING ticket-reference rule: the decision is stated inline, not only the id.
- **Error handling** is unchanged (same try/catch around each fetch). No dead code, no TODOs, no over-engineering.

**File sizes** (touched source files, all under ~400): `pipelineRunFanout.ts` 368 (+1), `usePipelineRunEvents.ts` 262, `track.ts` 197, `eslint.config.cjs` 189, `draftPreviewClient.ts` 167. New files are 10-95 lines. `.github/workflows/ci.yml` is 1010 lines (+3), but it is a workflow config, not a source file. It was already far over, and the design required the wiring there. See suggestions.

### Phase 3: UI Review — PASS
Issues: none. Per the brief, the UI pass only confirms that run-status still updates in dev.

- **Setup.** I started servers with `start-servers.sh` on dev 7549 and backend 10456, with `DATABASE_URL=...helio_hel2117` exported in the same command and an empty `ANTHROPIC_API_KEY`. `assert-phase.sh servers` printed PASS.
- **Seed and run.** I registered a throwaway user, seeded a static source and a pipeline, opened `/pipelines/<id>` and clicked "Run pipeline". The `run-events` GET went root-relative to `http://localhost:7549/api/pipelines/<id>/run-events` and returned 200. The run POST returned 200, and the header settled on "Snapshot replaced: 2 rows".
- **Stream content.** I read the stream directly from the page while triggering a run. It returned 200 with `text/event-stream; charset=UTF-8` and the events `queued` → `running` → `node-progress` → `succeeded`.
- **Chip.** `npx playwright test --workers=2 e2e/hel1643-run-events-reconnect.spec.ts`, run with the lane env in the same command, gave 1 passed. That spec asserts the chip is driven by the stream (reconnecting, then cleared, then terminal).
- **Console.** No console errors from the diff. The only errors were the expected signed-out `401` on `/api/auth/me` and a `404` on `/schedule` for a pipeline with no schedule. Both happen before this change too.
- **Breakpoint sweep:** not run. There is no layout or markup change in this diff.
- **Cleanup.** I stopped the servers with `stop-servers.sh` (`STOPPED ports=7549,10456`). The throwaway user and pipeline stay in the lane-private DB `helio_hel2117`.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- `httpClient.ts:44-50`: the `/* eslint-enable no-restricted-syntax */` sits inside the `if` body rather than right after the condition. It works, but moving it to just after the closing `)` of the condition would read more cleanly.
- `.github/workflows/ci.yml` is 1010 lines and grew by 3. It is a workflow config, so the source-file split rule arguably does not apply. The owner may want to confirm that reading.

### Follow-up candidates (not filed)
1. **Close the direct-env bypass.** The `no-restricted-imports` entry stops new modules importing `API_BASE_URL`, but nothing stops a module reading `import.meta.env.VITE_API_BASE_URL` directly, which would skip the strip. A `no-restricted-syntax` selector on `MemberExpression[property.name='VITE_API_BASE_URL']` (allowed only in `config/env.ts`) would close it.
2. **Leading-interpolation gap.** The guard does not see `${x}/api/...` URLs, because the first quasi is empty. Design Risk 0 accepted this, and a fresh grep shows no such site today. A separate selector for a template whose later quasi starts with `/api` would cover it if this ever becomes a concern.
3. **Owner prod check after release (already in the plan).** In the network tab, confirm `run-events` and `runs/latest` go to the Cloud Run origin, are credentialed, and return `text/event-stream` with the CORS headers.
4. **Narrow `httpClient` exemption.** The guard exempts any member call on `httpClient`, not just the HTTP verbs. That is harmless today, but `callee.property.name` could be restricted to `get|post|put|patch|delete|request` if a non-request `httpClient` method ever takes a URL-like string.
