# HEL-1163: helio-mcp: add request timeout and typed errors for empty/non-JSON 2xx

## Description

`HelioHttpClient.dispatch` calls `fetch` with no `AbortSignal` and calls `response.json()` unguarded on any 2xx other than 204.

Found via an adversarial LLM review of `helio-mcp/src/httpClient.ts`.

### Observed

* No client-side deadline: a stalled backend hangs the MCP tool call indefinitely (worst case up to 6 attempts plus 5 x 60 s of sleeps on 429s).
* A 200/202 with an empty body or an HTML proxy page makes `response.json()` throw a raw `SyntaxError: Unexpected end of JSON input` that escapes `dispatch` untyped and loses the URL and status (reproduced by a reviewer).
* 429 and 401 response bodies are never drained or cancelled before retrying or throwing, which can hold connections open.

### Expected

Every request has a configurable timeout (default e.g. 30 s) that surfaces as a `HelioApiError` with a distinct message. Empty 2xx bodies resolve to `undefined`; unparsable ones throw `HelioApiError` carrying status and URL. Retried or discarded responses are cancelled.

## Acceptance criteria

- [ ] Test: a fetch that never resolves rejects with a timeout `HelioApiError` within the configured limit.
- [ ] Test: 200 with empty body resolves to `undefined`; 200 with an `<html>` body rejects with `HelioApiError` (status and URL present).
- [ ] Test: response bodies for 401 and retried 429 responses are consumed or cancelled.

## Driver constraints

- Red-first, mutation-proven jest tests on the full helio-mcp spec files, with injected fetch/sleep/clock (nothing waits in real time).
- A new env var for the timeout goes into helio-mcp/README.md config tables.
- Do not change the text of the backend-unreachable error (httpClient.ts ~L287; HEL-1904 owns it).
- Avoid the word "credential" in helio-mcp/src (CredentialSurfaceEnumerationSpec).
- No migration. No MCP deploy.

## Premise validation (Setup, 2026-11-30, main e9969629a)

- No AbortSignal on fetch: confirmed. HEL-1349/HEL-1381 bound 429 sleeps only and pass the invocation signal to the sleep, never to fetch. The SDK's 60 s request timeout is client-side: the client gets an opaque -32001 while the server-side fetch keeps running; outside a scope (scripts, e2e) nothing ends it. A per-request timeout is still needed.
- Unguarded `response.json()` on non-204 2xx: confirmed.
- 429 body: now consumed (readErrorBody reads every non-2xx body once) -- AC3's 429 half is already met. 401: thrown before any read -- not met.
