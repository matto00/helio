## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 3311f85c5de30b716abcfc5d2405e4c3b4f3bf53 (the planning artifacts are untracked in the change dir).

### What I verified (with evidence)

- **Spawn guard**: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/completion-token-url-fragment/HEL-1925`.
- **The planned edit sites exist as described.**
  - `helio-mcp/src/helioApi.ts:504` mints `` `/connectors/complete?token=${encodeURIComponent(r.token)}` ``.
  - Its doc comment (lines ~478-484) names `?token=`.
  - HEL-547's region (~line 751) is untouched by the plan.
  - `ConnectorCompletionPage.tsx` reads `useSearchParams().get("token")`, and its header comment names `?token=`.
  - The route at `AppRoutes.tsx:109` is outside `ProtectedRoute`.
- **Every `?token=` reference is accounted for.** `git grep "connectors/complete"` (outside the archive) finds these:
  - `helioApi.ts`
  - `connectorHandlers.test.ts:46`
  - the page and its test
  - `e2e/hel1010…`
  - `e2e/hel1923…` (stays on legacy `?token=`, which is valid under D2; task 3.1 re-runs it)
  - the `completion-token-response.schema.json` description
  - the baseline spec text (replaced by the MODIFIED delta)
  - `pwaConfig.test.ts` and `navDestinations.test.ts` (path only, unaffected)

  `connectorHandlers.ts:76` interpolates `pending.completionUrl` verbatim, so it needs no change. No backend code mints the URL.
- **Is the fragment sent anywhere?**
  - `firebase.json` has a plain `** -> /app.html` rewrite. It has no redirect, `cleanUrls` or `trailingSlash`, so nothing redirects.
  - The inline scripts in `app.html` and `index.html` only read localStorage. The `index.html` one does `location.replace("/home")`, but that is the landing page, not the SPA route.
  - Telemetry (`features/telemetry/track.ts`) never reads `location`.
  - The only client code reading `location.hash` is `LoginPage`/`RegisterPage` returnTo, which the completion page never reaches.
  - The PWA `navigateFallbackDenylist` does not deny `/connectors/complete`, so the SW may serve the shell. That sends nothing further.
  - Referer never carries a fragment, and `strict-origin` is already in place.

  Conclusion: D1's "a fragment reaches no server" holds for this app.
- **Spec delta integrity.**
  - The MODIFIED requirement keeps all six baseline scenarios (baseline spec lines 186-214). It only replaces the exemption sentence ("…page URL … outside this requirement") with a pointer to the new requirement.
  - The ADDED requirement covers all three ACs: fragment-only mint, a seam between mint and read, and legacy links.
- **D3 soundness.**
  - react-router-dom is `^7.18.6`, and the app is wrapped in `React.StrictMode` (`main.tsx:113`).
  - A `useState` initializer survives the StrictMode effect double-run and the replace re-render.
  - A second strict-mode run of the strip effect is an idempotent replace.
  - Calling `navigate(..., {replace:true})` from `useEffect` is the supported pattern (the `activeRef` is set in a layout effect).
  - The existing lookup effect keys on `token`, which stays stable from state.
- **D5 seam.**
  - The helio-mcp tests already read `shared-test-fixtures` (`formProposalSeam.test.ts`, `runCapSeam.test.ts` and others), and `tsconfig` has `resolveJsonModule`.
  - The fixture's `completionUrl` is checked against the real `createPendingConnector` mint on one side and the real page read on the other. That is a genuine seam, not a tautology.
  - The `+ / =` token defeats both a naive split and an unencoded mint (mutation (d), plus an implicit missing-`encodeURIComponent` mutation).
- **D6 Playwright question, resolved by reading the source.** In `playwright-core/lib/server/network.js:116`, `Request` does `this._url = stripFragmentFromUrl(url)`, so `request.url()` never includes a fragment. CDP's `requestWillBeSent.request.url` excludes it too, because Chromium reports `urlFragment` separately.
- **D2 legacy decision.** Refusing a legacy link would not undo the exposure that already happened, and it would break links minted by a not-yet-redeployed or stale-dist helio-mcp. Accept-then-strip is the right call. The reasoning that "the frontend must release before the MCP redeploy" is correct: a fragment link on the old page reads `useSearchParams` and gets nothing.
- **Scope.** Share tokens, OAuth `code`/`state` and log redaction are excluded (HEL-1861). Completion routes and handlers are untouched (HEL-1924). No CI workflow change (HEL-1926). No migration.

### Verdict: CONFIRM

### Non-blocking notes

1. **The e2e must not overclaim.** Because Playwright always strips the fragment from `request.url()`, the "no request carries the token" loop proves there is no token in any **path or query**. That is the regression that matters. It cannot independently show that the fragment was not transmitted; that is a browser guarantee. The executor should state this in the spec comment and PR rather than present the e2e as proof of the fragment property.
2. **The "every request" loop needs a positive control.** Assert that the document request (`resourceType() === "document"`, pathname `/connectors/complete`) was recorded in `seen`. Otherwise a listener or filter mistake makes the loop vacuously green. In the legacy test, the document request is the one expected exception: exclude it explicitly by identity, not by a broad filter.
3. **Poll the address-bar assertion.** Use `toHaveURL` or `expect.poll` for the stripped URL (no `token` in `page.url()`), since the strip happens in an effect.
4. **Add one more mutation, (e).** Read the token from `location` on every render instead of capturing it in state. The strip then empties the token. The "form still uses the token it read" test (the lookup and submit see the fixture token after the strip) should go red.
5. **Optional: derive the e2e URL from the fixture.** The e2e builds its own fragment URL rather than deriving it from the seam fixture's format. The seam tests already cover a mint regression, so this is optional. Deriving it (fixture `completionUrl` with the fixture token swapped for the live minted one) would tie the browser proof to the mint as well.
6. **Existing test regex.** The existing no-token test matches `/missing its completion token/i`, so adding the reopen guidance won't break it. Task 1.3 should assert the new guidance text itself.
