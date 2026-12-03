# helio-mcp on npm

helio-mcp is published to npm as the unscoped package **`helio-mcp`** (HEL-1561). Anyone with a Helio account can run it
without a clone of this repository.

## Quick start

1. In Helio, mint a Personal Access Token (it starts with `helio_pat_`).
2. Add this to your MCP client config (Claude Code, Claude Desktop, any stdio MCP client):

```json
{
  "mcpServers": {
    "helio": {
      "command": "npx",
      "args": ["-y", "helio-mcp"],
      "env": { "HELIO_PAT": "helio_pat_…" }
    }
  }
}
```

With only `HELIO_PAT` set the server talks to the production API, `https://api.helioapp.dev`. It prints
`helio-mcp: targeting https://api.helioapp.dev` on stderr at startup.

Node.js 20 or newer is required.

## Environment variables

| Variable                                 | Required | Default                    | Meaning                                                                     |
| ---------------------------------------- | -------- | -------------------------- | --------------------------------------------------------------------------- |
| `HELIO_PAT`                              | yes      | none                       | Your personal access token; the server refuses to start without it.         |
| `HELIO_API_BASE_URL`                     | no       | `https://api.helioapp.dev` | Backend base URL. Use `http://localhost:8080` for a local backend.          |
| `HELIO_API_TIMEOUT_SECONDS`              | no       | `30`                       | Per-request time limit, integer 1 to 300 (six long calls use at least 120). |
| `HELIO_MCP_READ_RESPONSE_CAP_CHARS`      | no       | `25000`                    | Longest text a bounded read tool returns, positive integer.                 |
| `WORKSPACE_CONTEXT_DEFAULT_BUDGET_BYTES` | no       | built-in budget            | Overrides the default size budget of the workspace context.                 |

`HELIO_API_BASE_URL` must be an absolute `http(s)` URL with no query, fragment or userinfo. The tool catalog and the
full behaviour of each variable are in [helio-mcp/README.md](../helio-mcp/README.md).

## Local backend

```json
"env": { "HELIO_PAT": "helio_pat_…", "HELIO_API_BASE_URL": "http://localhost:8080" }
```

## No install: the hosted connector

`https://mcp.helioapp.dev/mcp` is the hosted remote MCP connector (OAuth sign-in), for clients such as claude.ai
custom connectors. It is a separate deployment, not the API base URL, and is never what `HELIO_API_BASE_URL` should
point at.

## Versioning and releases

helio-mcp is versioned independently of the Helio app (semver, starting at `0.1.0`). A release bumps `version` in
`helio-mcp/package.json` through a normal PR; after it merges, the maintainer pushes the tag
`helio-mcp-v<version>` on the merge commit and `.github/workflows/publish-helio-mcp.yml` publishes it. The procedure
is in [deployment.md](deployment.md#publishing-helio-mcp-to-npm-hel-1561).
