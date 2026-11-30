# HEL-1162: helio-mcp: fix Retry-After parsing (blank header means zero backoff)

## Description

**Rescoped Nov 24 (cleanup sweep).** HEL-1349 and HEL-1381 replaced the 60 s clamp with a wait budget that throws instead of retrying inside a long Retry-After window, and the rate-limit error now carries the Retry-After value, so AC 2 and AC 3 are met. Only the Retry-After parsing remains: blank, whitespace, `0x10`, `-1` and `abc` must fall back to exponential backoff, and only non-negative delta-seconds are honoured.

`retryDelayMs` (today `retryAfterSeconds`) in `helio-mcp/src/httpClient.ts` parses `Retry-After` with `Number(header)`. The 429 retry itself came from HEL-495. Found via an adversarial LLM review of `httpClient.ts`.

## Observed

- `Number("") === 0` and `Number(" ") === 0`, and the code treats any finite non-negative value as valid, so a blank header means a 0 ms wait. Against a server that keeps answering 429, all 6 attempts fire back-to-back. `"0x10"` parses as 16 s.
- (Historical, fixed by HEL-1349/HEL-1381) The 60 s clamp let `Retry-After: 300` spend all retries inside the window; the surfaced error dropped the `Retry-After` value. No jitter.

## Expected

Only a non-negative integer (delta-seconds) is honoured; anything else falls back to exponential backoff with a floor of `BASE_BACKOFF_MS`. Consider adding jitter, and surfacing the wait instead of exhausting retries when `Retry-After` exceeds the clamp. The final error includes the server's `Retry-After`.

## Acceptance criteria

- [ ] Tests: `""`, `" "`, `"0x10"`, `"-1"`, `"abc"` fall back to exponential backoff; `"3"` waits 3000 ms.
- [ ] (Met on main per rescope; verify and record evidence) Test: when `Retry-After` exceeds the clamp, the client does not spend all retries inside that window (behaviour documented in the test).
- [ ] (Met on main per rescope; verify and record evidence) The error thrown after exhausting retries includes the last `Retry-After` value.

## Driver constraints for this run

- Red-first, mutation-proven jest tests on the full helio-mcp spec files; no real-time sleeping (use the injected `sleep` seam the existing httpClient tests use).
- Do not touch the backend-unreachable log line in `httpClient.ts` (HEL-1904 territory). Avoid the word "credential" in helio-mcp/src (backend `CredentialSurfaceEnumerationSpec` greps for it).
- No MCP deploy, no prod, no release, no concertino sync.
