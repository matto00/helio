## Why

HEL-1917 made helio-mcp refuse a `HELIO_API_BASE_URL` carrying userinfo, including an empty `@` (`https://@h`), which the parsed `URL` reports as empty fields and so is caught only by a raw-text scan of the authority. The WHATWG URL parser removes every ASCII tab, line feed and carriage return from the input before parsing, but the raw scan does not, so `"https:/\t/@h"`, `"https:\t//@h"` and `"https:/\n/@h"` end the scan early and load. The README promises "not even an empty `@`"; this closes the gap. No secret is involved (a non-empty username or password is still caught by the parsed check).

## What Changes

- `validateApiBaseUrl` (`helio-mcp/src/config.ts`) runs its raw-authority `@` scan over the text the URL parser actually parses: the raw value with every `[\t\n\r]` removed (and trimmed as today). The three forms above, and any other placement of a tab/newline/CR before the authority, are refused at config load with the existing fixed userinfo message, in stdio and HTTP mode.
- Every other character the WHATWG parser strips or normalizes is checked; the design records why each cannot hide an empty `@` from the fixed scan, and tests pin the reachable cases.
- No change to the error text, to accepted forms (`https://h/a@b` still loads), or to the returned base URL.

## Capabilities

### New Capabilities

(none)

### Modified Capabilities

- `mcp-request-path-safety`: the "API base URL is validated at configuration load" requirement's empty-userinfo rule explicitly covers forms where an ASCII tab, line feed or carriage return splits the scheme separator.

## Impact

- `helio-mcp/src/config.ts` (`rawAuthority` / `validateApiBaseUrl`), `helio-mcp/src/config.test.ts`, `helio-mcp/src/httpConfig.test.ts`.
- No backend, frontend, schema, migration or README change (the README rule already says "not even an empty `@`"). No change to `httpClient.ts`, `helioApi.ts` or `requestUrl.ts`.
