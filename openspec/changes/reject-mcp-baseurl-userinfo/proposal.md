## Why

A `HELIO_API_BASE_URL` carrying userinfo (`https://user:pw@host`) can never work: Node's `fetch` refuses any URL with userinfo, so today helio-mcp starts and then fails on every request. HEL-1904 only masks the userinfo where it is printed. The owner ruled (2026-12-01) that config load should refuse such a value outright, with a clear message, keeping HEL-1904's masking as a second layer.

## What Changes

- **BREAKING (startup):** the shared base-URL rule used by both the stdio (`loadConfig`) and HTTP (`loadHttpConfig`) entry points rejects a `HELIO_API_BASE_URL` whose authority carries userinfo: a non-empty username, a non-empty password, or an empty userinfo (`https://@host`, `https://:@host`). A config with a non-empty userinfo used to start and then fail every request; it now refuses to start. **A config with an empty userinfo (`https://@host`, `https://:@host`) works today (request URLs are re-serialized without the `@`) and now also refuses to start** — a deliberate choice (design.md Decision 1a).
- The error message names `HELIO_API_BASE_URL` and the offending part ("userinfo") only; it never echoes the value, the username or the password.
- HEL-1904's masking of userinfo in log lines and errors stays unchanged (defence in depth).
- The HEL-1904 startup-line test is adapted: a userinfo base URL now makes startup exit non-zero, and stderr still carries none of the userinfo.
- helio-mcp README configuration section documents the rule.

## Capabilities

### New Capabilities

(none)

### Modified Capabilities

- `mcp-request-path-safety`: the "API base URL is validated at configuration load" requirement adds userinfo to the rejected forms; the "userinfo never appears in output" requirement's startup scenario becomes a refusal that does not echo the userinfo.

## Impact

- `helio-mcp/src/config.ts` (`validateApiBaseUrl`), its tests (`config.test.ts`, `httpConfig.test.ts`), `userinfoStartupLine.test.ts`, `helio-mcp/README.md` (configuration section only).
- No backend, frontend, schema or migration change. No change to `httpClient.ts` or `requestUrl.ts`.
