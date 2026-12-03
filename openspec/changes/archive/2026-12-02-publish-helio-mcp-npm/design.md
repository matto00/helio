## Context

- `helio-mcp/package.json`: `private: true`, `version 0.1.0`, `bin.helio-mcp = dist/index.js` (src/index.ts already has
  a `#!/usr/bin/env node` shebang), `engines.node >=20`, no `files`/`license`/`repository`.
- `helio-mcp/src/config.ts`: `DEFAULT_BASE_URL = "http://localhost:8080"`, used only by `loadConfig` (stdio).
  `src/httpConfig.ts` (hosted connector) *requires* `HELIO_API_BASE_URL` and is unaffected.
- `helio-mcp/tsconfig.build.json` compiles `src/**/*.ts` minus tests/`src/testing/**`/golden into `dist/` (gitignored).
- Callers that default to localhost themselves: `scripts/verify.ts:44` (passes it to the child explicitly),
  `e2e/sleeper-rebuild.ts:179`, `e2e/connector-authoring.ts:195`, `e2e/oauthConnector.ts`, `e2e/connectMcpBrowser.ts`.
  Tests asserting the localhost default: `src/config.test.ts:80,84`. Every spawn of `dist/index.js` / `src/index.ts`
  (scripts, e2e, tests, `scripts/verifyIsolated.ts`) must be audited for a missing `HELIO_API_BASE_URL`.
- Root `LICENSE` is GPLv3 and the root README's "## License" section points at it; helio-mcp has none. Root
  `package.json` says `"license": "ISC"` (npm default, pre-existing inconsistency).
- Workflows: `cd-backend.yml` and `cd-frontend.yml` trigger on `tags: ["v*"]`; `ci.yml` on branch push/PR only.
  CI checks follow the `scripts/check-*.mjs` + `*.selftest.mjs` + root `check:*` npm script pattern
  (e.g. `check:cloud-run-cpu`), run in ci.yml's lint job.
- Owner rulings: package `helio-mcp` (unscoped, unclaimed 2026-12-02), default `https://api.helioapp.dev`
  (`mcp.helioapp.dev` is the hosted OAuth connector, not the API), tag-driven publish via an `NPM_TOKEN` secret.

## Goals / Non-Goals

**Goals:** a publishable package whose tarball is provably minimal; `npx -y helio-mcp` with only `HELIO_PAT` targets
production; local workflow unchanged with the override; nothing in-repo silently hits prod; an automated, collision-free
tag publish; docs.

**Non-Goals:** actually publishing, tagging or creating secrets; the landing-page snippet; HTTP-mode changes.

## Decisions

**D1 package.json.** Remove `private`. `files: ["dist", "!dist/**/*.map", "!dist/**/*.tsbuildinfo"]` (npm always adds
`package.json`, `README.md`, `LICENSE`). Add `license`, `repository` (`git+https://github.com/matto00/helio.git`,
`directory: "helio-mcp"`, required for provenance), `homepage`, `bugs`, `keywords`,
`publishConfig: {access: "public"}` (provenance is set in ONE place only, the workflow's `--provenance` flag),
`prepack: "npm run build"` so a pack always ships a fresh
`dist/`. Exact `files` exclusions follow what `tsc` actually emits (executor inspects a real build). Alternative
`.npmignore` rejected: an allow-list fails closed, a deny-list fails open.

**D2 License.** Copy the root `LICENSE` verbatim to `helio-mcp/LICENSE`; `"license": "SEE LICENSE IN LICENSE"`. This
carries the repo's existing license without choosing an SPDX variant (GPL-3.0-only vs -or-later is the owner's call,
raised in the PR). A test asserts the two files are byte-identical, so they cannot drift.

**D3 Default URL.** `DEFAULT_BASE_URL = "https://api.helioapp.dev"`, exported as a named constant; doc comment updated.
Blank/whitespace `HELIO_API_BASE_URL` still means unset. The existing startup line (`helio-mcp: targeting <url>`) is
the observable proof.

**D4 Prod guard.** A jest setup file for helio-mcp tests (wired through the root `jest.config.cjs`, which already runs
`helio-mcp/src/**` tests) wraps `globalThis.fetch` so any request whose host is `api.helioapp.dev` throws an error
naming the host, failing the test. Mutation: a throwaway test fetching the default must go red with the guard and is
not committed as passing. Scripts/e2e that spawn the server set `HELIO_API_BASE_URL` explicitly (most already
default their own localhost); any spawn site that relied on the server's default is fixed.

**D5 Tarball check.** `scripts/check-helio-mcp-pack.mjs` runs `npm pack --dry-run --json` in `helio-mcp/` and fails
unless every path matches the allow-list (`package.json`, `README.md`, `LICENSE`, `dist/**/*.js`, `dist/**/*.d.ts` if
emitted) and the required set (`dist/index.js`, `README.md`, `LICENSE`) is present; it rejects `*.test.*`, `src/`,
`scripts/`, `e2e/`, `.env*`, `__golden__`, `testing/`. Pure classifier exported for `check-helio-mcp-pack.selftest.mjs`,
which feeds a list containing `src/config.ts`, `.env`, `dist/config.test.js` and expects each to be rejected. Root
scripts `check:helio-mcp-pack[:selftest]`, run in ci.yml's lint job after `npm --prefix helio-mcp ci`.

**D6 Publish workflow.** `.github/workflows/publish-helio-mcp.yml`: `on: push: tags: ["helio-mcp-v*"]` only;
`permissions: {contents: read, id-token: write}`; steps: checkout (full history), setup-node 22 with
`registry-url: https://registry.npmjs.org`, root `npm ci` (helio-mcp tests run under the root jest/ts-jest config and
the checks are root npm scripts) and `npm --prefix helio-mcp ci`, assert tag version == package.json version, assert the
tagged commit is reachable from `origin/main` (an unmerged branch commit never publishes), typecheck, helio-mcp tests,
`check:helio-mcp-pack`, `npm publish --provenance --access public` in `helio-mcp/` with
`NODE_AUTH_TOKEN: ${{ secrets.NPM_TOKEN }}`. A concurrency group prevents double publishes.

**D7 Tag namespace proof.** `scripts/check-workflow-tag-namespaces.mjs` (+ selftest) parses every
`.github/workflows/*.yml` with the same YAML approach existing `check-*.mjs` scripts use, implements GitHub's
filter-pattern matching for the tag globs, and asserts: the publish workflow matches `helio-mcp-v0.1.0` and not
`v0.10.0`/`v1.0.0`; no other workflow's tag filter matches `helio-mcp-v0.1.0`; the publish workflow has no
branch/PR/dispatch trigger. A `push` trigger with no `branches`/`tags`/`branches-ignore`/`tags-ignore` filter (incl.
bare `on: push` / `on: [push]`) fires on every tag and counts as matching; a `tags-ignore`-only filter counts as
matching unless one of its patterns excludes `helio-mcp-v0.1.0`; a `branches`-only filter matches no tag. Selftest
mutations, each must fail: publish filter `*`; CD filter `*`; `ci.yml` with bare `on: push`; a workflow with
`tags-ignore: ["v*"]` only.

**D8 Versioning.** helio-mcp versions independently of the app (semver, starting at the current `0.1.0`). Release:
bump `helio-mcp/package.json` in a PR; after merge the owner pushes `helio-mcp-v<version>` on the merge commit; the
workflow refuses a mismatch. Stated in `docs/deployment.md` and the README.

**D9 Docs without growth.** `helio-mcp/README.md` (564 lines) and `docs/agent-native.md` (418) are already over the
~400-line limit and must not grow: replace the `node /absolute/path/...` client config with the `npx` config
(`command: npx`, `args: ["-y", "helio-mcp"]`, `env: {HELIO_PAT}`), keep a short local-dev variant with the override,
update the env-var table's default, and list every stdio env var a published user may set (`HELIO_PAT`,
`HELIO_API_BASE_URL`, `HELIO_API_TIMEOUT_SECONDS`, `HELIO_MCP_READ_RESPONSE_CAP_CHARS`, plus any other `loadConfig`/
stdio reader found by grep). Overflow moves to a new short `docs/helio-mcp-npm.md` (npx config, hosted connector
`https://mcp.helioapp.dev/mcp` as the no-install alternative, env vars). `docs/deployment.md` gains the publish
procedure (owner adds `NPM_TOKEN`, bumps version, pushes the tag).

**D10 AC proof without prod.** `npm pack` into the lane scratch dir; in a fresh dir under the lane scratch path
(`<main checkout>/.concertino/scratch/HEL-1561/npx-proof/`, never `/tmp`), with the worktree's `helio-mcp/dist`
removed first, run
`npx -y <abs>/helio-mcp-0.1.0.tgz` with only `HELIO_PAT=helio_pat_dummy…` and `NODE_OPTIONS=--import=<stub>` where the
stub replaces `fetch` with a recorder that refuses every request (no network to any API host); drive `initialize` +
`tools/list` over stdio; record the targeting line, recorded request URLs and tool count. Repeat with
`HELIO_API_BASE_URL=http://localhost:8080`. Independence from the clone is proven by recording the real path of the
`dist/index.js` npx executed (under the npx cache, not the worktree) and that the worktree has no `helio-mcp/dist`.
Transcripts are committed as `.txt` under this change's `evidence/`.

**D11 Symlink-safe entry guard.** `src/index.ts:67` runs `main()` only when `import.meta.url === \`file://${argv[1]}\``.
npx launches through `node_modules/.bin/helio-mcp -> ../helio-mcp/dist/index.js`; Node reports the main module's
real path in `import.meta.url` while `argv[1]` keeps the symlink, so the guard is false and `npx -y helio-mcp` exits 0
silently (reproduced by the design skeptic). Fix: compare against `pathToFileURL(realpathSync(argv[1])).href`, guarded
for a missing/unresolvable `argv[1]` (also fixes paths with spaces). Importing without running (used by `server.ts`
and the verify harness) is unchanged; `http.ts:30` gets the same treatment if it shares the shape. Red-first test:
launch the built entry through a symlink and assert `initialize`/`tools/list` answer; red on the current guard.

## Risks / Trade-offs

- Changing the default makes an unconfigured local run hit prod with whatever PAT it has; mitigated by D4, by docs,
  and by the startup line naming the target.
- `npx` from the tarball still downloads dependencies from the npm registry (not the Helio API); acceptable.
- Provenance needs a public repo (`gh repo view`: PUBLIC) and `repository` to match; if it fails, the owner drops the
  one `--provenance` flag in the workflow; documented.
- `https://api.helioapp.dev` is not confirmable from the tree (the prod API origin is a secret); the PR asks the owner
  to confirm it before the first tag.

## Planner Notes

- Self-approved: `SEE LICENSE IN LICENSE` rather than escalating (no new license is invented); hosted HTTP mode left
  requiring its explicit variable; `prepack` build.
- The `api.helioapp.dev` value is an owner ruling; in-repo corroboration is `notes/mobile-pwa-handoff.md:107`.
