## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed HEAD 5e6f512ac55932382be03530eadfb52dbefd4c6f (planning artifacts untracked, no code yet).

### What I verified (with evidence)

- **Spawn cwd**: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=bug/type-2xx-body-read-error/HEL-1911`.
- **Round-2 change request addressed**: design.md's Test plan now scopes the "no origin in the message" assertion to the reset and early-close tests. It says the userinfo-fake test asserts FORBIDDEN needles on both `err.url` and `err.message` and not "no origin". It adds (c2'), a no-op `scrubUrlUserinfo` alone, so the message assertion must go red on its own. tasks.md 1.1 and 3.1 match. The round-2 non-blocking note was also taken: the spec now carries the SHALL ("SHALL NOT name the base URL or origin other than inside the underlying cause text"), and the wrapper variant is described as proving only `err.url` masking.
- **Live code matches the Context**: `helio-mcp/src/httpClient.ts` `attemptOnce` ends `return { response, successText: await guard(response.text()) };` inside the outer `try`. The outer `catch (error) { if (abortError) throw abortError; throw error; }` rethrows a non-own-abort read failure raw. `HelioApiError`'s constructor (lines 64-67) is the scrub/mask chokepoint, and `pathOf` exists (line 136).
- **Behaviour probe, real `node:http` server plus real fetch, Node v22.23.2, run twice per variant, identical both times.** The probe copies `helio-mcp/src` to scratch and builds variants of `httpClient.ts`: `orig`, `correct` (Decision 2 exactly) and `mutB` (mutation (b)). Files: `/home/matt/Development/helio/.concertino/scratch/HEL-1911/skeptic-design-3/src/probe.mts` and `mkvariants.mjs`; output in `/home/matt/Development/helio/.concertino/scratch/HEL-1911/skeptic-design-3/probe-out.txt`.
  - `orig`: reset and close both give `TypeError "terminated"` with status undefined. This confirms the bug. Own timeout gives `HelioTimeoutError`; own cancel gives `HelioApiError` (cancelled).
  - `correct`: reset gives `HelioBodyReadError status=200 "... GET /api/reset (terminated: read ECONNRESET: ECONNRESET)"`, and close gives the same with `other side closed: UND_ERR_SOCKET`. The message carries no origin. Own timeout and own cancel are unchanged. Decision 1/2 work as designed.
  - **`mutB` (the design's mutation (b): body-read mapping with no own-abort check in the inner catch)**: own timeout still gives `HelioTimeoutError`, and own cancel still gives the cancellation `HelioApiError`. Both regression scenarios stay **green** in 2 of 2 runs.
  - Why: the new inner catch sits inside the existing outer `try`. When our timer or cancel fires, the inner catch throws `HelioBodyReadError`, and the outer catch's `if (abortError) throw abortError` replaces it with the own-abort error. So the inner-catch check is redundant, and mutation (b) is an equivalent mutation that cannot be killed.
  - Counter-probe `mutB2` (also remove `if (abortError) throw abortError` from the outer catch): own timeout gives `HelioBodyReadError status=200 "... (Timed out after 1s ...)"`, and own cancel gives `HelioBodyReadError status=200 "... (tool invocation cancelled ...)"`. Red, 2 of 2. The regression tests can be mutation-proven, but only by a mutation that removes the outer check as well.
- **AC / scope coverage** (unchanged from round 2, re-checked): AC1 is covered by 2.1/2.2. AC2 (red-first, reset server) is covered by 1.1. The driver additions (early close, mutation proof, own-abort regressions, userinfo test, no "credential", no split, no deploy) are covered by 1.1/3.1/3.2. There are no placeholders and no scope drift. The spec delta is `## ADDED` to the existing `mcp-http-request-robustness` capability.

### Verdict: REFUTE

### Change Requests

1. **Mutation (b) cannot go red, so the proof plan claims a result the executor cannot produce** (design.md, Test plan, mutation (b): "swap order so the body-read mapping runs before the own-abort check -> own-timeout and own-cancel regression tests red"; tasks.md 3.1 "(b) swap order"; also Decision 2's sentence "The own-abort check must come first").
   As probed above, the outer `catch (error) { if (abortError) throw abortError; ... }` in `attemptOnce` already restores the own-abort error after the inner catch throws. Removing or reordering the inner check changes nothing observable. An executor running (b) will see green and either stall or weaken the claim.
   Required revision, pick one and make design.md and tasks.md 3.1 agree:
   - (a) Keep the inner check as defence-in-depth, and say in Decision 2 that the outer catch is what actually guarantees precedence. Redefine (b) as: remove `if (abortError) throw abortError` from **both** the inner and the outer catch. This is probed red: both regressions become `HelioBodyReadError status=200`.
   - (b) Drop the redundant inner check and rely on the outer catch. Redefine (b) as: remove the outer catch's own-abort check.

   Either way, the plan must name a mutation that the regression tests actually kill.

### Non-blocking notes

- tasks.md has an empty `## Standing Constraints` heading. Fill it in or remove it.
- Decision 1's `causeText` joining (`message` + `cause.message` + `cause.code`) gives `terminated: read ECONNRESET: ECONNRESET`, which repeats the code. Dedupe it when `cause.message` already contains `code`. This is cosmetic. Tests must not assert exact cause text anyway, as the Risks section says.
