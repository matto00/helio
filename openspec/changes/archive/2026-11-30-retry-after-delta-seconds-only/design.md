## Context

See proposal.md - Why. `retryAfterSeconds(response)` in `helio-mcp/src/httpClient.ts` (L378-385 on main 033d9ffd3) returns `Number(header)` when finite and `>= 0`, else `undefined`; `dispatch` then uses `retryAfterSeconds * 1000` or `BASE_BACKOFF_MS * 2 ** attempt`. The wait budget (`RATE_LIMIT_WAIT_BUDGET_MS`), retry cap and `HelioRateLimitError` are unchanged by this ticket. Tests in `httpClient.test.ts` inject `fetchImpl` and `sleep` and record every requested delay, so no test sleeps in real time.

## Goals / Non-Goals

**Goals:**
- Honour only RFC 9110 delta-seconds: a header value matching `^[0-9]+$` exactly.
- Every other value yields `undefined`, so the existing backoff applies, and `HelioRateLimitError.retryAfterSeconds` is `undefined` with the existing "the backend sent no retry-after" message.

**Non-Goals:**
- HTTP-date parsing (owner ruling: delta-seconds-only).
- Jitter (owner ruling: no-jitter).
- Any change to the wait budget, retry cap, error class or error message format (AC 2/AC 3 already met).
- The backend-unreachable error message in `dispatch` (HEL-1904 territory) is not touched.

## Decisions

1. **Strict regex on the raw header value: `/^[0-9]+$/`, no trimming.** `Headers.get` already strips leading/trailing HTTP whitespace in real fetch, and the test fakes return raw strings; not trimming means `" 3"` from a fake falls back, which is the conservative reading of "only a non-negative integer". Alternative `Number.isInteger(Number(h))` was rejected: it accepts `""`, `" "`, `"0x10"`, `"1e3"` and `"3.0"`. Alternative `parseInt` was rejected: it accepts `"3abc"`.
2. **`"0"` is honoured (0 ms wait).** It is a valid non-negative integer and the ticket says non-negative; the retry cap (5) and the server's own statement bound it. Backend `PipelineAutoRunDebounceFirer` comments show the server may send 0.
3. **Very large digit strings** (e.g. 400 digits) parse to a finite number or `Infinity`; a guard `Number.isFinite` stays, so a non-finite result falls back, and any finite large value is surfaced at once by the existing budget check.
4. **Error message contract unchanged:** `retry after ${N}s` where N is now always an integer; `scripts/rateLimitRetry.ts` regex still matches.

## Risks / Trade-offs

- A third-party proxy sending a fractional or date `Retry-After` now gets exponential backoff instead; acceptable per owner ruling, noted in the PR.
- Mutation coverage: tests must go red if the regex is loosened back to `Number()` (blank/whitespace/hex cases) or if the fractional/negative cases are accepted; executor records mutation runs.

## Standing Constraints
- [C1] Retry-After is honoured only as non-negative integer delta-seconds; HTTP-date, fractional, blank, whitespace, hex, negative and non-numeric values fall back to exponential backoff (owner ruling).
- [C2] No jitter in this change (owner ruling).
