# HEL-1935: helio-mcp: also refuse an empty userinfo split by a tab or newline in HELIO_API_BASE_URL

## Description

Since HEL-1917, helio-mcp refuses to start when `HELIO_API_BASE_URL` contains userinfo. That includes an empty `@` before the host, such as `https://@host`. One form still gets through: an empty `@` with a tab or newline inside the scheme separator, for example `"https:/\t/@h"`, `"https:\t//@h"` or `"https:/\n/@h"`.

The URL parser removes ASCII tabs and newlines before parsing, but the raw `@` check does not, so it stops scanning too early. Nothing secret leaks: a real user name or password is still caught by the parsed check, and the empty form works at request time. But the README says "no userinfo, not even an empty `@`", and this form contradicts it.

## Acceptance criteria

* Before the raw-authority `@` check, `validateApiBaseUrl` removes every ASCII tab, line feed and carriage return (`[\t\n\r]`) from the raw value.
* `"https:/\t/@h"`, `"https:\t//@h"` and `"https:/\n/@h"` are refused at config load in both stdio (`loadConfig`) and HTTP (`loadHttpConfig`) mode, with the existing fixed message.
* Red first: the new tests fail on main before the fix, and the red run is committed as `.txt` (or kept as evidence if the pre-commit hook refuses it).
* The existing accepted forms still load, for example `https://h/a@b`.
* No new occurrence of the word "credential" under helio-mcp/src (backend `CredentialSurfaceEnumerationSpec` greps for it).

## Driver additions (2026-12-01)

* A mutation that removes the strip must turn the new tests red.
* Check whether any OTHER character the WHATWG URL parser strips or normalizes (leading/trailing C0 controls and spaces, backslash as slash for special schemes) also lets an empty `@` through; cover it with a test or prove it cannot.

## Agent notes

* Code: `rawAuthority` and `validateApiBaseUrl` in `helio-mcp/src/config.ts`. Tests: `helio-mcp/src/config.test.ts` and `helio-mcp/src/httpConfig.test.ts`.
* Origin: HEL-1917 evaluator and final-gate skeptic rounds 1-3 (non-blocking). Reports under `.concertino/runs/HEL-1917/evidence/`.
* helio-mcp jest runs from the repo root.
