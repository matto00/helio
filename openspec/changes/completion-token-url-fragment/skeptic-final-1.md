## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: fdd99ebde8210e80582b970b3d250cb303c316e2. Base resolved live with resolve-review-base.sh: 3311f85c5de30b716abcfc5d2405e4c3b4f3bf53.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio branch=bug/completion-token-url-fragment/HEL-1925`.
- **Diff read in full** (`git diff 3311f85c5...HEAD`). The code change consists of:
  - `helioApi.ts:505` mints `#token=`.
  - `ConnectorCompletionPage.tsx`: fragment-first, query-fallback read into `useState`, plus a strip via `navigate(..., {replace:true})`.
  - The seam fixture, the seam test, the page tests, the e2e, and the schema description.
  - No backend change, no sibling-lane files. `helio-mcp/src/types.ts` is untouched, and correctly so: it never named `?token=`.
- **Green, re-run fresh:**
  - Root jest `completionUrlSeam.test.ts` + `connectorHandlers.test.ts`: 13/13. Output in `.concertino/scratch/HEL-1925/skeptic-green-mcp.txt`.
  - Frontend `ConnectorCompletionPage` tests: 11/11. Output in `.concertino/scratch/HEL-1925/skeptic-green-page.txt`.
  - e2e `hel1010` + `hel1923`, dev project, 2 workers, lane DB `helio_hel1925`: 4/4. Output in `.concertino/scratch/HEL-1925/skeptic-e2e-green.txt`.
- **Red, verified myself rather than taken from the committed .txt.** I checked out main's `helioApi.ts` and `ConnectorCompletionPage.tsx` with the new tests kept, then restored; the tree was clean afterwards.
  - Seam: 2/2 fail. Expected `#token=seam%2B...`, received `?token=seam%2B...`.
  - Page: 5 of 11 fail.
  - e2e against main's page: 2/2 fail. The fragment test never reaches the form, and the legacy test reports "address bar still carries the token".
  - The red is real.
- **AC1 (no token in any path or query to any server):** met for a link opened in a fresh load. The e2e records all requests on all hosts. It has a document-request positive control and states honestly that Playwright strips fragments from `request.url()`.
- **AC2 (seam):** met. The shared fixture contains `+ / =`, is asserted against the real `createPendingConnector`, and is rendered through the real page with an exact-token lookup assertion.
- **AC3 (issued links keep working):** met for legacy `?token=` links. The unit test and the e2e both pass.
- **UI (copy change only, `auth-card__subtitle`):** a fresh load of a bogus fragment token renders the existing invalid-token alert. Screenshot ref: `/home/matt/Development/helio/.concertino/runs/HEL-1925/evidence/.concertino/scratch/HEL-1925/skeptic-bogus-fresh.png`. No new styling and no token concerns.

### Defect found: a fragment link opened in a tab already on `/connectors/complete` is silently discarded

Reproduced twice on the running app (port 7357, lane DB). The second run was deterministic:

1. `page.goto('/connectors/complete')`. The page shows "This link is missing its completion token. Open the original link again." I set `window.__skepticMarker`.
2. `page.goto('/connectors/complete#token=bogus-skeptic-token-2')`.
3. Result after 2 s: `{marker: "same-document", url: ".../connectors/complete", text: "...missing its completion token. Open the original link again.", lookups: 0}`.
   - The marker survived, so the page did not reload.
   - The fragment was stripped from the URL.
   - No lookup request was made.
   - The page still says the token is missing.

   Screenshot of the same state from my first, accidental hit: `/home/matt/Development/helio/.concertino/runs/HEL-1925/evidence/.concertino/scratch/HEL-1925/skeptic-bogus-fragment.png`. The control is a load from `about:blank`, which shows the invalid-token alert, so the token is read on a fresh load (`skeptic-bogus-fresh.png`).

**Root cause, from the code** (`ConnectorCompletionPage.tsx:51-56`):
- `token` is captured only by the `useState` initializer at mount.
- `carriesToken` is recomputed on every render, and the strip effect fires whenever the location carries a token.
- A navigation that differs only in its fragment is a same-document navigation (no reload, no remount). So the strip effect sees the new token and removes it from the URL, but `token` stays `""`.

This is a regression from main. Main's `useSearchParams` re-read on every render, and a query change forces a full load anyway.

**Why this matters, not just as an edge case:**
- The change's own D4 guidance is "Open the original link again", shown exactly when the tab is already on the bare `/connectors/complete`, for example after a reload.
- If the human pastes the original link into that same tab, the browser does a fragment navigation and the link fails again. It also erases its own token from the address bar, so there is nothing left to retry from.
- The spec scenario "A page with no token asks for the original link" therefore promises a recovery path that does not work in the same tab.
- No test covers an in-app navigation to a token-bearing location after mount. Mutation (e) tested the opposite direction.

### Verdict: REFUTE

### Change Requests

1. **`frontend/src/features/connectors/ui/ConnectorCompletionPage.tsx:51-56`: adopt a token that arrives after mount.** When the current location carries a token, the page must take it into state before or while it strips, instead of discarding it.
   - Possible fixes:
     - Make `token` settable, and in the strip effect call `setToken(tokenFromLocation(location))` and then `navigate(...)`, keyed on the location's token value rather than a boolean.
     - Or key the page on the incoming token.
   - When the token changes:
     - Reset `shape` to `loading` and `submitStatus`/`credential` to their initial values.
     - Make sure the lookup effect re-runs for the new token. It already depends on `[token]`.
   - Keep the properties that exist today: in memory only, and the token survives the strip.
2. **Add a regression test in `ConnectorCompletionPage.test.tsx`.**
   - Render at bare `/connectors/complete`, then navigate in-router to `completionUrlFixture.completionUrl`. For example, use a test-only `useNavigate` trigger, or a `MemoryRouter` with a probe that pushes the location.
   - Assert that `getShapeMock` is called with `completionUrlFixture.token` and that the location ends with an empty search and hash.
   - The test must be red on the current HEAD. Record that red run as `.txt`.
   - Optionally, add an e2e step to `hel1010-completion-token-transport.spec.ts` covering the same case: `goto` the bare path, then `goto` the fragment link, and expect the form to appear.
3. **Spec delta:** add a scenario under "The completion page URL carries the token only in its fragment": a fragment link opened in a tab already showing the completion page is read, not discarded.

### Non-blocking notes

- `tokenFromLocation`: `#token=` (an empty value) returns `""` through `??`, so the query fallback is skipped. `||` would make it total. This is cosmetic.
- The evaluator's Phase 3 line "A bogus fragment token shows the 'invalid or has expired' alert" holds only for a fresh document load. Its unhappy-path probe did not exercise the same-tab case.
- The PR body must state:
  - the deploy order: frontend release before the owner-only `deploy-mcp.sh`;
  - the HEL-1861 overlap;
  - that `openspec/specs/.../spec.md:183` is updated at archive.
- No gate defect regarding mtime evidence: no claim here rests on mtime ordering.
