## Context

See proposal.md (Why). Ground truth on main at bbd25d47c (premise validation, `.concertino/runs/HEL-1861/evidence/`):

- The only in-process sink that writes a request URI is `api/http/TopLevelErrorHandlers.scala:47`
  (`log.error(s"Unhandled exception evaluating ${req.method.value} ${req.uri}", ex)`). No `logRequest`,
  `logRequestResult` or access-log directive exists; `TraceContextDirective` puts only a trace id into MDC;
  `logback.xml` logs `%msg` (plain) or the JSON encoder (prod).
- `PublicDashboardRoutes.scala` reads `"token".optional` from the query on 9 routes and passes it to
  `AclDirective.authorizeResourceWithSharing(..., shareToken)`.
- Frontend senders of `params: { token }`: `features/dashboards/services/publicDashboardService.ts` (6 sites),
  `features/panels/insight/insightService.ts`, `features/panels/history/outputHistoryService.ts`,
  `features/panels/provenance/provenanceService.ts`. The page reads `?token=` in `PublicDashboardViewerPage.tsx`.
- Connector completion tokens already travel in POST bodies (HEL-1010) and the page uses `#token=` (HEL-1925);
  `CompletionTokenNoLogSinkSpec` guards them over the real `ApiRoutes` tree with a root logback appender.
- OAuth `code`/`state` arrive on Google's redirect to `/api/auth/google/callback` (`OAuthRoutes.scala:117`), so
  their transport is set by the authorization-code redirect; only logging can change. `OAuthRoutes` itself logs a
  static message plus the exception (line 170).
- CORS: `ApiRoutesServiceWiring.corsSettings` overrides origins and methods only, so allowed headers stay at
  pekko-http-cors's default (any). The app shell sets `Referrer-Policy: strict-origin` (`frontend/app.html`).

## Goals / Non-Goals

**Goals:** no capability value in any application log event; share viewer API calls carry the token in a header;
a mutation-proven guard over the real route tree.

**Non-Goals:** see proposal.md. Also: no change to `AuthService.scala`, `AuthRoutes.scala`, `ServiceError.scala`,
`ServiceResponse.scala` or auth error schemas/fixtures (HEL-499 is editing them). No change to the share link format.

## Decisions

**D1. One log-safe URI renderer, names kept, every value masked.** A small object in `api/http` (e.g.
`LogSafeUri.render(method, uri)`) returns `METHOD /path` plus `?name=<mask>&...` when a query exists, using a fixed
mask string. `TopLevelErrorHandlers` uses it. Alternatives: path only (AC allows it, but loses which parameters a
failing request carried, useful for triage); a denylist of `token`/`code`/`state` (fails open on the next
capability parameter someone adds). Masking every value fails closed and also keeps user filter values out of logs.
The renderer SHALL never throw: it runs inside `topLevelExceptionHandler`, and a throw there falls through to
Pekko's default handler outside `cors`, which may log the parse error (echoing the raw query) and drops CORS
headers. It works on the raw query string, and if parsing fails for any reason (e.g. `token=%zz`, a bare `&`, a
value with no `=`) it renders the whole query as one mask (`?<mask>`). Unit cases cover those inputs.

**D2. Share token from header first, query second, in one directive.** A directive in `api/http` (e.g.
`ShareTokenDirective.shareToken: Directive1[Option[String]]`) reads `X-Share-Token` (empty = absent), else the
`token` query parameter. Every one of the 9 `"token".optional` sites in `PublicDashboardRoutes` uses it; the other
`parameters(...)` lists lose only `"token".optional`. The header is read only by these routes. The query fallback
stays: the spec names `token` as published contract (embeds, existing links, cached old bundles). Header name
`X-Share-Token`: additive and non-breaking, self-approved (Planner Notes).

**D3. One header name, shared as a seam fixture.** `shared-test-fixtures/share-token-header/header.json` holds the
header name. The backend route spec and the frontend helper's jest test both read it, so client and server cannot
drift on the wire. The frontend has one helper (e.g. `shareTokenHeaders(token)` in
`features/dashboards/services/`) returning the axios config used by every sender listed in Context; a `token` of
`undefined` adds no `headers` key at all (authenticated owner reads and their existing assertions are unchanged).

**D4. The guard drives the real tree, forces the exception path, and scans everything captured.** A new spec
(e.g. `CapabilityTokenNoLogSinkSpec`, beside `CompletionTokenNoLogSinkSpec` and following its harness: root
appender, every logger forced to `ALL`, `pekko.loglevel = DEBUG`) sends canary values through:
share token in the query and in the header on public routes (success, unknown-token `404`, and a forced unhandled
exception via an injected throwing dependency so `TopLevelErrorHandlers` logs), and OAuth `code`/`state` on the
callback with a forced exception reaching the top-level handler. It also re-sends completion-token canaries in
bodies, so one guard covers all three capabilities. Assertion over each event's formatted message, arguments,
MDC map and throwable text: no canary appears, and no `(token|code|state)=` is followed by anything but the mask.
At least one captured event per forced exception must exist (a guard that captured nothing is vacuous: assert the
handler's line was actually captured). Mutation: revert D1 (log raw `req.uri`) → red, recorded and committed.
Header canaries go through the forced-exception case too. The OAuth callback has no injection point
(`OAuthStateRepository` is built in `ApiRoutesCoreWiring.scala:223`), but a failed `validateCsrfState` future reaches
`topLevelExceptionHandler` via `onSuccess`; the executor probes a real-tree way to make it fail (e.g. a `state` value
the database driver rejects) before relying on it. A test-only route is never an acceptable substitute; if no
real path forces the handler for a route, the executor stops and reports rather than inventing one.

**D5a. Existing tests that assert the query token are rewritten as a contract change.** Six jest files assert
`params: { token }` today and change to the header shape: `dashboardService.shared.test.ts`,
`publicDashboardService.{grantee,layout,outputMeta}.test.ts`, `insightService.test.ts` and `outputHistoryService.test.ts`.
The six `PublicDashboardViewerPage.*.test.tsx` files and `ProvenanceTrigger.comparedWith.test.tsx` mock the service
module and assert only the token argument passed to it, so they are unchanged. The assertions change because the wire
contract changes (this ticket's AC2), not to make a failing test pass; the PR lists them under that heading. No other
existing test or fixture is edited to get green.

**D5. Client proof.** Jest per sender asserts the header is set and `params` holds no `token`. One Playwright spec
opens the viewer at `?token=<test token>` and asserts every `/api/` request carries the header and no `/api/`
request URL contains `token=`. Mutations: one service reverted to `params: { token }` → jest red; header/query
precedence swapped in D2 → backend route spec red.

**D6. Docs.** CLAUDE.md lines that literally name `?token=` on public routes (the form-schema and public insight
lines) say header first, query fallback. Spec deltas: `public-dashboards` (the contract), `metric-history-delta-ui`
("Public delta" scenario named `history?token=`) and `insight-render-store` ("Public insight read" named the
`?token=` parameter). `ask-your-data/spec.md:25` ("with or without `?token=`", about the ask route refusing share
tokens) and `connectors/connector-completion-token` (completion page, not a share call) stay true and are unchanged;
`public-dashboards/spec.md:73` is kept by the delta (query fallback still works). Archived specs are history.

## Risks / Trade-offs

- [Page URL `?token=` still reaches the frontend host's request logs and browser history] → documented residual
  in the PR; changing the link format is out of scope (no prod/hosting access to verify host logging).
- [Cloud Run request logs record full API URLs] → the viewer stops sending query tokens; embeds and old links using
  the query fallback still put it there. Documented residual; not fixable in-repo.
- [Pekko server-level logging of an unparseable request line, outside route evaluation] → outside the guard's
  reach (no socket in a route test), stated in the guard's header like the completion spec does.
- [A capability in an exception message raised deeper down] → the guard scans throwable text, covering the paths
  it drives; it cannot prove paths it does not drive.
- [CORS preflight rejects the custom header in prod] → a route test sends a preflight from an allowed origin with
  `Access-Control-Request-Headers: x-share-token` and asserts it is allowed.

## Migration Plan

Additive: the server accepts both shapes, so deploy order does not matter and rollback is a revert.

## Planner Notes

- Self-approved: header name `X-Share-Token`; keeping the server query fallback (published contract per the
  existing spec); masking all query values rather than a denylist.
- Driver claim verified: OAuth `code`/`state` cannot move to a header (redirect transport); fix is redaction.
- HEL-616 (connector config interpolation) is adjacent and untouched.
