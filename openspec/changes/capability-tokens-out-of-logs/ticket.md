# HEL-1861: Keep capability tokens (share, connector completion, OAuth code) out of URLs and logs

## Description

Found in the Nov 24 pre-release security review.

### Why

* `api/TopLevelErrorHandlers.scala:45` logs the full `req.uri`, query string included. (Now `api/http/TopLevelErrorHandlers.scala:47` on main.)
* Share tokens (`api/routes/dashboards/PublicDashboardRoutes.scala:105,141,179,197`), connector completion tokens (`ConnectorCompletionRoutes.scala:42`) and OAuth `code`/`state` (`OAuthRoutes.scala:115`) travel as query parameters.
* Any unhandled exception on those routes writes a live capability into Cloud Logging. Cloud Run request logs likely record full URLs too (inferred).

## Acceptance criteria

- [ ] AC1: Error and request logs record `uri.path` only, or redact known token parameters.
- [ ] AC2: Share-page API calls send the token in a header instead of `?token=`, keeping a query fallback only for the initial page URL.
- [ ] AC3: A guard test fails if a logged line contains a token-shaped value. Can extend HEL-616 and HEL-1010.

## Premise validation (orchestrator, 2026-12-05)

See `.concertino/runs/HEL-1861/evidence/premise-validation.md`. Verdict: minor-staleness.
- Connector completion token: already off the query string (HEL-1010: POST body; HEL-1925: page URL `#token=`), with `CompletionTokenNoLogSinkSpec` guarding it. Nothing to move; the AC3 guard should cover it alongside the others.
- OAuth `code`/`state`: arrive on Google's redirect to the callback (`OAuthRoutes.scala:117`), so transport cannot change; redaction in logs is the fix.
- The only in-process URI log sink found is `TopLevelErrorHandlers.scala:47`. No request/access-log directive exists.
- Share tokens: 9 public routes read `token` from the query; frontend senders in `publicDashboardService.ts`, `insightService.ts`, `outputHistoryService.ts`, `provenanceService.ts`.

## Driver brief (claims to verify, owner ruling 2026-12-05 queued this ticket)

- Server keeps the `?token=` query fallback on the public API routes working for existing clients/links; the share viewer's API calls move to a header.
- Cloud Run / Firebase Hosting request logs are out of reach in-repo (no prod/gcloud access): the page-URL `?token=` reaching platform request logs is a documented residual in the PR, not a filed follow-up.
- The AC3 guard must be failable by mutation (revert the redaction → red) and cover the real logging path, not a helper in isolation.
- CLAUDE.md lines naming `?token=` on public routes are updated to match shipped behaviour.
- Avoid `services/auth/AuthService.scala`, `api/routes/auth/AuthRoutes.scala`, `services/ServiceError.scala`, `api/routes/ServiceResponse.scala` and the auth error schema/fixtures (HEL-499 is editing them).
