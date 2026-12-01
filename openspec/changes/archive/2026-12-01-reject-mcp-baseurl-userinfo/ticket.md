# HEL-1917: helio-mcp: reject a HELIO_API_BASE_URL containing userinfo at config load

## Description

HEL-1904 masks any username and password in `HELIO_API_BASE_URL` wherever helio-mcp prints it. But such a URL can never work: Node 22's `fetch` refuses any URL that carries userinfo. Rejecting it at config load, next to HEL-1161's base URL validation, would fail fast with a clear message instead of failing on the first request.

**Needs an owner ruling:** this changes startup behaviour. A config that used to start, and then failed on every request, would now refuse to start.

Owner ruling (2026-12-01, relayed by the driver as a comment on the ticket): REJECT a `HELIO_API_BASE_URL` containing userinfo at config load with a clear error; HEL-1904's masking stays as a second layer (do not remove it).

## Acceptance criteria

* If ruled in: config load refuses a base URL with userinfo, and the message does not echo the userinfo. Tests go red on main.
* The masking from HEL-1904 stays as defence in depth.

Driver-stated detail (claims; premise check recorded at /home/matt/Development/helio/.concertino/runs/HEL-1917/evidence/premise-validation.md. Correction found at the design gate: the empty-userinfo forms `https://@host` / `https://:@host` WORK today, because request URLs are re-serialized through `new URL` without the `@`; they are refused anyway by deliberate choice, see design.md Decision 1a):
* Covers a non-empty username, a non-empty password, and a bare/empty userinfo `@` (`https://@host`, `https://:@host`).
* Tests cover: user only, user:password, empty-userinfo `@`, an encoded `%40` in the password, both entry points (stdio `loadConfig` and HTTP `loadHttpConfig`), and that the thrown message contains neither the username nor the password (mutation: echo the raw value → red).
* Red first: a test showing a userinfo URL is accepted on main, committed as .txt.
* Update the helio-mcp README's config section (touch only the config section; HEL-1912 is editing the README timeout section).
* Add no occurrence of the word "credential" under helio-mcp/src (backend `CredentialSurfaceEnumerationSpec` greps it).
* Do not touch helio-mcp/src/httpClient.ts (HEL-1912 in flight).

## Agent notes

* HEL-1904 helpers: `maskUrlUserinfo` / `scrubUrlUserinfo` in `helio-mcp/src/requestUrl.ts`; HEL-1161 validation in `helio-mcp/src/config.ts`.
