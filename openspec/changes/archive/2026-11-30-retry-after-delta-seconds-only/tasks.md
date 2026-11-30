## Standing Constraints
- [C1] Retry-After is honoured only as non-negative integer delta-seconds; HTTP-date, fractional, blank, whitespace, hex, negative and non-numeric values fall back to exponential backoff (owner ruling).
- [C2] No jitter in this change (owner ruling).

## 1. Red tests (commit before implementation)

- [x] 1.1 In `helio-mcp/src/httpClient.test.ts`, using the existing injected `sleep`/`fetchImpl` harness (no real-time sleeping, no fake timers needed), add a table-driven test: for each of `""`, `" "`, `"0x10"`, `"-1"`, `"abc"`, `"1.5"`, a single 429 followed by 200 records `slept` equal to `[1000]`.
- [x] 1.2 Add a test: `"3"` then 200 records `slept` equal to `[3000]`; and `"0"` then 200 records `[0]`.
- [x] 1.3 Add a test: every response is 429 with a blank `Retry-After`; assert `slept` is the backoff schedule `[1000, 2000, 4000, 8000]` (budget-bounded, matching the existing no-header test) and the thrown `HelioRateLimitError.retryAfterSeconds` is `undefined`.
- [x] 1.4 Run the FULL `helio-mcp` jest suite (3 workers, nice -n 19), record the red run as a `.txt` under the change dir or scratch per lane rules, and commit the red tests plus the red output before touching `httpClient.ts`.

## 2. Implementation

- [x] 2.1 Change `retryAfterSeconds` in `helio-mcp/src/httpClient.ts` to accept only a header matching `/^[0-9]+$/` (keep a `Number.isFinite` guard), else `undefined`; update its doc comment. Touch nothing else in the file (in particular not the backend-unreachable message), and do not introduce the word "credential" in `helio-mcp/src`.
- [x] 2.2 Run the full helio-mcp jest suite green, plus helio-mcp lint, typecheck and format check.

## 3. Mutation proof and AC evidence

- [x] 3.1 Mutations, each run against the full `httpClient.test.ts` file and each shown red, then reverted: (a) restore `Number(header)` parsing; (b) regex that accepts a leading `-`; (c) regex that accepts a fractional part; (d) drop the regex anchors (`/[0-9]+/`). Record outputs as `.txt` evidence.
- [x] 3.2 Record AC 2 / AC 3 evidence: cite the existing tests (absurd Retry-After surfaced immediately; 59 s surfaced at once with its retry-after; HelioRateLimitError message/field) and their passing run; no code change for them.

## Evidence notes
- red-run.txt: 5 red (blank, whitespace, hex, fractional, blank-on-every-429). Cases "-1", "abc" and the overflow digit string already fall back on main: guard/characterization only, not red-first.
- Mutations: mutation-a-number.txt (Number() parsing, regex bypassed), mutation-b-drop-nothing.txt (regex accepts leading "-"; red because the `>= 0` guard was dropped), mutation-c-fraction.txt, mutation-d-anchors.txt: all red, then reverted. "abc" and the overflow guard case are not killed by any mutation (unmutated guards).
- AC 2 / AC 3: no code change; existing tests (absurd Retry-After surfaced immediately, 59s surfaced at once with retry-after 59, HelioRateLimitError message/field, gives-up-after-budget) pass in green-run.txt.
