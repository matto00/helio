## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD 512c130597fde6e2f87c695b6a89fb3623fe0c51 (change dir untracked, artifacts read from the working tree).

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=task/reject-mcp-baseurl-userinfo/HEL-1917`.
- `validateApiBaseUrl` (`helio-mcp/src/config.ts:29-47`) is the single rule, called by `loadConfig` (config.ts:66, trimmed) and `loadHttpConfig` (httpConfig.ts:80 via `required()`, which trims). Both entry points print `helio-mcp: <message>` and exit 1 on throw (index.ts:43-50, http.ts:14-19). Design's Context is accurate on this.
- Existing test `config.test.ts:24` ("never echoes ... `ftp://user:s3cret@h`") depends on the scheme check running first; design Decision 2 preserves that order. Correct.
- WHATWG probe table in design.md reproduced exactly on Node v22.23.2 (all 7 rows). Extra probes: `http:@h`, `HTTPS://@h`, `https:\\@h` all parse with empty username/password; `https://h?x@y` and `https://h#@y` put the `@` outside the authority.
- Node `fetch("https://u:p@127.0.0.1:1/")` -> `Request cannot be constructed from a URL that includes credentials` (premise confirmed for NON-EMPTY userinfo).
- **Premise refuted for EMPTY userinfo.** `buildRequestUrl("https://@127.0.0.1:1", "/api/x")` (run via `node --import tsx` on `helio-mcp/src/requestUrl.ts`) returns `https://127.0.0.1:1/api/x` — the `@` is gone because `buildRequestUrl` re-serializes through `new URL(...)` (requestUrl.ts:57, 79) — and `fetch` on it proceeds to the network (`fetch failed / bad port`, i.e. NOT the credentials refusal). Same for `https://:@127.0.0.1:1`. So a base URL with an empty userinfo works today.
- No `premise-validation.md` exists anywhere in the worktree or in `.concertino/scratch/HEL-1917/`, although ticket.md says the driver-stated details are "verified in premise-validation.md".
- Base spec `openspec/specs/mcp-request-path-safety/spec.md:74-122`: requirement names in the MODIFIED delta match the base headers exactly; all base scenarios are carried over. Delta is structurally valid.
- No other caller/test feeds a userinfo base into `loadConfig`/`loadHttpConfig` besides `userinfoStartupLine.test.ts` (grep over helio-mcp/src, e2e, scripts, infra). `userinfoRedaction.test.ts` builds clients directly — unaffected, as design claims.
- AC coverage: AC1 (refuse + no echo + red on main) -> tasks 1.1/2.1/2.2(a); AC2 (masking stays) -> design Non-Goals + Decision 4, no change to requestUrl.ts/httpClient.ts. Constraints C15 (no httpClient.ts, README config only, no new "credential") are planned for (task 3.2 grep, Decision 3).

### Verdict: REFUTE

### Change Requests

1. **design.md is grounded on a false fact for the empty-userinfo forms; fix the rationale and make the decision explicit.** design.md Context says "the raw value — which is what gets stored and fetched — still carries the `@`", and Risks says "such a deployment already failed every request". Both are false for `https://@host` / `https://:@host`: the raw value is stored, but every request URL is re-serialized by `buildRequestUrl` without the `@`, and fetch succeeds (probe above). Rejecting these forms therefore turns a config that **works today** into a startup refusal — which is outside the owner ruling's stated premise ("A config that used to start, and then failed on every request, would now refuse to start"); the empty-userinfo extension came from the driver, as a claim. Revise the artifacts to one of:
   (a) keep rejecting empty userinfo, but correct the Context/Risks text to say plainly that these forms currently work and are refused anyway (and why — e.g. one unambiguous rule, a stray `@` is almost certainly a mangled secret), and record this as a deliberate, owner-visible breaking item in proposal.md "What Changes" and in the PR body; or
   (b) drop the empty-userinfo forms (rule = `url.username !== "" || url.password !== ""`, no raw-authority scan), removing `https://@h`/`https://:@h` from the spec scenario and task 1.1, and mutation 2.2(b).
   If the orchestrator judges that choosing between (a) and (b) needs the owner, escalate rather than pick silently; either way the false sentence must go.
2. **Remove or satisfy the dangling citation in ticket.md.** "Driver-stated detail (claims, verified in premise-validation.md)" points to a file that does not exist. Either write premise-validation.md with the actual probe results (including the empty-userinfo finding from CR1) or reword the line so it does not assert a verification that was never recorded.
3. **Pin the raw-authority extraction so it cannot be implemented two ways** (design Decision 1). "The text after the scheme" is ambiguous for `HTTPS://@h` (uppercase scheme) and `http:@h` (no slashes). Specify it concretely, e.g. "everything after the first `:` of the trimmed raw value, minus a leading run of `/` and `\`, up to the first `/`, `\`, `?` or `#`", and add `http:@h` and `HTTPS://@h` to task 1.1's rejection list (only if CR1 resolves to (a)).

### Non-blocking notes

- Spec delta: the scenario is still titled "Startup line masks userinfo" but now asserts a refusal with no targeting line. Consider renaming (e.g. "Startup refuses a userinfo base without echoing it") so the title matches the behaviour.
- README (task 3.1): the stdio Configuration table (README.md:43-47) is Prettier-aligned and its Notes column is 78 chars wide; a longer `HELIO_API_BASE_URL` note will re-pad every row, including the `HELIO_API_TIMEOUT_SECONDS` row HEL-1912 is editing — a guaranteed conflict. Keep the new note within the current column width, or put the rule in a sentence below the table.
- Task 1.1 needles: keep each forbidden needle long enough not to occur in the fixed message (e.g. `pw` is fine, `ss` or `p` would not be — the message contains "password").
- Mutation 2.2(c) is correctly framed: with the raw `@` scan present, the parsed-field check is genuinely redundant for every probed form (tab-stripped `https://h\t@x` still has `@` in the raw authority); label it belt-and-braces in the PR as the task already says.
