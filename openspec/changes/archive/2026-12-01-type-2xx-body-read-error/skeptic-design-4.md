## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed HEAD 5e6f512ac55932382be03530eadfb52dbefd4c6f. The planning artifacts are untracked and no code exists yet.

### What I verified (with evidence)

- **Spawn cwd**: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/type-2xx-body-read-error/HEL-1911`.
- **Round-3 change request (mutation (b) could not go red) is addressed.** design.md takes option (a):
  - Decision 2 now says the outer `catch (error) { if (abortError) throw abortError; ... }` is what guarantees own-abort precedence. The inner check stays as defence-in-depth.
  - Mutation (b) is now "remove `if (abortError) throw abortError` from BOTH the inner and the outer catch". The plan says that removing only one check stays green and is not recorded as proof.
  - tasks.md 3.1 matches. Both round-3 non-blocking notes were also taken: the empty `## Standing Constraints` heading is gone, and Decision 1 now dedupes `.code` against the nested message.
- **Round-1 and round-2 change requests are still in place**:
  - Mutations (c1), (c2) and (c2') are present.
  - The "no origin" assertion is scoped to the reset and early-close tests.
  - The userinfo-fake test asserts the FORBIDDEN needles on both `err.url` and `err.message`.
  - The spec carries the "SHALL NOT name the base URL or origin other than inside the underlying cause text" clause.
- **The live code matches the design's Context.**
  - `helio-mcp/src/httpClient.ts:477` reads `return { response, successText: await guard(response.text()) };` inside the outer try.
  - Lines 478-480 are the outer catch, which rethrows a non-own-abort error raw.
  - Lines 56-69 are the `HelioApiError` constructor. It is the scrub/mask chokepoint (`scrubUrlUserinfo(message, url)`, `maskUrlUserinfo(url)`).
  - `pathOf` is at line 136. `scrubUrlUserinfo` and `maskUrlUserinfo` are at `requestUrl.ts:96` and `requestUrl.ts:105`.
  - `dispatch` retries only on 429, so a status-200 `HelioBodyReadError` thrown from `attemptOnce` is never retried. This is consistent with the "no retry" claim.
  - `userinfoRedaction.test.ts:16` and `:19` hold the fixtures and the FORBIDDEN needles that the design reuses.
- **Fresh re-run of the round-3 behaviour probe** (tsx from the worktree's helio-mcp, Node v22.23.2). The probe's `httpClient.orig.ts` is byte-identical to the live file (`diff` was clean). Output is in `/home/matt/Development/helio/.concertino/scratch/HEL-1911/skeptic-design-4/rerun-probe.txt`.
  - `orig`: reset and close both throw a raw `TypeError "terminated"` with status undefined. The bug is real.
  - `correct` (Decision 2 as written): `HelioBodyReadError` with status 200. The message has the method and path and no origin. Own timeout and own cancel are unchanged.
  - `mutB` (inner check only): own timeout and own cancel stay green. This confirms the plan's statement that a single removal proves nothing.
  - `mutB2` (both checks removed): own timeout and own cancel both become `HelioBodyReadError` with status 200, so they go red. The redefined mutation (b) can be killed. These results match the round-3 report.
- **New probe of the userinfo-fake path and mutation (c2')**, run 2x per variant with identical results. Output is in `/home/matt/Development/helio/.concertino/scratch/HEL-1911/skeptic-design-4/userinfo-probe.txt`.
  - Setup: a fake `fetchImpl` returns a 200 `Response` whose body stream errors with text that embeds the URL `fetchImpl` received. That URL is the serialized form, for example `https://ops:p%40ss%7Cw%3Brd@h.test:8443/...`.
  - Correct mapping: no FORBIDDEN needle in either `err.url` or `err.message`, for both fixtures.
  - `scrubUrlUserinfo` disabled alone, with the mask left intact: `err.url` stays clean, but `err.message` leaks (`s3cretPW`/`ops:` and `p%40ss%7Cw%3Brd`/`ops:`). So (c2') turns the message assertion red on its own, as the design claims, and the message-scrub path is really exercised.
- **(c1)**: a full-URL message on the reset and early-close server tests would contain `://127.0.0.1:<port>`. The cause text there is URL-free (`terminated: read ECONNRESET` / `other side closed`), so the scoped "no origin" assertion kills (c1).
- **AC and scope coverage**:
  - AC1 (typed error with status and path, no userinfo) is covered by 2.1/2.2 and the spec's Requirement and Scenarios.
  - AC2 (red-first test with a reset server) is covered by 1.1.
  - The driver additions are covered by 1.1, 3.1 and 3.2: the early-close server, mutation proof, own-abort regressions, the userinfo test, avoiding "credential", no split of httpClient.ts, and no MCP deploy.
  - A grep for TODO/TBD/"later" found nothing. There is no scope drift.
  - The spec delta is `## ADDED` to the existing `mcp-http-request-robustness` capability. Its requirement name does not collide with the existing "Typed handling of empty and non-JSON success bodies".

### Verdict: CONFIRM

### Non-blocking notes

- Spec wording: "whose `url` is the request URL" sits beside "neither its url ... SHALL contain the userinfo". The intended reading is the masked request URL. Optionally say "the (userinfo-masked) request URL", as proposal.md already does.
- `pathOf(url)` includes the base URL's path prefix (for example `/helio/api/x` for a base of `.../helio`). That is fine and matches `HelioTimeoutError`. If a test builds an expected path, it must include the prefix.
- The red-first run must fail on assertions, not at compile time. The plan already gives two ways to do that; the evaluator should check the committed `.txt` shows per-test assertion failures.
