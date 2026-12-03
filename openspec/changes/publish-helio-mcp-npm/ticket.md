# HEL-1561: Publish helio-mcp to npm so free-tier users can run `npx helio-mcp`

## Description

The planned helioapp.dev landing page pitches the Free tier as "your agent, Helio's API": a user mints a personal
access token and connects Claude Code or any MCP client to Helio. Today that only works for someone with a clone of
this repo:

- `helio-mcp/package.json` is `"private": true`, so it cannot be published.
- The documented client config runs `node /absolute/path/to/helio-mcp/dist/index.js` from a locally built,
  gitignored `dist/`.
- `HELIO_API_BASE_URL` falls back to a local default (`helio-mcp/src/config.ts`), so an outside user has to know the
  production backend URL.

Make helio-mcp installable and runnable by anyone with a Helio account:

- Publish it to npm under a name we control (`helio-mcp` if available, otherwise a scoped name). Ship only the built
  `dist/`, README and license.
- Set the default base URL to production, so the minimal config is just `HELIO_PAT`. `HELIO_API_BASE_URL` still
  overrides it for local development.
- Add a release path: build, verify and publish on a tag, or a documented manual step consistent with
  `docs/deployment.md`.
- Update the helio-mcp README and `docs/agent-native.md` with the `npx` config.

Related hardening (HEL-1161, HEL-1160, HEL-1163) has already merged.

## Acceptance criteria

- [ ] `npx -y <package>` with only `HELIO_PAT` set, from a machine without a clone of this repo, starts the server
      against production and a tools/list call returns the tool catalog.
- [ ] The published tarball contains `dist/`, README and license only: no `src/`, tests, scripts or `.env` files
      (checked with `npm pack --dry-run`).
- [ ] With `HELIO_API_BASE_URL=http://localhost:8080` it targets the local backend (existing local workflow unchanged).
- [ ] The README and `docs/agent-native.md` show the `npx` client config. The landing page's config snippet uses the
      real package name and env var names.
- [ ] The publish step is documented or automated, and versioning is stated.

## Owner rulings (comment on the ticket, 2026-12-02, relayed by the driver; verify)

- Default production base URL: `https://api.helioapp.dev` (the backend API). `https://mcp.helioapp.dev/mcp` is the
  hosted remote MCP connector (OAuth) and is documented as the no-install alternative, never the default base URL.
- Package name: unscoped `helio-mcp` (`npm view helio-mcp` returned E404 on 2026-12-02).
- Publish path: tag-driven CI publish with an `NPM_TOKEN` repository secret the owner adds; a tag namespace that
  cannot collide with the app's `v*` release tags (e.g. `helio-mcp-v*`); npm provenance if feasible.
- Hard limits: never `npm publish`, never create/read an npm token, never push a tag, never add/read secrets; no
  prod, release or MCP deploy.
- The landing-page snippet lives outside this repo (a claude.ai artifact): out of scope, noted in the PR.
