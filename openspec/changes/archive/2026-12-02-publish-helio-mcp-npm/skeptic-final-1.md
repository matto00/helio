## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: 50bc9d305e0a2c293775cbe8ff57f8d4aaf625e5. Base resolved live with `resolve-review-base.sh` (main/origin):
2edeb977fbf5cfaa5ddf4a7882cdc37fd1bdf627. Two commits: 97e5c0294 and 50bc9d305.

### What I verified (with evidence)

- **Spawn-cwd guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/publish-helio-mcp-npm/HEL-1561`.
- **Diff read in full:** I read every non-LICENSE code, workflow, script and doc hunk in `git diff 2edeb977f...HEAD`.
- **Gates, run fresh by me** (after `cd frontend && nice -n 19 npm ci`, which exited 0):
  - `nice -n 19 npx jest --maxWorkers=3 helio-mcp`: 119 suites and 1170 tests passed.
  - Each of these exited 0: `check:helio-mcp-pack:selftest`, `check:helio-mcp-pack`,
    `check:workflow-tag-namespaces:selftest`, `check:workflow-tag-namespaces`, `check:helio-mcp-types`, `lint` and
    `format:check`.
- **AC1 (npx with only HELIO_PAT, outside the clone, tools/list).** This is my own reproduction, not the executor's
  evidence. Steps:
  - I ran `npm pack` into `.concertino/scratch/HEL-1561/skeptic-final/pack/` and moved the worktree's
    `helio-mcp/dist` away. `ls` then said "No such file or directory".
  - From an empty scratch dir with a private npm cache and `env -i`, I set only PATH, HOME and HELIO_PAT, plus
    `NODE_OPTIONS=--import=stub.mjs`. The stub replaces the global `fetch` with a recorder that refuses every request.
  - I ran `npx -y --package=<tgz> helio-mcp` and drove `initialize` and `tools/list` over stdio.
  - Result: `tools=80`, with stderr `helio-mcp: targeting https://api.helioapp.dev` and `ready (stdio)`. Zero
    requests were recorded.
  - The executed entry was `skeptic-final/cache/_npx/244f7dc932070186/node_modules/helio-mcp/dist/index.js`, which
    is under the npx cache.
  - To show that the stub really intercepts requests, I also issued a `tools/call list_dashboards`. The recorder
    logged `https://api.helioapp.dev/api/dashboards?...` and refused it, so nothing left the machine. This also
    confirms that requests go to the production default.
  - A registry `npx -y helio-mcp` cannot be exercised before the package is published. `--package=<tgz>` installs the
    same tarball and runs the same bin symlink.
- **Symlink entry guard (D11):** I reproduced the root cause independently in scratch. A module run through a symlink
  printed `old=false new=true` for the old `file://${argv[1]}` guard against `realpathSync` + `pathToFileURL`. The red
  run in `evidence/red-run.txt` shows binSymlinkLaunch failing on the old guard. `isDirectInvocation` is used by both
  `src/index.ts` and `src/http.ts`.
- **AC2 (tarball contents):** `tar tzf` of my packed tarball lists 104 entries. The only entries outside
  `package/dist/*.js` are `LICENSE`, `package.json` and `README.md`. The `files` allow-list fails closed. The test-only
  `contextBudgetFixture*` files are excluded from the build, and the pack check also rejects `Fixture` paths. The pack
  check runs in ci.yml and in the publish workflow. `dist/index.js` starts with `#!/usr/bin/env node`.
- **AC3 (localhost override):** In the same npx run with `HELIO_API_BASE_URL=http://localhost:8080`, stderr said
  `targeting http://localhost:8080`, with 80 tools and zero requests. The `config.test.ts` guard covers the override.
- **Local spawn sites audited:**
  - These pass `HELIO_API_BASE_URL` to the child explicitly: `scripts/verify.ts:61`, `scripts/isolatedRun.ts:307`,
    `e2e/sleeper-rebuild.ts:187`, `e2e/connector-authoring.ts:206` and `scripts/landing-captures/lib/mcp.mjs:23`.
  - The hosted HTTP mode (`httpConfig.ts:80`) still requires the variable, and `infra/deploy-mcp.sh` sets it.
  - So no in-repo caller silently flips to production.
- **Prod fetch guard:** `blockProdFetch.ts` is wired through the root jest `setupFiles`. `prodFetchGuard.test.ts`
  covers string, URL and Request inputs and a case-insensitive host.
- **AC4 (docs):** All three docs now show the `command: npx`, `args: ["-y","helio-mcp"]`, `env: {HELIO_PAT}` config:
  `helio-mcp/README.md:84-95`, `docs/agent-native.md:243-249` and `docs/helio-mcp-npm.md`. The landing-page snippet
  is out of scope under the owner ruling recorded in `ticket.md` (it is outside the repo). The README is still 564
  lines and `agent-native.md` still 418, the same as the base (C3).
- **AC5 (publish documented, versioning stated):**
  - `.github/workflows/publish-helio-mcp.yml` runs only on `helio-mcp-v*` tags.
  - Before publishing it checks that the tag version equals `package.json`'s version and that the tagged commit is
    reachable from `origin/main`. It then runs typecheck, the helio-mcp jest suite and the pack checks.
  - It publishes with `--provenance`, sends prerelease versions to the `next` dist-tag, and scopes `NODE_AUTH_TOKEN`
    to the publish step.
  - Tag namespaces: I listed every workflow's `on:` block. Only cd-backend and cd-frontend use `tags: ["v*"]`, and an
    anchored `v*` cannot match `helio-mcp-v...`. No other workflow has a push trigger without a filter.
  - `docs/deployment.md` "Publishing helio-mcp to npm" describes NPM_TOKEN, the version bump, the tag push and the
    independent semver.
- **Hard limits honored by me:** no publish, tag, secret or token access. The only HTTP traffic was npm registry
  downloads of the dependencies. Nothing went to api.helioapp.dev or mcp.helioapp.dev, because the stub refused it.
- **Worktree state:** I moved `helio-mcp/dist` (gitignored) back. `git status --short` shows only the pre-existing
  untracked `evaluation-2.md`.

### Verdict: CONFIRM

### Non-blocking notes

- `helio-mcp/README.md` "Creating a PAT" (lines 25-37) is still localhost-only curl. This README is what npmjs.com
  renders for the package. Consider pointing it at Settings → API tokens in the app, which exists
  (`frontend/src/features/settings/ui/ApiTokensSection.tsx`). It could swap lines one-for-one without breaking C3.
- When the stub refuses a production request, the error text says "Could not reach the Helio backend at
  https://api.helioapp.dev. Is it running?". That wording was written for local backends and reads oddly for
  production users.
- The `package.json` `description` still says "(read + workspace context)", which undersells the 80-tool catalog.
- The PR body should restate the owner calls:
  - confirm the `https://api.helioapp.dev` origin;
  - choose the GPL SPDX id, since it is currently `SEE LICENSE IN LICENSE`;
  - note that any local MCP client config running `dist/index.js` without `HELIO_API_BASE_URL` will target
    production after a rebuild.
- The comment in `jest.config.cjs` ("every collected test is a helio-mcp test") is not quite true: `scripts/lib/*`
  tests are collected too. The guard is harmless for them.
- The owner rulings arrived relayed through the driver. I could not read the ticket comments directly. Every ruling
  is consistent with the ticket text and the in-repo note, and the PR asks the owner to confirm the URL.
- Process note: by mistake I sent one gate's stdout to `/tmp/x` for a moment. I deleted it immediately. It held only
  npm-run output, with no secrets.
