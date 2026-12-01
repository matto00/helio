## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed HEAD 5e6f512ac55932382be03530eadfb52dbefd4c6f (planning artifacts untracked, no code yet).

### What I verified (with evidence)

- **Spawn cwd**: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=bug/type-2xx-body-read-error/HEL-1911`.
- **The gap is real (re-checked live)**: `helio-mcp/src/httpClient.ts` `attemptOnce` ends `return { response, successText: await guard(response.text()) };` inside the outer `try`, and its `catch (error) { if (abortError) throw abortError; throw error; }` rethrows a non-own-abort read failure raw. Only the fetch call is mapped (to "Could not reach..."). Ticket, proposal and design Context are accurate.
- **Own-abort precedence**: `abortWith` sets `abortError` before `rejectAborted` and `controller.abort()`, so Decision 2's "own-abort check first" in the inner catch routes our timeout/cancel to the existing errors. Mutation (b) (swap order) is a real, killable mutation.
- **Chokepoint**: `HelioApiError` constructor runs `scrubUrlUserinfo(message, url)` and `maskUrlUserinfo(url)`; `pathOf` exists. A subclass via `super()` inherits both (Decision 1).
- **Round-1 change request addressed**: the old mutation (c) is replaced by (c1) full URL instead of `pathOf(url)`, killed by a new "no origin in the message" assertion, and (c2) no-op `scrubUrlUserinfo`/`maskUrlUserinfo` in `requestUrl.ts`, killed by the userinfo test. tasks.md 3.1 matches. All three round-1 non-blocking notes (red on assertion not compile, reuse FIXTURES/FORBIDDEN incl. the re-encoded password, paraphrase the fetch refusal text) are folded into design.md and task 1.1.
- **AC / scope coverage**: AC1 -> 2.1/2.2; AC2 (red-first, reset server) -> 1.1; driver additions (early close, mutation proof, own-abort regressions, userinfo test, no "credential", no split, no deploy) -> 1.1/3.1/3.2. No placeholders, no scope drift. Spec delta is `## ADDED` to the existing `mcp-http-request-robustness` capability with a distinct requirement name.
- **New contradiction found (probe)**: `/home/matt/Development/helio/.concertino/scratch/HEL-1911/skeptic-design-2/probe.mjs` replicates `scrubUrlUserinfo` and builds the Decision 1 message with a cause text that embeds the userinfo URL (as Decision 4's fake does), for both FIXTURES. Output, both fixtures: `... (terminated: body stream failed at https://***@h.test:8443/helio/api/x) | contains :// = true | contains host = true`. The scrub removes only `user:pw@`; the origin and `://` stay.

### Verdict: REFUTE

### Change Requests

1. **The test plan's "no origin in the message" assertion contradicts its own userinfo test, so a correct implementation fails it** (design.md, Test plan: "Every reset/early-close/userinfo test also asserts the message names the path but does NOT contain the origin (no `127.0.0.1:<port>`, no `://`)"; Decision 1 and Decision 4).
   Decision 1 puts the cause's `message` into the error message. Decision 4's fake has a body stream that errors with a message embedding the full userinfo URL. The chokepoint then turns that into `https://***@h.test:8443/...`, which contains both `://` and the origin (probe above). So the userinfo test cannot pass the "no origin" assertion against the correct implementation. An executor will "fix" this one of two wrong ways: drop the cause text from the message (which leaves the message-scrub path unexercised, so (c2) is killed only through `err.url`), or quietly weaken the assertion.
   Required revision: scope the "no origin" assertion to the reset and early-close tests only. Their real undici cause text (`terminated` / `other side closed` / `read ECONNRESET`, verified in round 1) carries no URL, and (c1) is still killed there. State that the userinfo-fake test asserts FORBIDDEN needles on `err.url` and `err.message` and does NOT assert "no origin" (its cause legitimately carries the masked URL). Also state that (c2) must turn the *message* assertion red in that test, not only the `err.url` one, so the scrub path stays proven. Update the sentence in design.md and the matching phrase in tasks.md 1.1 ("assert the message names the path and not the origin").

### Non-blocking notes

- design.md says "the spec says 'path only, never the full URL'". The spec delta does not say that; it requires status, method and path, and no userinfo. Either add a one-line SHALL to the spec (the message names the request path, not the base URL or origin, apart from any cause text) or reword the design so it does not cite the spec for it.
- The wrapper variant in Decision 4 (strip userinfo, then real fetch against the reset server) has a URL-free cause, so it proves only `err.url` masking. That is fine, but it adds nothing to the message-scrub proof; the fake variant carries that.
