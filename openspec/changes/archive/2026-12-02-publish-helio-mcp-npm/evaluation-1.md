## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed commit: 97e5c02940127db3fd4a97e1fe5c3cc31732f699. Diff base, resolved live: 2edeb977fbf5cfaa5ddf4a7882cdc37fd1bdf627.

### Phase 1: Spec Review — PASS
Issues: none blocking.

- AC1 (npx with only HELIO_PAT, from outside a clone, reaches production, tools/list works): proven without contacting
  production, in evidence/npx-proof.txt. The run used a fetch stub that refuses every request, recorded no requests,
  printed `targeting https://api.helioapp.dev`, and returned 80 tools. The executed entry was under the npx cache, and
  the worktree had no `helio-mcp/dist`. The proof used `npx -y --package=<tgz> helio-mcp` instead of `npx -y <tgz>`.
  I accept that: the bare tarball path is run as a shell command, while `--package` installs the same tarball and
  launches through `node_modules/.bin`. That is the same launch path a published `npx -y helio-mcp` takes, and it is
  the path the D11 guard fix exists for. The deviation is stated in the evidence file.
- AC2 (tarball contents): `npm run check:helio-mcp-pack` passes on my run, and my run of its selftest passes. The
  allow-list fails closed: only top-level `package.json`/`README.md`/`LICENSE` and `dist/**/*.js` are allowed, and
  paths containing test, golden, testing, src, scripts, e2e, `.env` or Fixture are refused. The two test fixtures
  that `tsc` used to compile into the tarball are now excluded in `tsconfig.build.json`.
- AC3 (localhost override): covered by the GUARD test in config.test.ts and by run B in npx-proof.txt.
- AC4 (docs): the README and agent-native.md show the npx config. The landing page is out of scope by owner ruling.
- AC5 (publish path and versioning): handled by the workflow, docs/deployment.md and docs/helio-mcp-npm.md.
- All tasks in tasks.md are marked `[x]` and match the diff. The 1.2 spawn audit holds: I re-checked every
  stdio spawn site (`helio-mcp/scripts/verify.ts:61`, `helio-mcp/e2e/sleeper-rebuild.ts:187`,
  `helio-mcp/e2e/connector-authoring.ts:205`, `scripts/landing-captures/lib/mcp.mjs:23`). Each one passes
  `HELIO_API_BASE_URL` explicitly. The http.js spawns use `loadHttpConfig`, which requires it.
- CONSTRAINTS C1 to C4 are honored:
  - C1: the red run is evidence/red-run.txt, folded into the single commit because the hook refuses a red commit.
    That fallback is allowed if the PR states it.
  - C2: no publish, no tag and no production request. The proof used a refusing stub, and every test child process
    uses `http://127.0.0.1:1`.
  - C3: line counts are unchanged. `helio-mcp/README.md` is 564 lines at both base and HEAD, `docs/agent-native.md`
    is 418 at both, and the new `docs/helio-mcp-npm.md` is 58.
  - C4: scratch lives under `.concertino/scratch/HEL-1561/`.
- Worktree state: `git status --short --ignored helio-mcp` shows only `helio-mcp/node_modules/`. There is no stray
  `dist` and nothing untracked, and the dist the executor moved now sits in the lane scratch dir. My own gate run
  rebuilt `dist`. I removed it again by its exact path, so I left the worktree as I found it.

### Phase 2: Code Review — FAIL
Gates, all run fresh in WORKTREE_PATH by me:

| Gate | Result |
| --- | --- |
| `npm run lint` | exit 0 |
| `npm run format:check` | exit 0 |
| `npm run check:helio-mcp-types` | exit 0 |
| `check:helio-mcp-pack` and its selftest | OK |
| `check:workflow-tag-namespaces` and its selftest | OK |
| Root jest (`nice -n 19 npx jest --maxWorkers=3`) | 119 suites and 1170 tests passed, including binSymlinkLaunch, config, prodFetchGuard, directInvocation and licenseFile |

Not run: the frontend jest suite and the frontend build, because no `frontend/**` file changed and the frontend jest
config does not load the new `setupFiles`. `sbt testFull` was not run because no `backend/**` file changed.

Independent mutations, run on scratch copies with no code edited:
- A copy of the workflows with the publish filter changed to `["*"]` makes `check:workflow-tag-namespaces` exit 1.
  It reports that the workflow fires on v0.10.0, v1.0.0 and v0.7.4.
- A copy with `cd-frontend.yml` changed to `["**"]` exits 1, reporting that it fires on helio-mcp-v0.1.0.

Glob semantics match GitHub's filter-pattern documentation:
- `*` does not match `/`, and `**` matches anything.
- `?` and `+` apply to the preceding character.
- `[]` is a character class.
- `!` negation is evaluated in order.
- `tags-ignore` fires unless a pattern excludes the tag.
- A filter with only `branches` matches no tag.
- An unfiltered push, or one with only `paths`, counts as firing. Paths filters are not evaluated for tag pushes,
  so this is correct.
- js-yaml (YAML 1.2) keeps `on` as a string key, and a parse that loses it throws, so the check fails closed.

Publish workflow:
- Version step: `${GITHUB_REF_NAME#helio-mcp-v}` is compared with `package.json`'s version. This is correct.
- Main-reachability step: after `fetch-depth: 0`, it runs `git fetch --no-tags origin main` and then
  `git merge-base --is-ancestor $GITHUB_SHA origin/main`. This is correct. For an annotated tag, `GITHUB_SHA` is the
  tagged commit.
- Both refusals run before `npm ci` and long before publish.
- Permissions are `contents: read` and `id-token: write`.
- A concurrency group is keyed on the ref, with no cancel-in-progress.
- `NODE_AUTH_TOKEN` is set only on the publish step.

The prod fetch guard is effective because `httpClient.ts:123` resolves the global `fetch` at call time, after
`setupFiles` has wrapped it. The mutation in evidence/mutations.txt is valid: it replaces the real fetch with a stub
that refuses everything, so a mutated run sends no request.

Issues:
1. `docs/helio-mcp-npm.md:58` links to `deployment.md#publishing-helio-mcp-to-npm`. The target heading is
   `## Publishing helio-mcp to npm (HEL-1561)` at `docs/deployment.md:324`, whose GitHub anchor is
   `#publishing-helio-mcp-to-npm-hel-1561`. The link is broken. This is mechanical and greppable.
2. `helio-mcp/README.md:78` reads "From a clone: `npm install && npm run build`, then `npm start` (or `npm run dev`)".
   The default is now production, so following that line runs a clone against `https://api.helioapp.dev`. It does so
   with whatever PAT the developer has, which is typically a local-backend PAT. design.md's Risks section names the
   docs as a mitigation for exactly this case, but the from-a-clone run instruction leaves out the override. The
   wiring note at `README.md:97-98` does include it.

### Phase 3: UI Review — N/A
No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` file changed. This is a helio-mcp, CI and
docs change.

### Overall: FAIL

### Change Requests
1. `docs/helio-mcp-npm.md:58`: change the link target to `deployment.md#publishing-helio-mcp-to-npm-hel-1561`. As an
   alternative, drop ` (HEL-1561)` from the heading at `docs/deployment.md:324` so the existing anchor resolves.
   Either way, the link must resolve.
2. `helio-mcp/README.md:78`: make the from-a-clone run line state the override, for example
   "From a clone: `npm install && npm run build`, then `HELIO_API_BASE_URL=http://localhost:8080 npm start` (or
   `npm run dev`); without it the server targets production." Do this without growing the file: it must stay at
   564 lines or fewer (C3).

### Non-blocking Suggestions
- The README's "Creating a PAT" section (`helio-mcp/README.md:23-38`) shows only `localhost:8080` curl commands. It
  becomes the npm package page, so a published user has no production path to a PAT there. `docs/helio-mcp-npm.md`
  says "In Helio, mint a Personal Access Token". Consider a one-line pointer to wherever PATs are minted in the
  production app.
- The config.test.ts red was a compile error, because `DEFAULT_BASE_URL` was not exported, rather than a failed
  assertion. The assertion is trivially red against the old value, so this is acceptable. A value-level red would
  be cleaner evidence.
- `npm publish` with a prerelease version (for example `0.2.0-beta.1`) would move the `latest` dist-tag. Consider
  refusing prerelease versions in the version step, or passing `--tag next` for them.
- The PR body should state the red-run fallback (red evidence folded into the single commit because the hook refused
  a red commit). It should also restate the owner calls: confirm `https://api.helioapp.dev` before the first tag, the
  GPL-3.0-only vs -or-later SPDX choice, and the root `package.json` `"license": "ISC"` inconsistency.
- `check-workflow-tag-namespaces.mjs:84-90` treats `push: {branches, paths}` as firing on tags. GitHub would not run
  such a workflow for a tag. This over-approximation fails closed, and no current workflow trips it.
