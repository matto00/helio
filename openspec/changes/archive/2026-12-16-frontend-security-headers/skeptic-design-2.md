## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 5743ea1848e2ac52683f5492f1da7d14f9f601a8 (artifacts uncommitted).

### What I verified (with evidence)
- **Round 1 CR1 (form-action): closed.** D3 leaves the directive out with the reason, the spec requires it to be absent, and the check fails if it appears. `mcpConnectService.ts` `postDecision` confirms a real form POST to the MCP origin. `default-src` does not cover form submission, so nothing replaces it silently. With no directive, the browser test of the redirect hop (CR1 b) is no longer needed. The other MCP request, `fetch(origin/oauth/pending)`, is covered by `connect-src`, and the deploy check now requires that origin.
- **Round 1 CR2 (Referer wording): closed.** The scenario now says no path or query in any `Referer`, and none at all after mount. That matches the `strict-origin` meta at `app.html` line 6 and can be tested.
- **Round 1 notes:** 1-7 are all taken into D3, D4, D7, D9 and D10. Note 8 needed no change.
- **D1/D2:** `superstatic-headers.ts` applies all matches in order with `setHeader`, on the request pathname without query. The global block goes first, so `/verify-email` and the new token blocks win, and the `/connect/**` block repeats the global values. No path becomes weaker.
- **D4:** `AppRoutes.tsx` and every reader of `location.search`/`hash` give the same four token pages. `/connect/mcp` is handled on purpose. The existing hook uses `useEffect`; the design's layout effect does run before the pages' request effects.
- **D5:** the live denylist in `pwaConfig.ts` already has this shape for `/verify-email` and `/connect/`.
- **D6/D7:** `headerRuleMatches` is in `check-landing-build.mjs` and handles `source` and `regex`. `e2e-prod-build` serves `dist` with `vite preview`, and its project blocks service workers, which D7 now handles.
- **D8:** in `ApiRoutesTree.scala`, `corsRejectionHandler` and `cors(...)` are outermost, so a sibling route before them avoids the `Origin: null` rejection, CSRF, the general limiter and authentication. The file is 384 lines, so it has room for the mount.
- **D9:** `LogstashEncoder` includes MDC by default, so the fields reach Cloud Logging. Every value is from a fixed set or a rebuilt origin.
- **D10:** `cd-frontend.yml` has Build, then the image push, then the deploy; the planned check position works.

### Verdict: CONFIRM

### Non-blocking notes
1. The per-IP policy (60 per 60 s) equals the instance budget (60 lines per minute). One sender can then still use the whole budget, so the last risk in `design.md` does not end when HEL-837 lands; and a flood from one address gets 429 from the 61st report, so it never triggers the budget-reached line. Use a clearly lower per-IP number (for example 20), and write the flood test with several addresses.
2. D4 says adding HEL-1716's page changes "no other file". A new route also needs `route-patterns.json` and the Scala list (D9). The tests catch it; correct the sentence.
3. The `plain` log format prints only `%msg`, so a lane or CI backend shows `csp_violation` with no fields. For task 5.2 run that backend with `LOG_FORMAT=json`, or use another observable.
4. `verifyEmailHeaders.test.ts` also asserts that the dev plugin sends nothing for `/home` (`toEqual({})`). Sending the global Referrer-Policy in dev changes that assertion; it is an intended change, so say so in the PR.
