package com.helio.api

import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.{Directives, Route}
import org.apache.pekko.stream.{Materializer, SystemMaterializer}
import com.helio.api.http._
import com.helio.api.routes.agents._
import com.helio.api.routes.alerts._
import com.helio.api.routes.assistant._
import com.helio.api.routes.audit._
import com.helio.api.routes.auth._
import com.helio.api.routes.dashboards._
import com.helio.api.routes.folders.ResourceFolderRoutes
import com.helio.api.routes.home.HomeSummaryRoutes
import com.helio.api.routes.hooks._
import com.helio.api.routes.panels._
import com.helio.api.routes.patchsets._
import com.helio.api.routes.pipelines._
import com.helio.api.routes.firstrun.FirstRunRoutes
import com.helio.api.routes.proposals._
import com.helio.api.routes.sources._
import com.helio.api.routes.workspace._
import com.helio.domain.connectors.SchemaUnits
import com.helio.domain.model.DashboardId
import com.helio.services.pipelines.draftpreview.DraftPreviewConfig
import com.helio.services.pipelines.PipelineRunGuardConfig
import com.helio.services.assistant.ProposalApplyHooks
import com.helio.domain.history.PayloadHistoryConfig
import com.helio.services.telemetry.ProductTelemetryConfig
import com.helio.api.routes.telemetry.ProductEventRoutes
import com.helio.api.routes.admin.AdminUsageRoutes
import com.helio.api.routes.testhooks.TestHookRoutes
import com.helio.api.routes.security.CspReportRoutes
import com.helio.services.security.CspReportLogger
import com.helio.infrastructure.persistence.auth.{UserPreferenceRepository, UserRepository}
import com.helio.infrastructure.persistence.pipelines.PipelineRepository
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import scala.collection.mutable.ListBuffer
import scala.concurrent.Future
import scala.util.{Failure, Success}
import org.slf4j.Logger
import scala.concurrent.ExecutionContextExecutor
import scala.concurrent.duration.FiniteDuration
import org.apache.pekko.http.cors.scaladsl.CorsDirectives._

/** HEL-1983: the `ApiRoutes` route tree, moved verbatim out of `ApiRoutes` (the `routes` expression is the base text,
 *  unchanged and in the same position relative to the wiring it reads). `ApiRoutes.routes` is the one instance of it. */
private[api] final class ApiRoutesTree(
    core: ApiRoutesCoreWiring,
    pipelines: ApiRoutesPipelineWiring,
    services: ApiRoutesServiceWiring,
    dashboardRepo: DashboardRepository,
    panelRepo: PanelRepository,
    dataSourceRepo: DataSourceRepository,
    userRepo: UserRepository,
    userPreferenceRepo: UserPreferenceRepository,
    pipelineRepo: PipelineRepository,
    pipelineRunGuardConfig: PipelineRunGuardConfig,
    productTelemetryConfig: ProductTelemetryConfig,
    payloadHistoryConfig: PayloadHistoryConfig,
    draftPreviewConfig: DraftPreviewConfig,
    converseRequestTimeout: FiniteDuration,
    proposalApplyHooks: ProposalApplyHooks,
    schemaUnits: SchemaUnits,
    log: Logger
)(implicit system: ActorSystem[_])
    extends Directives
    with JsonProtocols {

  import core._
  import pipelines._
  import services._

  private implicit val ec: ExecutionContextExecutor = system.executionContext
  private implicit val mat: Materializer = SystemMaterializer(system).materializer

  private val assistantRoutes = new AssistantRouteGroup(
    pipelines, services, dashboardRepo, pipelineRepo, userPreferenceRepo, converseRequestTimeout, proposalApplyHooks, schemaUnits
  )
  // HEL-2276: one per tree (it holds the per-account limits); it also builds the Output and Pipeline routes mounted below.
  private val runRoutes = new DashboardRunRouteGroup(core, pipelines, pipelineRepo, payloadHistoryConfig, schemaUnits)

  // HEL-750: no ExceptionHandler/RejectionHandler was registered anywhere in the
  // backend before this. Pekko's default handling for an unhandled exception or
  // rejection runs OUTSIDE the `cors(corsSettings) { ... }` scope below (it's applied
  // by the server binding, wrapping the route this class exposes), so the resulting
  // failure response reached the client with no CORS headers at all -- surfacing to a
  // browser as a confusing "CORS Missing Allow Origin" error instead of a clean 5xx.
  // Registering `TopLevelErrorHandlers.topLevelExceptionHandler`/`topLevelRejectionHandler`
  // immediately inside `cors(corsSettings)` guarantees `cors()` always sees the final
  // response and attaches headers to it, regardless of how the request fails.
  // `TopLevelErrorHandlers.corsRejectionHandler` wraps `cors(corsSettings)` from the
  // OUTSIDE (fold-in, design.md D6) -- the only placement that can catch the
  // `CorsRejection` `cors()` itself raises for a disallowed `Origin`, since that
  // rejection is minted before control ever reaches the pair registered inside it.
  // See `TopLevelErrorHandlers.scala` for the handlers themselves (extracted, design.md D5).

  // HEL-1859 D8: the browser's no-cors CSP report POST is mounted BEFORE (outside) `cors(...)`: from a `no-referrer` page it
  // carries `Origin: null`, which `cors` rejects, and it never needs a cookie, CSRF header, the `/api` limiter or a session.
  // Task 4.4: its own per-address budget (`csp_report`, `CSP_REPORT_IP_LIMIT`), counted before the body is looked at.
  private val cspReportRoutes =
    new CspReportRoutes(new CspReportLogger(() => System.currentTimeMillis()), clientIpLimiter, clientIp.config.cspReport)

  val routes: Route =
    handleRejections(TopLevelErrorHandlers.corsRejectionHandler) {
    cspReportRoutes.routes ~
    cors(corsSettings) {
      handleExceptions(TopLevelErrorHandlers.topLevelExceptionHandler) {
      handleRejections(TopLevelErrorHandlers.topLevelRejectionHandler) {
      traceContext.withTraceContext {
      // HEL-604: ahead of `/api` on purpose: the delivery endpoint takes no session, CSRF header, access token or general limiter.
      webhookIngestRoutes.routes ~ health.routes ~
        pathPrefix("api") {
          // HEL-287 D4: custom-header CSRF check for every non-GET request
          // that carries the session cookie. Applied once, ahead of the
          // public/authenticated split below, so it covers `logout` (moved
          // into the authenticated tree) uniformly; register/login exempt
          // themselves naturally since no cookie exists yet on the request
          // that is about to mint one.
          authDirectives.requireCsrfHeader {
            // HEL-495 design.md D4: the outermost directive inside requireCsrfHeader,
            // wrapping confineScopedToken (and everything beneath it) in its entirety
            // so every request under /api — regardless of which of the three
            // downstream auth branches ultimately handles it — is counted against its
            // rate-limit bucket before any auth-confinement or route logic runs.
            // HEL-2093: when (and only when) the e2e test hooks are enabled, the reset route is exempt too, so a caller whose
            // bucket is exhausted can still empty it. Disabled: that request is counted like any other, before its 404.
            // HEL-837: every `/api` request, signed in or not, reports its chain length to the topology monitor first.
            clientIpLimiter.observe {
            rateLimitDirective.rateLimit(exempt = ctx =>
              DraftPreviewRoutes.isDraftPreviewRequest(ctx) || (testHooksConfig.enabled && TestHookRoutes.isResetRequest(ctx))
            ) {
            // HEL-369 design.md Decision 2: the single confinement chokepoint
            // for scoped tokens, wrapping the ENTIRE three-way branch split
            // below (pathPrefix("auth") / optionalAuthenticate / authenticate).
            // Placed here — between requireCsrfHeader and the concat — so no
            // branch (present or future) ever gets a chance to independently
            // resolve a scoped token's identity before this directive has
            // confined it to /api/hooks/*. See AuthDirectives.confineScopedToken's
            // scaladoc for the full resolution walkthrough and why a round-1
            // design that applied this only inside the `authenticate` branch
            // was rejected (it left optionalAuthenticate's identical
            // token-resolution chain unconfined).
            authDirectives.confineScopedToken { tokenScope =>
            concat(
              // HEL-702: mfaRoutesOpt's public verifyRoute (POST
              // /api/auth/mfa/verify) sits alongside auth.routes/oauth.routes
              // — like register/login/the OAuth callback, no session cookie
              // exists on this request yet, so requireCsrfHeader above is
              // naturally inert.
              pathPrefix("auth") { concat(auth.routes, oauth.routes, mfaRoutesOpt.fold(reject: Route)(_.verifyRoute), emailVerificationRoutes.confirmRoute, passwordResetRoutes.routes) },
              // HEL-492 D2a: the Google Sheets OAuth callback, on its EXACT path only, with its own redirecting identity (a stale
              // cookie is a redirect, not the JSON 401 `authenticate` / `optionalAuthenticate` would answer to a browser navigation).
              googleSheetsWiring.routes.callback(authDirectives),
              // HEL-2257: the Twitch OAuth callback, on its exact path only, with the same redirecting identity.
              twitch.routes.callback(authDirectives),
              connectorSignIn.routes.callback(authDirectives), // HEL-2275: the same, for a Connector's sign-in.
              // HEL-955 design.md D5 / HEL-1923: the connector completion routes, so an unauthenticated human (or one
              // whose browser holds a stale session cookie) can complete a pending Connector out-of-band, while a VALID
              // session is still checked against ownership inside the service. Mounted ahead of
              // optionalAuthenticate, which would `401` a present-but-unresolvable credential before the completion
              // token is even read. The gate MUST be the non-consuming pathPrefixTest: the routes match the full
              // path("connectors" / "completion" ...) themselves. Still behind rate-limiting and CSRF (both wrap this
              // whole branch already); any non-matching request under the prefix falls through to the branches below.
              pathPrefixTest("connectors" / "completion") {
                authDirectives.completionIdentity { userOpt =>
                  new ConnectorCompletionRoutes(connectorCompletionService, userOpt, connectorSignIn.redirectAddress).routes
                }
              },
              authDirectives.optionalAuthenticate { userOpt =>
                concat(
                  new PublicDashboardRoutes(panelRepo, aclDirective, userOpt, outputRepo, Option(pipelineRepo), Some(nodeSnapshotRepo), provenanceServiceOpt, Some(outputHistoryService), Some(outputInsightReadService), Some(dashboardRepo), Some(dataSourceRepo)).routes,
                  imageUploadServiceOpt.fold(reject: Route)(svc => new PublicUploadRoutes(svc).routes)
                )
              },
              authDirectives.authenticate { authenticatedUser =>
                concat(
                  // POST /api/auth/logout — cookie-derived identity; clears the cookie
                  pathPrefix("auth") { auth.logoutRoute },
                  // HEL-1715: POST /api/auth/email-verification/send (a session; a PAT is refused inside)
                  pathPrefix("auth") { emailVerificationRoutes.sendRoute(authenticatedUser) },
                  // HEL-702: GET/POST /api/auth/mfa/... — status, enroll,
                  // enroll/confirm, backup-codes/regenerate, disable.
                  pathPrefix("auth") {
                    mfaRoutesOpt.fold(reject: Route)(_.authenticatedRoutes(authenticatedUser))
                  },
                  // GET /api/auth/me — returns the current user profile
                  pathPrefix("auth") {
                    path("me") {
                      get {
                        val responseFuture = userRepo.findById(authenticatedUser.id).flatMap {
                          case Some(user) => userResponses(user).map(Option(_))
                          case None       => Future.successful(None)
                        }

                        onComplete(responseFuture) {
                          case Success(Some(userResponse)) =>
                            complete(StatusCodes.OK, userResponse)
                          case Success(None) =>
                            complete(StatusCodes.Unauthorized, ErrorResponse("Unauthorized"))
                          case Failure(ex) =>
                            // HEL-311: log the full exception server-side; never echo
                            // raw exception text in the client-facing body.
                            log.error(s"GET /api/auth/me failed for user ${authenticatedUser.id.value}", ex)
                            complete(StatusCodes.InternalServerError, ErrorResponse("Internal server error"))
                        }
                      }
                    }
                  },
                  pathPrefix("users") {
                    path("me" / "update") {
                      patch {
                        entity(as[UpdateUserPreferenceRequest]) { req =>
                          val userId = authenticatedUser.id
                          val futures = ListBuffer[Future[Unit]]()

                          if (req.fields.contains("accentColor")) {
                            req.user.accentColor.foreach { color =>
                              futures += userPreferenceRepo.upsertGlobalPrefs(userId, color)
                            }
                          }

                          if (req.fields.contains("zoomLevel")) {
                            for {
                              zoom <- req.user.zoomLevel
                              dashId <- req.user.dashboardId
                            } {
                              futures += userPreferenceRepo.upsertDashboardZoom(userId, DashboardId(dashId), zoom)
                            }
                          }

                          val updateFuture = Future.sequence(futures.toSeq)
                          onComplete(updateFuture.flatMap(_ => userPreferenceRepo.getPreferences(userId))) {
                            case Success(prefs) =>
                              complete(StatusCodes.OK, UserPreferences(prefs.accentColor, prefs.zoomLevels, prefs.contextListWidth, prefs.contextListCollapsed, prefs.typeStyle, prefs.density, prefs.motion, prefs.dashboardTabs, prefs.assistantModel, prefs.canvas))
                            case Failure(ex) =>
                              // HEL-311: log the full exception server-side; never echo
                              // raw exception text in the client-facing body.
                              log.error(s"PATCH /api/users/me/update failed for user ${authenticatedUser.id.value}", ex)
                              complete(StatusCodes.InternalServerError, ErrorResponse("Internal server error"))
                          }
                        }
                      }
                    }
                  },
                  new UserPreferencesRoutes(userPreferenceRepo, authenticatedUser, assistantModelPolicy.catalog).routes,
                  new DashboardProposalRoutes(proposalService, authenticatedUser).routes,
                  new DashboardContentsRoutes(dashboardContentsService, authenticatedUser).routes,
                  new AutoLayoutRoutes(autoLayoutService, authenticatedUser).routes,
                  new DashboardFolderRoutes(dashboardFolderService, authenticatedUser).routes,
                  // HEL-2035: source/pipeline/connector folders; exact-path move routes, so mount order vs the resource routes is irrelevant.
                  new ResourceFolderRoutes(resourceFolderService, authenticatedUser).routes,
                  new DashboardChangesRoutes(dashboardChangesService, authenticatedUser).routes,
                  new DashboardPanelStatusRoutes(dashboardPanelStatusService, aclDirective, authenticatedUser).routes,
                  new DashboardRoutes(dashboardService, authenticatedUser).routes,
                  new DashboardSnapshotRoutes(dashboardService, authenticatedUser).routes,
                  // HEL-904: `BoundPanelRoutes`/`POST /api/panels/bound` removed
                  // alongside `BoundPanelService` (see its deletion note above).
                  new PanelRoutes(panelService, authenticatedUser).routes,
                  new PermissionRoutes(permissionService, authenticatedUser).routes,
                  new ShareTokenRoutes(shareTokenService, authenticatedUser).routes,
                  new DataSourceRoutes(dataSourceService, authenticatedUser, Some(csvUploadGate), Some(sourceService.configEdit), schemaUnits).routes,
                  new WebhookTokenRoutes(webhookTokenService, webhookSigningSecretService, authenticatedUser).routes,
                  // HEL-505 (design.md Decision 6): the tighter per-user rate limit is threaded
                  // IN to each route class and applied AFTER its own internal path match, never
                  // wrapped externally around the whole `.routes` value -- an external wrap here
                  // would run the rate-limit check (and consume budget) for EVERY request that
                  // merely REACHES this point in the outer `concat`, including one this route
                  // class's own `pathPrefix` ultimately rejects (e.g. a `/api/pipelines/...`
                  // request falling through toward `PipelineRoutes` below), since Pekko directives
                  // run before the inner route's own match/reject is known. Found via this
                  // ticket's own route-level test (`ApiRoutesPipelineRunGuardSpec`): an external
                  // wrap here made `analyze` -- never intentionally wrapped -- start 429ing too.
                  new DataSourcePreviewRoutes(dataSourceService, authenticatedUser, sourceFetchRateLimitDirective, pipelineRunGuardConfig.sourceFetchRateLimitPerWindow, Some(csvUploadGate), sourceSampleService, schemaUnits).routes,
                  new SourceRoutes(sourceService, authenticatedUser, schemaUnits).routes,
                  new SourcePreviewRoutes(sourceService, authenticatedUser, sourceFetchRateLimitDirective, pipelineRunGuardConfig.sourceFetchRateLimitPerWindow, schemaUnits).routes,
                  new ConnectorRoutes(authenticatedUser, featureGate).routes,
                  // HEL-821: `ConnectorEntityRoutes` is distinct from `ConnectorRoutes` above
                  // (design.md Decision 7) -- serves the new /api/connectors entity CRUD surface,
                  // HEL-955 task 5.1: mounted BEFORE ConnectorEntityRoutes so the literal
                  // "pending" path segment is never shadowed by ConnectorEntityRoutes'
                  // `ConnectorIdSegment` matcher.
                  new ConnectorPendingRoutes(connectorCompletionService, authenticatedUser).routes,
                  connectorSignIn.routes.routes(authenticatedUser), // HEL-2275: literal `oauth` paths, so ahead of `:id`.
                  new ConnectorEntityRoutes(connectorEntityService, authenticatedUser, connectorSignIn.service.statuses(authenticatedUser, _)).routes,
                  // HEL-955 design.md D9: owner-initiated completion-token re-mint.
                  new ConnectorCompletionTokenRoutes(connectorCompletionService, authenticatedUser).routes,
                  // HEL-391: distinct top-level `pipeline-shapes` prefix, NOT nested under
                  // `pipelines` — mount order relative to PipelineRoutes doesn't matter (design.md
                  // Decision 6).
                  new PipelineShapeRoutes(pipelineShapeService, authenticatedUser).routes,
                  // HEL-1136: distinct top-level `pipeline-step-catalog` prefix, NOT nested under
                  // `pipelines` — same reason `pipeline-shapes` is top-level immediately above
                  // (design.md Decision 2); mount order relative to PipelineRoutes doesn't matter.
                  new PipelineStepCatalogRoutes(pipelineStepCatalogService, authenticatedUser).routes,
                  // HEL-1619: MUST precede PipelineRoutes -- its unconstrained PipelineIdSegment GET would
                  // otherwise swallow the literal "context-details" segment as a pipeline id.
                  new PipelineContextDetailsRoutes(pipelineService, pipelineRunService, authenticatedUser).routes,
                  // HEL-1625: same shadowing reason as `context-details` above.
                  new PipelineContextAnalyzeRoutes(pipelineService, authenticatedUser, schemaUnits).routes,
                  // HEL-1630: `POST /api/pipelines/:id/draft-preview`; MUST precede PipelineRoutes for the same shadowing
                  // reason as above.
                  new DraftPreviewRoutes(draftPreviewService, authenticatedUser, draftPreviewRateLimitDirective, draftPreviewGate, draftPreviewConfig).routes,
                  new PipelineDraftRoutes(draftSaveService, authenticatedUser).routes,
                  runRoutes.pipelineRoutes(authenticatedUser),
                  new PipelineStepRoutes(pipelineService, authenticatedUser).routes,
                  // HEL-906: `/api/pipelines/:id/outputs` + `/api/outputs/:id`.
                  runRoutes.outputRoutes(authenticatedUser),
                  runRoutes.routes(authenticatedUser), // HEL-2276: POST /api/run-events and /api/run-reads.
                  provenanceServiceOpt.fold(reject: Route)(svc => new ProvenanceRoutes(svc, authenticatedUser).routes),
                  new PipelineProposalRoutes(pipelineProposalService, authenticatedUser, schemaUnits).routes,
                  // HEL-387: brand-new top-level `proposals` prefix (design.md
                  // D6) — shares no path space with any existing route, so
                  // mount order relative to the others is irrelevant.
                  new CombinedProposalRoutes(combinedProposalService, authenticatedUser, schemaUnits).routes,
                  new FirstRunRoutes(firstRunDashboardService, authenticatedUser).routes,
                  // HEL-406: brand-new top-level `patch-sets` prefix (mirrors
                  // `proposals` above) — shares no path space with any
                  // existing route, so mount order is irrelevant.
                  new PatchSetRoutes(patchSetApplyService, patchSetPreviewService, authenticatedUser, schemaUnits).routes,
                  // HEL-413: brand-new `patch-sets/:id/undo` path (id = applicationId) — own
                  // route file since it's a path-segment id, unlike apply/preview's bare
                  // PatchSet-in-body shape; mount order relative to PatchSetRoutes is irrelevant.
                  new PatchSetUndoRoutes(patchSetUndoService, authenticatedUser, schemaUnits).routes,
                  new PipelineRunSubmitRoutes(pipelineRunService, authenticatedUser).routes,
                  // HEL-1174: mounted BEFORE PipelineRunStatusRoutes so the literal "latest"
                  // path segment (runs/latest) is never shadowed by PipelineRunStatusRoutes'
                  // `path("runs" / Segment)` wildcard, which would otherwise bind runId = "latest"
                  // and swallow this request (design-gate round 1, change request 2 — see
                  // PipelineRunLatestRoutes.scala's own doc comment).
                  new PipelineRunLatestRoutes(pipelineRunService, authenticatedUser).routes,
                  new PipelineRunStatusRoutes(pipelineRunService, authenticatedUser).routes,
                  new PipelineRunHistoryRoutes(pipelineRunService, authenticatedUser).routes,
                  new PipelineRunStreamRoutes(pipelineRunService, authenticatedUser).routes,
                  new PipelinePermissionRoutes(pipelinePermissionService, authenticatedUser).routes,
                  apiTokenServiceOpt.fold(reject: Route)(svc => new ApiTokenRoutes(svc, authenticatedUser).routes),
                  new McpRefreshFamilyRoutes(mcpRefreshFamilyService, authenticatedUser).routes,
                  // HEL-492: start (session only), status, disconnect of the Google Sheets read-only grant.
                  googleSheetsWiring.routes.routes(authenticatedUser),
                  // HEL-2257: start (session only), status, disconnect of the Twitch grant.
                  twitch.routes.routes(authenticatedUser),
                  // HEL-369: the only route family that consumes `tokenScope`
                  // (extracted by confineScopedToken above the branch split).
                  // Every other route class in this list keeps taking a bare
                  // `authenticatedUser`, exactly as before this change.
                  hookTriggerServiceOpt.fold(reject: Route)(svc => new HookRoutes(svc, authenticatedUser, tokenScope).routes),
                  imageUploadServiceOpt.fold(reject: Route)(svc => new UploadRoutes(svc, authenticatedUser).routes),
                  alertRuleServiceOpt.fold(reject: Route)(svc => new AlertRuleRoutes(svc, authenticatedUser).routes),
                  alertEventServiceOpt.fold(reject: Route)(svc => new AlertEventRoutes(svc, authenticatedUser).routes),
                  pipelineScheduleServiceOpt.fold(reject: Route)(svc => new PipelineScheduleRoutes(svc, authenticatedUser).routes),
                  // HEL-1578: GET /api/home-summary. Mounted unconditionally: it needs only `dbContext`, which is required.
                  new HomeSummaryRoutes(homeSummaryService, authenticatedUser).routes,
                  // HEL-663 / HEL-2043: the assistant's conversation, proposal-outcome and model routes (AssistantRouteGroup).
                  assistantRoutes.routes(authenticatedUser),
                  // HEL-371: WorkspaceRoutes takes the teardown service as an Option (its own
                  // optionality is unchanged by this ticket) and gates only its `.../teardown`
                  // sub-route on it (design.md D2).
                  new WorkspaceRoutes(Some(workspaceTeardownService), workspaceContextService, authenticatedUser).routes,
                  // HEL-392 / HEL-1745 / HEL-411: dashboard authoring, ask-the-data and refinement, mounted unconditionally (AssistantRouteGroup).
                  assistantRoutes.authoringRoutes(authenticatedUser),
                  // HEL-472 (420-A): same `.fold(reject)`-gated optional-wiring pattern as
                  // metricServiceOpt above — fixtures that don't pass an
                  // AgentPreferencesRepository simply don't get the /api/preferences routes
                  // mounted.
                  agentPreferencesServiceOpt.fold(reject: Route)(svc => new AgentPreferencesRoutes(svc, authenticatedUser).routes),
                  // HEL-478 (420-B): same `.fold(reject)`-gated optional-wiring pattern as
                  // agentPreferencesServiceOpt above — fixtures that don't pass an
                  // AgentMemoryRepository simply don't get the /api/agent/memory routes mounted.
                  agentMemoryServiceOpt.fold(reject: Route)(svc => new AgentMemoryRoutes(svc, authenticatedUser).routes),
                  // HEL-704: a missing RESEND_API_KEY/HELIO_EMAIL_FROM degrades only the
                  // request-access endpoint internally (BetaAccessService), not this mount.
                  new BetaAccessRoutes(betaAccessService, authenticatedUser, Option(userPreferenceRepo), emailVerificationService, featureFlags).routes,
                  // HEL-488: same `.fold(reject)`-gated optional-wiring pattern as the repos
                  // above — fixtures that don't pass an AuditEventRepository simply don't get
                  // the GET /api/audit-events route mounted.
                  auditEventRepoOpt.fold(reject: Route)(repo => new AuditEventRoutes(repo, authenticatedUser).routes),
                  // HEL-1208: write-only product-telemetry ingestion, own rate limiter.
                  new ProductEventRoutes(productEventService, authenticatedUser, productEventsRateLimitDirective, productTelemetryConfig.rateLimitPerWindow).routes,
                  // HEL-1211: owner-only aggregate usage view; the gate is server-side (AdminAccessService).
                  new AdminUsageRoutes(adminAccessService, adminUsageService, authenticatedUser).routes,
                  // HEL-2093: e2e-only reset of the caller's general rate-limit bucket; not mounted at all unless enabled.
                  if (testHooksConfig.enabled) new TestHookRoutes(generalRateLimiter, authenticatedUser).routes else reject: Route
                )
              }
            )
            }
            }
            }
          }
        }
      }
      }
      }
    }
    }
}
