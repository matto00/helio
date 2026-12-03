## Standing Constraints

- [C1] Red first: commit the failing run (as .txt) before implementation code; every guard/check gets a mutation that turns it red.
- [C2] Never run `npm publish`, push a tag, create/read an npm token or secret, or send any request (dummy or real PAT) to the production API.
- [C3] `helio-mcp/README.md` and `docs/agent-native.md` must not grow in line count; new files stay under ~400 lines.
- [C4] Never read or print any .env file; scratch output only in the main checkout's .concertino/scratch/HEL-1561/.

### Backend (helio-mcp package)

- [x] 1.1 Change `DEFAULT_BASE_URL` to `https://api.helioapp.dev` (exported constant) and update the config doc comment
- [x] 1.2 Audit every spawn of the stdio server (scripts/, e2e/, tests) and set `HELIO_API_BASE_URL` explicitly where it relied on the default (audit: every spawn already passes it explicitly; no change needed)
- [x] 1.3 Make `helio-mcp/package.json` publishable per design D1 (no private, files allow-list, license, repository, publishConfig, prepack)
- [x] 1.4 Make the `src/index.ts` and `src/http.ts` direct-invocation guards symlink-safe (D11) via the shared `isDirectInvocation`
- [x] 1.5 Copy the root `LICENSE` verbatim to `helio-mcp/LICENSE`

### CI / release

- [x] 2.1 Add `scripts/check-helio-mcp-pack.mjs` + selftest and root `check:helio-mcp-pack[:selftest]` scripts
- [x] 2.2 Add `.github/workflows/publish-helio-mcp.yml` (tag `helio-mcp-v*`, root+helio-mcp npm ci, version match, main reachability, provenance, NPM_TOKEN)
- [x] 2.3 Add `scripts/check-workflow-tag-namespaces.mjs` + selftest (incl. bare `on: push` and `tags-ignore`-only mutations) and root `check:*` scripts
- [x] 2.4 Wire both checks and selftests into ci.yml's lint job

### Docs

- [x] 3.1 helio-mcp/README.md: npx client config, env-var table (default + every stdio env var), no net growth
- [x] 3.2 docs/agent-native.md: npx client config, no net growth
- [x] 3.3 New docs/helio-mcp-npm.md: npx config, hosted connector alternative, env vars, versioning
- [x] 3.4 docs/deployment.md: publish procedure (NPM_TOKEN, version bump, tag push, provenance)

### Tests

- [x] 4.1 config.test.ts: unset/blank override resolves to the prod default; override still wins (red before 1.1)
- [x] 4.2 Jest setup guard failing any helio-mcp test fetch to api.helioapp.dev, with a mutation proving it fires
- [x] 4.3 LICENSE byte-identity test against the root LICENSE
- [x] 4.4 Evidence: `npm pack --dry-run` listing + a negative check, committed as .txt under evidence/
- [x] 4.5 Test launching the built entry through a symlink answers initialize/tools/list (red on the current guard); plus `isDirectInvocation` unit tests
- [x] 4.6 Evidence: npx-from-tarball run outside the repo under lane scratch (stubbed fetch, worktree dist removed, executed real path recorded), default and localhost override
