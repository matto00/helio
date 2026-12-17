## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD bc6eafd4b13225a70dfd20440a708b441165914f. The planning artifacts are untracked in the change dir.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio branch=bug/test-connection-raw-error-bodies/hel-1025`.
- **Live code re-read:** `RestRequestIssuer.scala:194-213` (`issueTest`), `RestResponseReads.scala:26-29,45-58`,
  `RemoteErrorText.scala`, `PinnedPoolSettingsCache.scala:166-176` (connect 10 s, idle 30 s, 16 connections per pinned
  address), `SourceInferTestOps.scala:64-84` (`testRest`, both branches), `ConnectionTest.scala`,
  `RestRequestComposer.scala:123-129` (auth headers), `AssistantToolExecutor.scala:204` (the assistant calls
  `sourceService.testRest`), `AssistantStopMessages.scala:31-38` (reads only `ok`/`error`; no text matching),
  `TestConnectionAffordance.tsx:45-56`, `ConnectorsPage.tsx:102-116`, `application.conf` (the general
  `request-timeout` stays at Pekko's 20 s).

**Round-1 change requests, one by one:**

1. Timeout: addressed. D3a adds a 15 s `TestDeadline` raced with `pekko.pattern.after`. The spec names 15 s and
   `200` rather than `503`. D7 has a hung-server route case with a shortened deadline. The Context records the 20 s
   against 30 s reason. The 10 s connect timeout fits inside 15 s, so the connect-timeout branch can be reached. The
   race is sound with the pool: a hung request keeps one of the 16 pinned connections until the 30 s idle timeout.
   That is the same as today, and Risks accepts it.
2. DNS: addressed. The Context says the guard owns DNS. D3 has no `UnknownHostException` branch. D7 labels the
   `.invalid` case as a regression guard.
3. Probes: addressed. D7 and task 1.1 add refused, TLS, and a connect-timeout classifier guard that cites the Pekko
   source. D3 says `ConnectException` alone never means "refused".
4. Redaction: **only partly addressed.** See CR1.
5. Markup: addressed for the body. D2 drops any JSON text that contains `<` or `>`. Task 5.3 runs every D2 output
   through the guard. **A new hole opened beside it.** See CR3.
6. SQL: addressed. D4 applies `restUserFacing` only in `testRest`, on both branches, and leaves `ConnectionTest.run`
   unchanged.
7. Nested JSON: addressed. `error.message` and `errors[0].message` are covered, in a fixed order, in D2 and in the spec.
8. AC4 on the thrown path: addressed. The `connectionTestErrorText` helper serves both paths. D6 names `RestApiForm`,
   and 5.6/5.7 cover Add Source.
9. Traceable log: addressed. D5 and the spec log the host and the connector id. `RestApiConfig.connectorId` exists
   (SourceConfigs.scala:55), so the persisted path can pass it.

**New defects found against the live code:**

- **Value-based redaction misses the most common echo.** `buildAuthHeaders` sends bearer auth as
  `Authorization(OAuth2BearerToken(credentialValue))` (RestRequestComposer.scala:126). That header's value is
  `Bearer <token>`. D4a redacts "every occurrence of any request header value", so it matches only the whole string
  `Bearer <token>`. An upstream that echoes the bare token ("invalid token sk-abc...") gets through unredacted. D4a
  says it "covers every auth style (bearer, ...)", and that is false for bearer, the most common style. The planned
  echo test sends "the request's own `Authorization`/API-key value" back. If it echoes the full header value, it
  passes while this leak stays. The same gap applies to a templated custom header such as `Bearer {{token}}`
  (RestRequestComposer.scala:169). The query value is compared in decoded form (`Uri.query()`), so an upstream that
  echoes the request URL percent-encoded also escapes redaction.
- **The contract delta is incomplete.** `openspec/specs/fetch-error-envelope/spec.md` pins the old connection-test text
  in two requirements:
  - "REST remote error text is capped at the connector" (lines 95-106). Its scenario "Oversized body on a connection
    test" expects the assistant `test_connection` result to be `HTTP 500: <body>` capped at 500 code points.
  - "REST remote error body is read with a byte bound" (lines 120-157). It covers "a fetch or a connection test". Its
    scenarios "Ordinary error body unchanged" and "2xx body that is not a size failure" expect a connection test to
    fail with `HTTP <code>: <full body>` and with `Request failed`.

  This change makes all three wrong for the connection test, but the change dir only has a
  `connection-test-endpoint` delta. Once archived, the two capabilities would contradict each other.
- **The reason phrase can come from the upstream.** D2 uses "the reason phrase from Pekko's StatusCode". In
  pekko-http-core 1.1.0, `HttpResponseParser.parseStatusCode` (lines 90-98 of the sources jar in the coursier cache)
  builds `StatusCodes.custom(code, reason)` from the response's own status line for any code it does not have
  registered. A hostile or odd server can therefore put up to 64 characters of its own text into the message, for
  example `HTTP/1.1 599 <b>x</b>` or a reason that echoes the key. That text is not redacted and not checked for
  markup. It also breaks D4/5.3's claim that "every D2 output passes the guard unchanged": a `<` in the reason sends
  the whole message to the generic fallback.
- **The frontend helper fits DESIGN.md.** It is plain-language copy (§1.5), `InlineError` stays the inline renderer,
  and the toast keeps its existing channel. Importing from `features/sources/services` into `ConnectorsPage` matches
  the existing import of `testConnection` (ConnectorsPage.tsx:25). I found no DESIGN.md divergence.
- **No placeholders or scope drift.** Every AC maps to tasks. No migration and no wire-shape change.

### Verdict: REFUTE

### Change Requests

1. **Fix credential redaction (D4a, task 5.4, the echo test).** Redact the credential itself, not only whole header
   values:
   - For an `Authorization` header (typed or raw, including a templated custom header), also redact the credential
     part after the scheme: `OAuth2BearerToken.token`, and for `Basic` both the base64 blob and its decoded password.
     Alternatively, redact every whitespace-separated part of 4 or more characters in each header value.
   - Redact each query value of 4 or more characters in both its decoded and its percent-encoded form.
   - Fix the D4a sentence "covers every auth style".
   - The echo test must have the upstream echo the **bare** bearer token, the API-key header value and the
     query-parameter value, each in a JSON `message` and in an HTML body. Neither the response `error` nor the warn
     line may contain any of them.
2. **Add a `fetch-error-envelope` delta.** Add a MODIFIED delta for the two requirements at
   `openspec/specs/fetch-error-envelope/spec.md:95-157` ("REST remote error text is capped at the connector" and "REST
   remote error body is read with a byte bound"). Limit the `HTTP <code>: <body>` and `Request failed` wording to
   fetches, and point connection tests to the new `connection-test-endpoint` requirement. Rewrite or move these
   scenarios: "Oversized body on a connection test", the connection-test half of "Ordinary error body unchanged", and
   "2xx body that is not a size failure" (a test now gets D3's text). Add a task for it under Docs, and list the delta
   in proposal.md's Modified Capabilities.
3. **Do not put upstream text in through the reason phrase (D2 and the spec).** Use a reason phrase only when the code
   is registered (`StatusCodes.getForKey(code)` is defined). For any other code, name only the number. Alternatively,
   apply the same redaction and drop-on-`<`/`>` rule to the reason. Add a unit or route test with a custom status line
   (for example `599 <b>x</b>`) that shows the message has no `<` and still names `599`, and include it in the 5.3
   "passes the guard unchanged" set.

### Non-blocking notes

- D3a's race covers "connect, headers, error body prefix". It should say explicitly that it also covers the 2xx
  `countWithinLimit` read (30 s `completionTimeout`). Otherwise a slow 2xx body still yields Pekko's 503. The SSRF
  guard's DNS lookup runs synchronously before the race starts, so an unresponsive resolver can still push the total
  past 20 s. Consider starting the clock before the guard, or record that as accepted.
- The "production value is asserted by its own test" check should compare `TestDeadline` with the loaded
  `pekko.http.server.request-timeout`, not with a literal 20, so a config change cannot quietly invert them.
- A 3xx message with a long `Location` host (up to 253 characters) plus a 160-code-point JSON message can go over the
  500-code-point guard limit, and then the whole message falls back to the generic text. Cap the host, or test the
  maximum-length composition.
- Error toasts auto-dismiss after about 4 s (DESIGN.md §7). A message of about 300 characters is hard to read in that
  time. Check this during the 5.7 UI pass, and look at the toast's error-variant duration.
- `TestConnectionAffordance` is shared with `SqlTab`, so the new thrown-request fallback text also changes on the SQL
  form. That is fine because it is frontend only, but list it in the PR.
