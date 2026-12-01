## Context

See proposal.md (Why). `validateApiBaseUrl` in `helio-mcp/src/config.ts` is the single `HELIO_API_BASE_URL` rule, called by `loadConfig` (stdio, `index.ts`) and `loadHttpConfig` (HTTP, `httpConfig.ts`). It rejects non-http(s) schemes and query/fragment, and its messages name the offending part only. It returns `stripTrailingSlashes(raw)` — the RAW string, not a re-serialized URL — so anything left in the raw value reaches every request.

Probe (Node v22.23.2, WHATWG `URL`), recorded so the rule is grounded:

| raw | `username` | `password` |
| --- | --- | --- |
| `https://@host` | `""` | `""` (href `https://host/`) |
| `https://:@host` | `""` | `""` |
| `https://u@host` | `u` | `""` |
| `https://:p@host` | `""` | `p` |
| `https://u:p%40x@host` | `u` | `p%40x` |
| `https:///ops:pw@h.test` | `ops` | `pw` (special-scheme slashes are skipped) |
| `https://host/a@b` | `""` | `""` (the `@` is in the path) |

So `URL` alone cannot see an empty userinfo (`https://@host`, `https://:@host`). The raw value is what `validateApiBaseUrl` returns and stores, but every request URL is re-serialized by `buildRequestUrl` (`requestUrl.ts`) through `new URL`, which drops an empty userinfo — so, unlike the non-empty forms (which Node's `fetch` refuses: "Request cannot be constructed from a URL that includes credentials"), the empty forms WORK today (design-gate probe, skeptic-design-1.md).

## Goals / Non-Goals

Goals: refuse any userinfo (non-empty or empty) at config load in both modes, with a message that never contains the value, username or password.

Non-Goals: removing or changing HEL-1904's masking (`maskUrlUserinfo`/`scrubUrlUserinfo`, `httpClient.ts`); touching `httpClient.ts` (HEL-1912 in flight); changing `HELIO_MCP_PUBLIC_URL`/`HELIO_APP_URL` validation (`origin()` in httpConfig.ts already refuses a username there; not in scope).

## Decisions

1. **Detection = parsed fields OR an `@` in the raw authority.** Reject when `url.username !== ""`, or `url.password !== ""`, or the raw authority contains `@`. The raw authority is defined exactly as: take the trimmed raw value; drop everything up to and including its FIRST `:`; drop a leading run of `/` and `\` characters (WHATWG skips these for special schemes, including when there are none, e.g. `http:@h`, and for any scheme case, e.g. `HTTPS://@h`); keep everything up to (not including) the first `/`, `\`, `?` or `#`, or to the end. The raw check is what catches the empty-userinfo forms; the parsed check is kept as a belt-and-braces second condition (it alone covers the non-empty forms). Alternative considered: re-serialize from `URL` and return `url.href` without userinfo — rejected, the owner ruled refusal, not silent stripping, and silently dropping the userinfo would hide a misconfiguration.
1a. **Empty userinfo is refused deliberately, although it works today.** `https://@host` and `https://:@host` currently start and serve requests (Context). We refuse them anyway: the owner ruling is "reject a base URL containing userinfo" and an `@` in the authority is userinfo syntactically; a stray `@` before the host almost always means a secret was removed by hand or mangled, which is worth surfacing; and one rule ("no `@` before the host") is easier to state and test than "`@` allowed only when both parts are empty". This makes those two forms a breaking item, called out in proposal.md and the PR body. Alternative considered: parsed fields only (accept the empty forms) — rejected for the reasons above; it would also leave the stored `baseUrl` carrying an `@` that only re-serialization hides.
2. **Order:** the userinfo check runs after the scheme check and before the query/fragment check (so `ftp://u:p@h` still reports the scheme, preserving the existing HEL-1161 test, and an http(s) value with userinfo and a query reports userinfo first — either order is safe as neither echoes the value).
3. **Message:** `HELIO_API_BASE_URL must not contain userinfo (a user name or password before "@"), ${expected}.` — a fixed string; never interpolates the value, `url.username`, `url.password` or `url.host`. Must not contain the word "credential" (backend `CredentialSurfaceEnumerationSpec` greps helio-mcp/src).
4. **Startup-line test (HEL-1904) adapted, not deleted:** `userinfoStartupLine.test.ts`'s userinfo cases now assert a non-zero exit, a stderr line naming `HELIO_API_BASE_URL`, no `helio-mcp: targeting` line, and none of the existing forbidden needles on stderr. The no-userinfo case is unchanged. `index.ts`'s `maskUrlUserinfo` call on the targeting line stays (defence in depth; covered by `requestUrl.test.ts`). `userinfoRedaction.test.ts` builds clients directly (not via `loadConfig`) and stays as-is.

## Risks / Trade-offs

- [A deployment whose base URL carries non-empty userinfo stops starting] → intended per the owner ruling; such a deployment already failed every request. The message says what to remove.
- [A deployment using an empty userinfo (`https://@host`, `https://:@host`) — which works today — stops starting] → deliberate (Decision 1a), stated as breaking in proposal.md and the PR body; the fix is to delete the `@`.
- [Raw-authority parsing drifts from WHATWG for exotic inputs] → the parsed-field check still applies; tests pin the triple-slash and path-`@` cases.

## Migration Plan

None (no data, no migration). Rollback = revert the commit. No MCP deploy in this change (the owner runs it).
