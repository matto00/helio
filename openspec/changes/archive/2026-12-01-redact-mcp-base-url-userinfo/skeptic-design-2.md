## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD d3c82435a0902f3c4b1f7769c095b63aaad15ab3. The change dir is untracked; the artifacts were read as they stand on disk.

### What I verified (with evidence)

- **Spawn guard**: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/redact-mcp-base-url-userinfo/HEL-1904`.
- **Round-1 CR1 (layer isolation) is addressed.** D4 now names a direct `HelioApiError` constructor test, and D7 lists
  mutations (a)-(g), each with the test meant to catch it. I traced (d) against the code. `httpClient.ts:454-460` builds
  the network-failure message from `${this.baseUrl}` (raw) plus the fetch cause text, and the cause text embeds the
  serialized request URL. With the second fixture, D4 scrubs only the serialized `ops:p%40ss%7Cw%3Brd@`. If D5 is
  reverted, the raw `ops:p@ss|w;rd@` stays in the message, so the test goes red. (c) goes red through the cause text.
  (e) is a `deps.warn` line that D4 does not touch (`httpClient.ts:384-387`). Each layer can be proven on its own.
- **Round-1 CR2 (normalization) is addressed.** The design states the raw/serialized split, D7 adds
  `https://ops:p@ss|w;rd@H.Example:8443/helio`, and the leak list includes the raw and serialized forms.
- **Round-1 non-blocking notes are all folded in**: the `context.ts`/`unhandledRejectionGuard.ts` sinks, the idempotency
  GUARD, the `layoutPreconditionSeam.ts` non-goal, and the email over-masking risk.
- **Site table re-checked.** I grepped `baseUrl|apiBaseUrl` and `err.url|.url}` across `helio-mcp/src`. The only raw sinks
  are `index.ts:45`, `httpClient.ts:385`, `httpClient.ts:457` and `HelioApiError.url`, which matches the table.
  `oauth/familyClient.ts:99-113` and `oauth/patCheck.ts:25-40` also fetch a URL built from the base, but they return only
  `err.name` or a status enum. Neither leaks, and the table does not list either one (nit).
- **Startup child-process test is feasible.** `index.ts:41-46` loads the config, constructs the client and writes the
  line before `server.connect`. Nothing touches the network at startup.
- **D8 labels exist**: `requestUrl.test.ts:61` (RED-FIRST) and `:68` ("passes on the regex form too").
- **Validator-accepted URL shapes (new probe, `.concertino/scratch/HEL-1904/probe2.mjs`, Node 22).**
  `validateApiBaseUrl` (`config.ts:29-48`) accepts any value `new URL` parses with an http(s) scheme and no `?`/`#`. WHATWG
  ignores slashes after a special scheme, so each of these parses as `https://ops:pw@h.example/helio`, with
  `username=ops` and `password=pw`:
  `https:ops:pw@h.example/helio`, `https:/ops:pw@h.example/helio`, `https:///ops:pw@h.example/helio`,
  `https:\\ops:pw@h.example/helio`. All four are accepted as `HELIO_API_BASE_URL`.
- **Relative `url` arguments exist.** `helioApi.ts:292-296` and `:331-335` construct `HelioApiError(404, "/api/dashboards/<id>" | "/api/data-sources/<id>", ...)`.
  These are relative paths, not request URLs.

### Verdict: REFUTE

### Change Requests

1. **The D3 raw-text scan cannot find the userinfo in base URLs that the validator accepts, so they leak.** D3 defines
   authority as "text after `//` up to the first `/`, `\`, `?` or `#`".
   - For `https:ops:pw@h.example/helio` and `https:\\ops:pw@h.example/helio`, there is no `//` in the text.
   - For `https:///ops:pw@h.example/helio`, the text after `//` begins with `/`, so the authority is empty.
   - In each case `new URL` reports a non-empty username, so the "verbatim" branch is skipped. D3 then says nothing about
     what happens when no `@` is found. A literal implementation prints `ops:pw` on the startup line (D6) and in the
     network-failure message (D5 masks the raw base with this same helper).

   That breaks the spec's SHALL NOT and D3's own promise that a value is never printed raw with userinfo. Revise D3 so the
   scan matches WHATWG:
   - After the scheme's `:`, skip any run of `/` and `\`, then take the authority up to the next `/`, `\`, `?` or `#`,
     and the userinfo up to the last `@` in it.
   - Add a backstop. If `new URL` reports a non-empty username or password but the scan finds no `@`, return a
     reconstructed `${protocol}//***@${host}${pathname}` and never the input.

   Add these four shapes to the D7 GUARD list and to at least one red or mutation case, for example the startup test
   with `https:///ops:pw@…`.

2. **D4's premise "its `url` argument is always the request URL actually passed to fetch" is false.**
   `helioApi.ts:292` and `:331` pass relative paths such as `/api/dashboards/<id>`. State in D3/D4 that input with no
   scheme or authority, including a relative path, is returned verbatim by `maskUrlUserinfo`. For such input,
   `scrubUrlUserinfo` must be a no-op, and the scan must not read a `-1` index from `indexOf("//")`. Add a GUARD case
   (`/api/dashboards/abc@x` returns unchanged) so a careless scan cannot mangle these 404 errors.

### Non-blocking notes

- Mutation (g) (first `@` instead of last) leaves `ss|w;rd@H.Example` in the output. That output contains none of the
  four D7 leak tokens (`s3cretPW`, `p@ss|w;rd`, `p%40ss%7Cw%3Brd`, `ops:`). (g) is caught only if the startup test
  asserts the exact masked line. Make the exact-line assertion explicit in D7, or add the fragment `ss|w;rd` to the
  leak list.
- Add `oauth/familyClient.ts` and `oauth/patCheck.ts` to the "Not affected" list (they print only `err.name` or a
  status enum). That keeps the table exhaustive for the next reader.
- With a real Node `fetch`, the 429 and non-2xx paths are unreachable for a base URL with userinfo, because fetch
  refuses the URL first. The masking there is defensive and is exercised only by fake-fetch tests. That is fine, but
  worth one sentence in the design so nobody reads the 429 test as a reproduction of a live leak.
