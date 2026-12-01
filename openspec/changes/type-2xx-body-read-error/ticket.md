# HEL-1911: helio-mcp: type an error raised while reading a 2xx body (connection reset mid-body)

## Description

origin_kind: followup
origin_ticket: HEL-1163

HEL-1163 gave helio-mcp typed errors for empty and non-JSON 2xx bodies, and for our own timeout or cancel abort. One case is still untyped: an error raised while reading a 2xx body that is not our own abort, for example a connection reset mid-body. It escapes as a raw error with no status or URL. This predates HEL-1163.

## Acceptance criteria

- A mid-body read failure on a 2xx response becomes a typed helio-mcp error that names the status and the request path (never the base URL's userinfo).
- A red-first test with a server that resets the connection mid-body.

## Driver additions (HEL-1911 dispatch brief)

- Reuse the HEL-1163 error family in `helio-mcp/src/httpClient.ts`. HEL-1904 (c6dd7d03d) masks userinfo in `HelioApiError` url/message: the new error goes through the same masking; a test with a userinfo base URL proves no leak.
- Red-first with a local server that resets the connection mid-body AND one that closes early (graceful end before the declared length); mutation-proven.
- Our own timeout/cancel aborts keep their existing typed errors (regression tests).
- Run helio-mcp jest from the repo root. `CredentialSurfaceEnumerationSpec` (backend) greps `helio-mcp/src` for the word "credential": avoid it in new code/prose.
- Do not split httpClient.ts (HEL-1913 owns that). No MCP deploy.

## Agent notes

- File: `helio-mcp/src/httpClient.ts` (body read after the 2xx check).
