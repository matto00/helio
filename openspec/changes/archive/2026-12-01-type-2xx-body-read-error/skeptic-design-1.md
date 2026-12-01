## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD 5e6f512ac55932382be03530eadfb52dbefd4c6f (planning artifacts untracked, no code yet).

### What I verified (with evidence)

- **Spawn cwd**: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=bug/type-2xx-body-read-error/HEL-1911`.
- **The gap is real** (`helio-mcp/src/httpClient.ts:477-481`): `return { response, successText: await guard(response.text()) }` sits inside the outer `try`, whose `catch (error) { if (abortError) throw abortError; throw error; }` rethrows a non-own-abort read failure raw. The fetch call (lines 463-473) is the only mapped site. Ticket and proposal are accurate.
- **Own-abort precedence holds as designed**: `abortWith` (lines 449-454) sets `abortError` and calls `rejectAborted` *before* `controller.abort()`. When our timer or cancel fires mid-read, `abortError` is set before either the `aborted` race leg or the AbortError from the body stream can reach a catch. So checking `if (abortError) throw abortError` first in the new inner catch (Decision 2) always routes our own abort to the existing errors. A natural read failure with no abort leaves `abortError` undefined and maps to the new error. Mapping only at the read site (and not in the outer catch) is the right scope.
- **Node 22 real fetch behaviour (probe, 3 runs each, Node v22.23.2; scratch `/home/matt/Development/helio/.concertino/scratch/HEL-1911/skeptic-design/probe.mjs`)**: 200 + `content-length: 1000` + partial chunk, then:
  - `res.socket.resetAndDestroy()`: `fetch` resolves 200, `text()` rejects `TypeError terminated`, cause `Error read ECONNRESET` (code ECONNRESET). 3/3.
  - `res.socket.end()`: `text()` rejects `TypeError terminated`, cause `SocketError other side closed` (UND_ERR_SOCKET). 3/3.
  - fetch of `http://u:p@127.0.0.1:<port>/x` rejects `TypeError: Request cannot be constructed from a URL that includes credentials: <full url>`. 6/6.
  Design's Context and Decision 4 claims hold. The nested-cause detail (`cause.cause.message`/`.code`) is where the useful text is, as Decision 1 says.
- **Masking chokepoint**: `HelioApiError` constructor (lines 64-67) runs `scrubUrlUserinfo(message, url)` and `maskUrlUserinfo(url)`. A subclass calling `super(...)` inherits both. `pathOf` exists (line 136). Decision 1 is consistent with `HelioTimeoutError`.
- **Spec delta**: `specs/mcp-http-request-robustness/spec.md` uses `## ADDED Requirements` against an existing capability (`openspec/specs/mcp-http-request-robustness/spec.md`, which already holds the HEL-1163 "Typed handling of empty and non-JSON success bodies" requirement). The new requirement name is distinct. Scenarios cover both ACs and all driver additions (reset, early close, userinfo, own timeout, own cancel, no retry in the requirement text).
- **AC coverage**: AC1 maps to tasks 2.1/2.2. AC2 (red-first with a reset server) maps to task 1.1. Driver additions (early close, mutation proof, regressions, no "credential", no split, no deploy) map to 1.1/3.1/3.2. There is no scope drift and no placeholders or TBDs.

### Verdict: REFUTE

### Change Requests

1. **Mutation (c) as written cannot go red, so the "mutation-proven" proof plan contradicts itself** (design.md, Test plan, mutation (c); tasks.md 3.1). The design says "(c) build the message from the full url instead of the path / bypass masking (-> userinfo test red)". Both halves fail:
   - *Full URL in the message*: the subclass passes the message through `super()`, and `scrubUrlUserinfo` replaces the `user:pass@` needle with `***@`. The repo already proves this: `helio-mcp/src/userinfoRedaction.test.ts` ("HelioApiError masks the url and scrubs userinfo text out of the message") builds a message embedding the full userinfo URL twice and asserts it comes out masked. Under this mutation the planned userinfo assertion (message does not contain the username or password) stays **green**, and the mutation survives.
   - *Bypass masking*: a subclass that must call `super(status, url, message)` cannot bypass the constructor's scrub/mask without a contrived post-`super` overwrite. The plan names no concrete edit, so an executor has to invent one.
   Required revision: replace (c) with mutations that the planned tests actually kill, and add the assertions that kill them. Two examples:
   - (c1) *full URL instead of the path*: add an assertion that the message names the path but does **not** contain the origin (for example the `127.0.0.1:<port>` host, or `://`). The spec already says "path only, never the full URL or base URL", so this asserts the spec. The full-URL mutation then goes red.
   - (c2) *masking chokepoint disabled*: make `scrubUrlUserinfo` (or `maskUrlUserinfo`) return its input unchanged in `requestUrl.ts`. The userinfo test (cause text embedding the userinfo URL) then goes red, which proves the test really exercises the leak path.
   Update the mutation list in design.md and in task 3.1 to match.

### Non-blocking notes

- **Red-first evidence quality** (task 1.1): if the new test file imports `HelioBodyReadError` before it exists, the red run fails at TypeScript compile time for the whole file, not per assertion. That shows nothing about the behaviour. Prefer a red run where each test fails on its assertion: either land the bare class first (task 2.1 with no mapping), or have the red tests assert on `instanceof HelioApiError` / `status` / `name` before the class exists.
- **Userinfo fixtures**: `userinfoRedaction.test.ts` uses two fixtures. One is a password the URL serializer re-encodes (`p@ss|w;rd`). The fake cause text in Decision 4 should embed the URL in the form `fetchImpl` actually receives (the serialized form), and the test should reuse the existing FORBIDDEN needles, including the encoded form. Otherwise a narrow fixture could pass while a real leak path does not.
- **Cause text**: the messages vary by Node version (`terminated` / `read ECONNRESET` / `other side closed`), as the Risks section says. Assert on type, status, path and method only, as planned.
- **"credential"**: the Node 22 fetch userinfo refusal text contains that word (`...URL that includes credentials...`). Do not paste it into a comment or fixture under `helio-mcp/src`. The existing test paraphrases it as "userinfo"; do the same.
