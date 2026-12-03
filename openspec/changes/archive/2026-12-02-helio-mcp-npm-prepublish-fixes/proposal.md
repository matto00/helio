## Why

HEL-1561 made helio-mcp publishable, but the package page and first-run experience still assume a local developer:
the licence fields are wrong, README links break on npmjs.com, the PAT and connection-error guidance point at
localhost, and two release guards (tag filter, tarball contents) can pass on input they do not model. All of it must
be right before the owner pushes the first `helio-mcp-v*` tag.

## What Changes

- `license` becomes `GPL-3.0-only` in `helio-mcp/package.json` and the root `package.json` (owner ruling).
- `helio-mcp/package.json` `description` states what the server does (dashboards, pipelines, sources, Outputs),
  no longer "read + workspace context".
- README "Creating a PAT" leads with the web app's Settings page, "Personal access tokens" section; the localhost
  curl commands stay, labelled for local development. README does not grow in line count.
- Every README link that leaves `helio-mcp/` is an absolute `https://github.com/matto00/helio/blob/main/...` URL.
- The network-failure error names the configured URL and suggests checking `HELIO_API_BASE_URL` and the network,
  and (only for a local backend) that it is running.
- The tag-namespace check rejects a bracket expression starting with `^` or `!` instead of treating it as negation.
- The tarball check deletes `helio-mcp/dist/` before building, and fails if a packed `dist/*.js` has no source.
- Cheap tests for each: licence fields, description, README links, the bracket pattern, the stale-dist check.

## Capabilities

### New Capabilities

### Modified Capabilities

- `helio-mcp-npm-distribution`: tarball check builds from a clean `dist/`; tag check fails closed on undefined
  bracket syntax; new requirements for package metadata, the package page and the connection-failure message.

## Impact

`helio-mcp/package.json`, `helio-mcp/README.md`, `helio-mcp/src/httpAttempt.ts` (+ its test),
`scripts/check-helio-mcp-pack.mjs`, `scripts/check-workflow-tag-namespaces.mjs` and their selftests, root
`package.json` licence field. No backend, frontend, workflow or deploy change.

## Non-goals

- No `npm publish`, tag, npm token or repository secret.
- No change to either LICENSE file's text, no MCP deploy, no change to the publish workflow.
- No split of the already over-limit README beyond not growing it.
