package com.helio.api

import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model.HttpMethods
import org.apache.pekko.http.scaladsl.model.headers.HttpOrigin
import org.apache.pekko.http.cors.scaladsl.model.HttpOriginMatcher
import org.apache.pekko.http.cors.scaladsl.settings.CorsSettings
import org.apache.pekko.stream.{Materializer, SystemMaterializer}
import com.helio.infrastructure.ai.{ClaudeClient, ClaudeConfig}
import com.helio.api.http._
import com.helio.api.routes.auth._
import com.helio.domain.model.ConnectorId
import com.helio.infrastructure.email.EmailSender
import com.helio.services.agents.{AgentMemoryService, AgentPreferencesService}
import com.helio.services.alerts.{AlertEventService, AlertInboxService, AlertRuleService}
import com.helio.services.auth.{ApiTokenService, BetaAccessService, ChatAccessService, McpRefreshFamilyService, PermissionService, PipelinePermissionService}
import com.helio.services.assistant.{AssistantConversationService, AssistantModelPolicy, AssistantService, RepositorySavedHostLookup, SavedHostLookup}
import com.helio.services.ask.{AskAccess, AskDataService, AskReads}
import com.helio.services.googlesheets.GoogleSheetsSettings
import com.helio.services.proposals.DashboardAuthoringService
import com.helio.services.sources.{ConnectorCompletionService, ConnectorEntityService, ImageUploadService}
import com.helio.infrastructure.persistence.sources.ConnectorCompletionTokenRepository
import com.helio.services.sharing.ShareTokenService
import com.helio.services.pipelines.{LiveScheduleAdmission, LiveScheduleConfig, LiveScheduleFacts, PipelineScheduleService, PipelineShapeService, PipelineStepCatalogService}
import com.helio.services.hooks.HookTriggerService
import com.helio.services.patchsets.{RefinementGrounding, RefinementService}
import com.helio.services.workspace.{WorkspaceContextService, WorkspaceSearchService, WorkspaceTeardownService}
import com.helio.services.account.ProviderRevocation
import com.helio.infrastructure.persistence.agents.{AgentMemoryRepository, AgentPreferencesRepository}
import com.helio.infrastructure.persistence.alerts.{AlertEventRepository, AlertInboxRepository, AlertRuleRepository}
import com.helio.infrastructure.persistence.auth.{ApiTokenRepository, InviteCodeRepository, McpRefreshFamilyRepository, ResourcePermissionRepository, UserRepository}
import com.helio.infrastructure.persistence.assistant.{AssistantConversationRepository, AssistantDailyUsageRepository, AssistantProposalOutcomeRepository}
import com.helio.infrastructure.persistence.proposals.AuthoringConversationRepository
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineRunRepository, PipelineScheduleRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.sources.{DataSourceHostProjection, DataSourceRepository, ImageUploadRepository}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.storage.FileSystem
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.workspace.WorkspaceTeardownRepository
import java.net.InetAddress
import scala.util.Try
import org.slf4j.Logger
import scala.concurrent.ExecutionContextExecutor

/** HEL-1983: part of `ApiRoutes`' service wiring (remaining services, Claude-backed services and route objects), moved verbatim out of `ApiRoutes`'s
 *  class body. The vals are constructed here, in the order they were declared there; `ApiRoutes` constructs the
 *  holders in sequence. Holders share one instance of each collaborator and add no state of their own. */
private[api] final class ApiRoutesServiceWiring(
    core: ApiRoutesCoreWiring,
    pipelines: ApiRoutesPipelineWiring,
    dashboardRepo: DashboardRepository,
    panelRepo: PanelRepository,
    dataSourceRepo: DataSourceRepository,
    permissionRepo: ResourcePermissionRepository,
    fileSystem: FileSystem,
    userRepo: UserRepository,
    pipelineRepo: PipelineRepository,
    pipelineStepRepo: PipelineStepRepository,
    pipelineRunRepo: PipelineRunRepository,
    apiTokenRepo: ApiTokenRepository,
    imageUploadRepo: ImageUploadRepository,
    googleClientId: String,
    googleClientSecret: String,
    googleRedirectUri: String,
    corsAllowedOrigins: Seq[String],
    cookieConfig: CookieConfig,
    dataSourceUrlResolveHost: String => Try[Array[InetAddress]],
    dataSourceUrlIsBlocked: (String, InetAddress) => Boolean,
    alertRuleRepo: AlertRuleRepository,
    alertEventRepo: AlertEventRepository,
    pipelineScheduleRepo: PipelineScheduleRepository,
    dbContext: DbContext,
    agentPreferencesRepo: AgentPreferencesRepository,
    agentMemoryRepo: AgentMemoryRepository,
    claudeConfigProvider: () => Either[String, ClaudeConfig],
    googleSheets: GoogleSheetsSettings,
    connectorSignInSettings: ConnectorSignInSettings,
    log: Logger
)(implicit system: ActorSystem[_]) {

  import core._
  import pipelines._

  private implicit val ec: ExecutionContextExecutor = system.executionContext
  private implicit val mat: Materializer = SystemMaterializer(system).materializer

  // HEL-904 task 3.6/4.1: `BoundPanelService` (`POST /api/panels/bound`) is
  // deleted outright — design.md's P1.1 row lists it explicitly, and its
  // `PanelBindingSpec`/bound-`*Panel.scala` dependencies no longer exist
  // after this ticket's `PanelType` collapse.
  private[api] val permissionService           = new PermissionService(permissionRepo, accessChecker)
  // HEL-590: /api/dashboards/:id/share-tokens.
  private[api] val shareTokenService = new ShareTokenService(shareTokenRepo, accessChecker)
  private[api] val pipelinePermissionService   = new PipelinePermissionService(permissionRepo, accessChecker)
  // Optional wiring mirrors the nullable constructor param: fixtures that
  // don't pass an ApiTokenRepository get session-only auth and no /api/tokens.
  // HEL-369: ApiTokenService now also takes pipelineRepo (always constructed
  // above, never null) to validate a create request's scopedPipelineIds.
  private[api] val apiTokenServiceOpt          = Option(apiTokenRepo).map(new ApiTokenService(_, pipelineRepo, auditService))
  // HEL-1713: needs only `dbContext` (required), so it is mounted unconditionally like HomeSummaryRoutes.
  private[api] val mcpRefreshFamilyService     = new McpRefreshFamilyService(new McpRefreshFamilyRepository(dbContext), auditService)
  // HEL-369: same nullable-optional wiring pattern as apiTokenServiceOpt
  // above — fixtures that don't pass a PipelineRunRepository simply don't
  // get the /api/hooks/run route mounted (hookTriggerServiceOpt.fold(reject)).
  private[api] val hookTriggerServiceOpt: Option[HookTriggerService] =
    Option(pipelineRunRepo).map(new HookTriggerService(pipelineRunService, _, pipelineRepo))
  // HEL-246: same optional-wiring pattern — fixtures that don't pass an
  // ImageUploadRepository simply don't get the /api/uploads/image routes.
  private[api] val imageUploadServiceOpt       = Option(imageUploadRepo).map(new ImageUploadService(_, fileSystem, auditService))
  // HEL-447: same optional-wiring pattern — fixtures that don't pass an
  // AlertRuleRepository simply don't get the /api/alert-rules routes.
  // HEL-904 (task 3.1): a rule's targetOutputId is validated against the (always present)
  // OutputRepository.
  private[api] val alertRuleServiceOpt = Option(alertRuleRepo).map(new AlertRuleService(_, outputRepo))
  // HEL-455: same optional-wiring pattern — fixtures that don't pass an
  // AlertEventRepository simply don't get the /api/alerts routes.
  private[api] val alertEventServiceOpt        = Option(alertEventRepo).map(new AlertEventService(_))
  // HEL-517: needs only `dbContext` (required), so `/api/alert-inbox` is mounted unconditionally.
  private[api] val alertInboxService           = new AlertInboxService(new AlertInboxRepository(dbContext))
  // HEL-414: same optional-wiring pattern — fixtures that don't pass a
  // PipelineScheduleRepository simply don't get the
  // /api/pipelines/:id/schedule routes.
  private[api] val pipelineScheduleServiceOpt  = Option(pipelineScheduleRepo).map { schedules =>
    // HEL-2258: the live-schedule checks read the same definition repositories the run path does.
    val live = new LiveScheduleAdmission(schedules, new LiveScheduleFacts(pipelineRepo, pipelineStepRepo, dataSourceRepo), LiveScheduleConfig.fromEnv())
    new PipelineScheduleService(schedules, pipelineRepo, live, auditService)
  }
  // HEL-904 task 4.1: `MetricService`/`MetricRoutes` deleted outright —
  // metrics no longer exist.
  // HEL-472 (420-A): same optional-wiring pattern — fixtures that don't pass
  // an AgentPreferencesRepository simply don't get the /api/preferences
  // routes.
  private[api] val agentPreferencesServiceOpt  = Option(agentPreferencesRepo).map(new AgentPreferencesService(_))
  // HEL-478 (420-B): same optional-wiring pattern — fixtures that don't pass
  // an AgentMemoryRepository simply don't get the /api/agent/memory routes.
  // HEL-531 (420-E): also requires agentPreferencesServiceOpt (AgentMemoryService's new
  // AgentPreferencesService dependency, design.md Decision 4) — a fixture that passes
  // agentMemoryRepo without agentPreferencesRepo (none currently do) simply doesn't get the
  // /api/agent/memory routes either, same nullable-optional discipline as every other pair here.
  private[api] val agentMemoryServiceOpt: Option[AgentMemoryService] =
    for {
      memoryRepo      <- Option(agentMemoryRepo)
      preferencesSvc  <- agentPreferencesServiceOpt
    } yield new AgentMemoryService(memoryRepo, preferencesSvc)
  // HEL-663: /api/assistant-conversations. fileSystem is always present (a required,
  // non-nullable constructor param) — this is the same FileSystem instance dataSourceService/
  // pipelineRunService/imageUploadServiceOpt already share, no new selection logic (design.md D2).
  private[api] val assistantConversationService: AssistantConversationService =
    new AssistantConversationService(new AssistantConversationRepository(dbContext), fileSystem)
  // HEL-2043: the recorded outcomes of assistant proposals (apply / reject), carried on every conversation response.
  private[api] val assistantProposalOutcomeRepo: AssistantProposalOutcomeRepository = new AssistantProposalOutcomeRepository(dbContext)
  // HEL-703: the tier gate. DashboardAuthoringRoutes/RefinementRoutes take it as an Option (their
  // own optionality is unchanged by this ticket), so they are passed `Some(chatAccessService)`.
  private[api] val chatAccessService: ChatAccessService =
    new ChatAccessService(userRepo, new AssistantDailyUsageRepository(dbContext), userTierConfig)
  // HEL-704 design.md D6 / HEL-1715: the sender is built once with the core wiring (`EmailProvider.fromEnv`, or a spec's
  // recording fake); a missing RESEND_API_KEY/HELIO_EMAIL_FROM degrades ONLY the email endpoints, never the backend boot.
  private val emailSenderOpt: Option[EmailSender] = core.emailProvider.sender
  // HEL-704: /api/beta-access. emailSenderOpt is an independently nullable dependency
  // (env-sourced) -- a missing one degrades only the request-access flow internally
  // (design.md D6), never the whole route family.
  private[api] val betaAccessService: BetaAccessService =
    new BetaAccessService(new InviteCodeRepository(dbContext), userRepo, userTierConfig, emailSenderOpt)
  // HEL-391: dependency-free, mirrors ConnectorRoutes/ConnectorRegistry — no
  // repository, so no nullable-optional wiring needed.
  private[api] val pipelineShapeService        = new PipelineShapeService()
  // HEL-1136: dependency-free, mirrors pipelineShapeService immediately above — no
  // repository, so no nullable-optional wiring needed.
  private[api] val pipelineStepCatalogService  = new PipelineStepCatalogService()
  // HEL-366: /api/workspace/teardown (WorkspaceRoutes takes it as an Option; passed `Some`).
  private[api] val workspaceTeardownService: WorkspaceTeardownService =
    new WorkspaceTeardownService(new WorkspaceTeardownRepository(dbContext), fileSystem, auditService)
  // HEL-2275: signing a Connector's owner in at a provider; its redirect address decides whether the type can be created.
  private[api] val connectorSignIn: ConnectorSignInWiring =
    new ConnectorSignInWiring(connectorSignInSettings, core.emailProvider.appOrigin, connectorRepo)
  // HEL-821: /api/connectors routes. `EncryptedSecretBackend`/`EnvMasterKeyProvider` are consumed as-is (HEL-536) --
  // no new encryption mechanism here (design.md).
  // HEL-822 design.md Decision 5 (revised, round-4 CR2): wires the real `dependentCount`
  // seam here (not `Main.scala` — the original design draft's wrong file) — `dataSourceRepo`
  // is already in scope at this construction site. Reuses `connectorRepo` (constructed
  // above, alongside `sourceService`) instead of building a second `ConnectorRepository`.
  private[api] val connectorEntityService: ConnectorEntityService =
    // HEL-879 design.md Decision 5: reuses the existing dataSourceUrl*
    // seam/defaults rather than adding a second one.
    new ConnectorEntityService(
      connectorRepo,
      dependentCount = (id: ConnectorId) => dataSourceRepo.countRestSourcesReferencing(id),
      resolveHost = dataSourceUrlResolveHost,
      isBlocked = dataSourceUrlIsBlocked,
      // HEL-504 D3: the same Sheets base URL `Main` pins the driver's reads to.
      sheetsBaseUrl = googleSheets.apiBaseUrl,
      // HEL-2216 D4: a Sheets connector create/update is refused while the flag is off for the caller.
      featureGate = core.featureGate,
      // HEL-595: the same driver whose token cache this instance's reads use.
      forgetSignIn = pipelines.connector.forgetSignIn,
      oauthSchemes = connectorSignIn.schemes,
      signInAvailable = connectorSignIn.redirectAddress.isDefined
    )
  // HEL-955: completion routes.
  // Expiry read once from env (design.md D9: min(configured, 24h)) -- fromEnv-once convention.
  private val connectorCompletionTokenRepo: ConnectorCompletionTokenRepository =
    new ConnectorCompletionTokenRepository(dbContext)
  private[api] val connectorCompletionService: ConnectorCompletionService =
    new ConnectorCompletionService(
      connectorRepo,
      connectorCompletionTokenRepo,
      defaultExpiry = ConnectorCompletionService.clampExpiry(sys.env.get("CONNECTOR_COMPLETION_EXPIRY_MINUTES")),
      resolveHost = dataSourceUrlResolveHost,
      isBlocked = dataSourceUrlIsBlocked,
      signInAvailable = connectorSignIn.redirectAddress.isDefined
    )
  // HEL-371: unconditional (not Option-guarded, unlike workspaceTeardownServiceOpt
  // above) — every dependency (dashboardService/dataSourceService/dataTypeService/
  // pipelineService) is already constructed unconditionally above, so there is
  // no nullable-repo gate to check (design.md D2). HEL-372 design.md D7: takes
  // dataTypeService (not the bare repo) — its listRows is the owner-scoping
  // choke point sample rows need. HEL-521 (420-C): reuses the EXISTING
  // agentPreferencesServiceOpt/agentMemoryServiceOpt values already constructed above (420-A/
  // 420-B) — no new repo/service construction here, just threading the two already-Option-guarded
  // collaborators into this one construction site (design.md Decision 2).
  private[api] val workspaceContextService = new WorkspaceContextService(
    dashboardService,
    dataSourceService,
    outputRepo,
    pipelineService,
    agentPreferencesServiceOpt,
    agentMemoryServiceOpt,
    Some(panelRepo),
    // HEL-828 design.md Decision 5: reuses the EXISTING connectorRepo (constructed above,
    // alongside sourceService/connectorEntityService) — no new ConnectorRepository here.
    // The class's own params are Option-typed (optionality unchanged by this ticket): `Some`.
    Some(connectorRepo),
    Some(nodeSnapshotRepo),
    // HEL-914 (performance fix): `pipelineStepRepo` is unconditionally constructed above (used by
    // `pipelineService`/`pipelineRunService` etc. already) — always `Some` in production, exactly
    // like `pipelineService` itself two lines up.
    Some(pipelineStepRepo),
    connectorSignIns = connectorSignIn.service.statuses(_, _)
  )
  // HEL-397: the authoring routes' persistence collaborator.
  private val authoringConversationRepo = new AuthoringConversationRepository(dbContext)
  // HEL-392 (extended by HEL-397): gated on ClaudeConfig.fromEnv() — a missing ANTHROPIC_API_KEY
  // degrades ONLY this route family to a clean 503, never a startup failure (mirrors HEL-390 D6's
  // "no forced startup requirement"). Composes the already-constructed workspaceContextService/panelCapabilityService/
  // proposalService above, plus a fresh ClaudeClient over the production HttpClaudeTransport.
  private[api] val dashboardAuthoringServiceOpt: Option[DashboardAuthoringService] =
    claudeConfigProvider() match {
      case Left(reason) =>
        log.warn(s"POST /api/authoring/dashboard disabled: $reason")
        None
      case Right(claudeConfig) =>
        val claudeClient = new ClaudeClient(claudeConfig, transportFor(claudeConfig.apiKey))
        Some(new DashboardAuthoringService(workspaceContextService, panelCapabilityService, proposalService, claudeClient, authoringConversationRepo))
    }
  // HEL-411: unconditional (not Option-guarded) — every dependency (dashboardRepo/panelRepo/
  // pipelineService/workspaceContextService/panelCapabilityService) is already constructed
  // unconditionally above, mirroring workspaceContextService's own "no nullable-repo gate to
  // check" precedent (design.md D1). RefinementGrounding itself doubles as RefinementService's
  // target-resolution + ACL check.
  private val refinementGrounding = new RefinementGrounding(dashboardRepo, panelRepo, pipelineService, workspaceContextService, panelCapabilityService)
  // HEL-411 design.md D3/D5: SAME nullable-optional wiring pattern as dashboardAuthoringServiceOpt
  // above, gated on the SAME ClaudeConfig.fromEnv() + authoringConversationRepo (one shared
  // conversation store, AC4 — no parallel gate). A fresh ClaudeClient/HttpClaudeTransport pair is
  // constructed here rather than reusing dashboardAuthoringServiceOpt's local one (out of scope
  // outside that match arm) — both are cheap, stateless wrappers over the same pooled Pekko HTTP
  // client, so this costs nothing beyond one extra object allocation per process.
  // HEL-1862: the assistant's test_connection gate reads the caller's own connectors and sql/rest sources, owner-scoped.
  // HEL-2007: the refinement service's inline-root host rule reads the same lookup. This val MUST stay declared above
  // `refinementServiceOpt`: this class's vals initialise in declaration order, so a later declaration would hand the refinement
  // service `null` (RefinementService rejects it at construction rather than treating it as "nothing saved").
  private val savedHostLookup: SavedHostLookup =
    new RepositorySavedHostLookup(connectorRepo, new DataSourceHostProjection(dbContext))

  private[api] val refinementServiceOpt: Option[RefinementService] =
    claudeConfigProvider() match {
      case Left(reason) =>
        log.warn(s"POST /api/refinements disabled: $reason")
        None
      case Right(claudeConfig) =>
        val claudeClient = new ClaudeClient(claudeConfig, transportFor(claudeConfig.apiKey))
        Some(new RefinementService(refinementGrounding, patchSetPreviewService, claudeClient, authoringConversationRepo, savedHostLookup))
    }

  // HEL-665 (reopened composer ticket) design.md D2: SAME nullable-optional wiring pattern as
  // dashboardAuthoringServiceOpt/refinementServiceOpt above, gated on ClaudeConfig.fromEnv() alone.
  // Constructs WorkspaceSearchService (HEL-661) for the first time anywhere in this file. A fresh
  // ClaudeClient/HttpClaudeTransport pair is constructed here (never shared), mirroring both
  // sibling *ServiceOpt vals' own "fresh client per service" convention exactly.
  //
  // HEL-904 task 3.2: no longer additionally gated on metricServiceOpt — WorkspaceSearchService's
  // Metric branch is removed outright (not retargeted), so metricService is no longer one of its
  // constructor dependencies.
  private[api] val assistantServiceOpt: Option[AssistantService] =
    claudeConfigProvider() match {
      case Left(reason) =>
        log.warn(s"POST /api/assistant-conversations/:id/converse disabled: $reason")
        None
      case Right(claudeConfig) =>
        val claudeClient           = new ClaudeClient(claudeConfig, transportFor(claudeConfig.apiKey))
        val workspaceSearchService = new WorkspaceSearchService(dashboardService, dataSourceService, outputRepo, pipelineService, workspaceContextService)
        Some(new AssistantService(claudeClient, workspaceSearchService, panelCapabilityService, proposalService, pipelineProposalService, combinedProposalService, patchSetPreviewService, sourceService, savedHostLookup))
    }

  // HEL-1755: the allow-list/weights (shared catalog) and the server default (`CLAUDE_MODEL`), read once at wiring.
  private[api] val assistantModelPolicy: AssistantModelPolicy =
    new AssistantModelPolicy(
      claudeModelCatalog,
      claudeConfigProvider().toOption.map(_.model).getOrElse(ClaudeConfig.DefaultModel)
    )

  // HEL-1745: `POST /api/dashboards/:id/ask` and `/api/outputs/:id/ask`. Its own client (like every Claude-bearing
  // service here); no key degrades the routes to 503. Reads use only the explicit-SQL gates in `AskAccess`.
  private[api] val askAccess: AskAccess =
    new AskAccess(accessChecker, outputRepo, pipelineService, panelRepo)
  private[api] val askDataServiceOpt: Option[AskDataService] =
    claudeConfigProvider() match {
      case Left(reason) =>
        log.warn(s"POST /api/dashboards/:id/ask and /api/outputs/:id/ask disabled: $reason")
        None
      case Right(claudeConfig) =>
        val claudeClient = new ClaudeClient(claudeConfig, transportFor(claudeConfig.apiKey))
        Some(new AskDataService(claudeClient, assistantModelPolicy, askAccess, new AskReads(outputRepo, panelRepo, nodeSnapshotRepo, outputService, outputHistoryService)))
    }

  // HEL-837: the per-address limiter is passed explicitly here (the classes default to no limiting for fixtures; the tree spec goes red if one is dropped).
  private[api] val auth  = new AuthRoutes(authService, authDirectives, cookieConfig, clientIpLimiter, clientIp.config)
  // HEL-1715: public confirm + session-only send (under the general limiter only, no extra address policy).
  private[api] val emailVerificationRoutes = new EmailVerificationRoutes(emailVerificationService)
  // HEL-1716: public password-reset routes; `request` carries the per-address `password_reset` budget (the tree spec pins it).
  private[api] val passwordResetRoutes = new PasswordResetRoutes(passwordResetService, clientIpLimiter, clientIp.config)
  private[api] val oauth =
    new OAuthRoutes(authService, googleClientId, googleClientSecret, googleRedirectUri, cookieConfig, clientIpLimiter, clientIp.config)
  // HEL-492: the read-only Google Sheets grant (start/status/disconnect behind `authenticate`, the callback in the public tree).
  private[api] val googleSheetsWiring =
    new GoogleSheetsWiring(dbContext, googleClientId, googleClientSecret, core.emailProvider.appOrigin, googleSheets, core.featureGate)
  // HEL-702: constructed once (like auth/oauth above), not per-request — its
  // public `verifyRoute` has no identity to resolve, and its authenticated
  // `authenticatedRoutes(user)` is a method taking the identity the
  // `authenticate` block below already resolved.
  private[api] val mfaRoutesOpt: Option[MfaRoutes] = mfaServiceOpt.map(new MfaRoutes(_, cookieConfig, clientIpLimiter, clientIp.config))

  // HEL-562: account deletion; the job ends both provider grants through the services their own routes use.
  private[api] val accountDeletion = new AccountDeletionWiring(
    core, dbContext, userRepo, pipelineRepo, dataSourceRepo, connectorRepo, fileSystem, cookieConfig,
    Seq(
      ProviderRevocation("google-sheets", googleSheetsWiring.service.disconnect(_).map(_ => ())(system.executionContext)),
      ProviderRevocation("twitch", pipelines.twitch.service.disconnect)
    )
  )

  private[api] val corsSettings = CorsSettings.defaultSettings
    .withAllowedOrigins(HttpOriginMatcher(corsAllowedOrigins.map(HttpOrigin(_)): _*))
    .withAllowedMethods(Seq(HttpMethods.GET, HttpMethods.POST, HttpMethods.PUT, HttpMethods.PATCH, HttpMethods.DELETE, HttpMethods.HEAD, HttpMethods.OPTIONS))
    // HEL-1990: `Retry-After` is not CORS-safelisted, so without this a browser on another origin (the Firebase-hosted web app
    // against Cloud Run) cannot read it from any 429/503 this tree answers.
    .withExposedHeaders(Seq("Retry-After"))
}
