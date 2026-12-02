## Context

helio-mcp's `createPendingConnector` (`helio-mcp/src/helioApi.ts`, the `.then` that builds `completionUrl`) returns a
relative `/connectors/complete?token=<encodeURIComponent(token)>`; the agent relays it to a human, who opens it at
their Helio app URL. `ConnectorCompletionPage.tsx` reads `useSearchParams().get("token")`. Since HEL-1010 every
backend call takes the token from a POST body and the app shell sends `Referrer-Policy: strict-origin`, so the only
remaining server-visible copy is the page request to the frontend host (Firebase Hosting in prod, Vite/static
server locally). Tokens expire after 60 minutes by default, clamped to at most 24 hours
(`ConnectorCompletionService.clampExpiry`), and are single-use.

helio-mcp is deployed separately from the frontend (owner-only `deploy-mcp.sh`; local stdio users run a built
`dist`), so the two halves of this contract will not switch at the same instant.

## Goals / Non-Goals

**Goals:**
- No HTTP request to any host carries the token in a path or query for a link helio-mcp mints after this change.
- One seam fixture pins the mint format to the reader.
- Already-issued `?token=` links keep working for their remaining lifetime.
- The token leaves the address bar and the tab's session-history entry once read.

**Non-Goals:**
- Share tokens, OAuth `code`/`state`, log redaction (HEL-1861).
- Backend changes: completion routes and their rejection handlers are untouched (HEL-1924 is editing them).
- Making helio-mcp return an absolute URL.
- Erasing the browser's global history database (not controllable from a page; see Risks).

## Decisions

### D1. Fragment `#token=`, encoded with `encodeURIComponent`, parsed with `URLSearchParams`
A fragment is never part of an HTTP request line and is never included in a `Referer`, so it reaches no server.
Format: `/connectors/complete#token=${encodeURIComponent(token)}`. The page parses
`new URLSearchParams(hash.slice(1)).get("token")` (react-router's `location.hash` includes the leading `#`).
`encodeURIComponent` encodes `+` as `%2B`, so `URLSearchParams`' `+`-as-space rule cannot corrupt a token; the seam
fixture's token deliberately contains `+`, `/` and `=` to prove the round trip.
Alternatives: a path segment (`/connectors/complete/<token>`) is sent to the server, rejected; POST-only handoff
(a form) is impossible for a link relayed through chat.

### D2. Legacy `?token=` is accepted, then stripped (not refused)
A legacy link has already sent its token to the frontend host by the time the page runs; refusing it removes no
exposure and only breaks a link the human was legitimately given. It also keeps the deploy order safe: a stale
helio-mcp (not yet redeployed, or a local stdio dist) still mints `?token=` links, which keep working. Precedence:
fragment first, then query. No sunset is coded; removing the fallback later is a follow-up decision once helio-mcp
is redeployed everywhere.

### D3. Capture once into state, then `navigate({ pathname: "/connectors/complete" }, { replace: true })`
The token is read in a `useState` initializer from `useLocation()` (so it survives the re-render the URL change
causes, and React StrictMode's dev double-mount, which preserves state). A mount effect then replaces the URL via
react-router's `navigate(..., { replace: true })` when the current location has a `token` in its hash or query, so
the router stays in sync (it calls `history.replaceState` under `BrowserRouter`). Strip only when a token was
present, and strip both the hash and the query (no other params exist on this route). The token is kept in memory
only: no `sessionStorage`/`localStorage`, which would add a new at-rest copy.
Alternative: raw `window.history.replaceState` desyncs react-router's location; rejected.

### D4. Reload after strip shows guidance, not a silent failure
After the strip, a reload has no token. The existing "This link is missing its completion token." message gains a
sentence telling the human to open the original link again (the token is still valid until used or expired, so
reopening works). Persisting the token across reloads was rejected per D3.

### D5. Seam fixture `shared-test-fixtures/connectors/completion-url.json`
`{ "token": "<token with + / =>", "completionUrl": "/connectors/complete#token=<encoded>" }`. helio-mcp's test
drives the real `createPendingConnector` with a stubbed HTTP client returning the fixture token and asserts
`completionUrl === fixture.completionUrl`; the frontend page test renders at `fixture.completionUrl` and asserts the
lookup is called with `fixture.token` exactly, and the location afterwards is `/connectors/complete` with empty
search and hash. Mirrors the existing `completion-lookup-request.json` seam pattern.

### D6. e2e proves the "no server" property in a real browser
`e2e/hel1010-completion-token-transport.spec.ts` navigates with the fragment form and records EVERY request
(`page.on("request")`, all hosts, the document request included), asserting none has the token in its URL, and that
`page.url()` holds no token after the form appears. A second test opens a legacy `?token=` link and asserts it still
completes and the address bar is stripped (the legacy page request necessarily carries the token; that is the
documented residual for already-issued links). The executor must check whether Playwright's `request.url()` of a
navigation includes the fragment; if it does, assert on the URL with the fragment removed and say so, so the
assertion is not vacuous or falsely red.

## Risks / Trade-offs

- **Browser global history**: the URL the human opened (fragment or legacy query) may still be recorded in the
  browser's own history database; `replaceState` only rewrites the tab's session-history entry. This is equal for
  both forms and not controllable by a page. Residual is bounded by single use and the 60-minute default / 24-hour
  maximum expiry.
- **Deploy order**: a fragment link opened on a frontend without this change shows "missing its completion token".
  The PR must state: release the frontend before redeploying helio-mcp.
- **Agents relaying URLs**: an agent or chat client could drop the fragment when relaying. Mitigation: the tool
  note already quotes the full URL; the missing-token message tells the human what to do.
- **Legacy acceptance has no end date**: deliberately, per D2.
- Overlap with HEL-1861 (share tokens in query params, request-URI logging) is noted, not taken on.
