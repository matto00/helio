## Why

helio-mcp can only be run from a clone of this repo: the package is `private`, the documented client config points
at a locally built `dist/`, and the default base URL is `http://localhost:8080`. The Free-tier pitch ("mint a PAT,
connect your agent") needs `npx -y helio-mcp` with only `HELIO_PAT` set to work against production.

## What Changes

- `helio-mcp/package.json` becomes publishable: no `private`, `files` limited to the built `dist/` (runtime files
  only) plus README and LICENSE, `repository`, `license`, `publishConfig`, a `prepack` build, a stated version policy.
- `helio-mcp/LICENSE`: a verbatim copy of the repo's root GPLv3 `LICENSE` (no new license is chosen).
- The stdio default base URL becomes `https://api.helioapp.dev`. `HELIO_API_BASE_URL` still overrides it. Every
  in-repo caller that relied on the localhost default (verify scripts, e2e scripts, tests, docs) sets it explicitly,
  and a test guard makes any helio-mcp test that reaches the production host fail.
- A new GitHub workflow publishes on `helio-mcp-v*` tags (version must equal `package.json`), with npm provenance,
  using an owner-added `NPM_TOKEN` secret. A CI check proves its tag filter is disjoint from the `v*` app-release tags.
- A tarball-contents check (`npm pack --dry-run --json`) allows only `dist/` runtime files, README, LICENSE and
  `package.json`, run in CI and in the publish workflow.
- Docs: npx client config in `helio-mcp/README.md` and `docs/agent-native.md` (neither grows: both are already over
  ~400 lines), the publish procedure in `docs/deployment.md`.

## Capabilities

### New Capabilities

- `helio-mcp-npm-distribution`: the published npm package's contents, its production default base URL, and the
  tag-driven publish path.

### Modified Capabilities

## Non-goals

- Publishing (no `npm publish`, no tag push, no secret creation): the owner does that once this merges.
- The landing-page snippet (a claude.ai artifact outside this repo).
- Changing the hosted HTTP connector (`src/http.ts` keeps requiring `HELIO_API_BASE_URL` explicitly).
- Fixing the root `package.json`'s npm-default `"license": "ISC"` (pre-existing inconsistency, noted in the PR).
