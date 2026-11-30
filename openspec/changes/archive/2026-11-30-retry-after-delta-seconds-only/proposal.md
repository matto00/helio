## Why

helio-mcp reads a 429's `Retry-After` header with `Number(header)`, so a blank or whitespace header parses as `0` and the client re-sends at once: against a server that keeps answering 429, every attempt fires back-to-back. `"0x10"` parses as 16 s and `"1.5"` as 1.5 s. RFC 9110 delta-seconds is a non-negative integer; anything else must not be trusted as a wait.

## What Changes

- The client honours `Retry-After` only when the header value, as received, is a non-negative integer of ASCII digits (delta-seconds). `"3"` waits 3000 ms.
- Every other value (absent, `""`, `" "`, `"0x10"`, `"-1"`, `"abc"`, fractional values such as `"1.5"`, and the HTTP-date form) falls back to the existing exponential backoff (`BASE_BACKOFF_MS * 2^attempt`, floor `BASE_BACKOFF_MS` = 1 s).
- **Behaviour change:** a fractional `Retry-After` such as `"1.5"` was honoured before and now falls back to backoff (owner ruling, HEL-1162 Planning). The Helio backend only sends integer seconds, so no real Helio interaction changes.
- No jitter is added (owner ruling). The HTTP-date form is not parsed (owner ruling).
- AC 2 and AC 3 are already met on main (HEL-1349/HEL-1381): the wait budget surfaces a too-long `Retry-After` at once, and `HelioRateLimitError` carries the last usable `Retry-After`. No code change; the existing tests are cited as evidence.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `mcp-rate-limit-handling`: adds a requirement defining which `Retry-After` values are honoured (integer delta-seconds only) and that every other value falls back to exponential backoff.

## Impact

- `helio-mcp/src/httpClient.ts` (`retryAfterSeconds` only).
- `helio-mcp/src/httpClient.test.ts` (new parsing tests).
- No backend, frontend, schema, migration or deploy change. Not live on mcp.helioapp.dev until the owner deploys.
