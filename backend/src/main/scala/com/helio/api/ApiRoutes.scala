package com.helio.api

import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model.{HttpMethods, StatusCodes}
import org.apache.pekko.http.scaladsl.model.headers.HttpOrigin
import org.apache.pekko.http.scaladsl.server.{Directives, Route}
import org.apache.pekko.http.cors.scaladsl.CorsDirectives._
import org.apache.pekko.http.cors.scaladsl.model.HttpOriginMatcher
import org.apache.pekko.http.cors.scaladsl.settings.CorsSettings
import org.apache.pekko.stream.{Materializer, SystemMaterializer}
import com.helio.domain.insights.InsightModelClient
import com.helio.infrastructure.ai.{ClaudeAiStepClient, ClaudeClient, ClaudeConfig, ClaudeInsightClient, ClaudeModelCatalog, ClaudeTransport, HttpClaudeTransport}
import com.helio.domain.ai.AiStepClient
import com.helio.api.http._
import com.helio.api.routes.HealthRoutes
import com.helio.api.routes.agents._
import com.helio.api.routes.alerts._
import com.helio.api.routes.assistant._
import com.helio.api.routes.audit._
import com.helio.api.routes.auth._
import com.helio.api.routes.dashboards._
import com.helio.api.routes.home.HomeSummaryRoutes
import com.helio.api.routes.hooks._
import com.helio.api.routes.panels._
import com.helio.api.routes.patchsets._
import com.helio.api.routes.pipelines._
import com.helio.api.routes.firstrun.FirstRunRoutes
import com.helio.api.routes.proposals._
import com.helio.api.routes.sources._
import com.helio.api.routes.workspace._
import com.helio.domain.model.{ConnectorId, DashboardId, DataSourceId, PanelId, PipelineId}
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.engine.InProcessPipelineEngine
import com.helio.infrastructure.email.{EmailConfig, EmailSender, HttpResendEmailSender}
import com.helio.services.agents.{AgentMemoryService, AgentPreferencesService}
import com.helio.services.alerts.{AlertEvaluationService, AlertEventService, AlertRuleService}
import com.helio.services.auth.{AiPipelineQuotaGate, ApiTokenService, AuthService, BetaAccessService, ChatAccessService, McpRefreshFamilyService, MfaService, PermissionService, PipelinePermissionService, UserResponseAssembler, UserTierConfig}
import com.helio.services.assistant.{AssistantConversationService, AssistantModelPolicy, AssistantService}
import com.helio.services.ask.{AskAccess, AskDataService, AskReads}
import com.helio.api.routes.ask.AskRoutes
import com.helio.services.panels.{AutoLayoutService, OutputControlsValidator, PanelCapabilityService, PanelService}
import com.helio.services.firstrun.FirstRunDashboardService
import com.helio.services.home.HomeSummaryService
import com.helio.services.proposals.{CombinedProposalService, DashboardAuthoringService, DashboardProposalService}
import com.helio.services.sources.{ConnectorCompletionService, ConnectorEntityService, ContentSourceSupport, DataSourceService, ImageUploadService, SourceSampleService, SourceService}
import com.helio.infrastructure.persistence.sources.ConnectorCompletionTokenRepository
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.services.sharing.{ShareTokenService, ShareTokenValidatorImpl}
import com.helio.infrastructure.persistence.sharing.ShareTokenRepository
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.services.dashboards.{DashboardChangesService, DashboardContentsService, DashboardFolderService, DashboardPanelStatusService, DashboardService}
import com.helio.services.pipelines.draft.{DraftRestore, DraftSaveService}
import com.helio.services.pipelines.draftpreview.{DraftPreviewConfig, DraftPreviewGate, DraftPreviewService}
import com.helio.services.insights.{InsightAccess, InsightRenderService, InsightRenderer, OutputInsightReadService}
import com.helio.services.pipelines.{AutoRunTriggerService, OutputHistoryService, OutputService, PipelineProposalService, PipelineRunGuardConfig, PipelineRunService, PipelineScheduleService, PipelineService, PipelineShapeService, PipelineStepCatalogService, ProvenanceService}
import com.helio.services.hooks.HookTriggerService
import com.helio.services.patchsets.{PatchSetApplyService, PatchSetPreviewService, PatchSetUndoService, RefinementGrounding, RefinementService}
import com.helio.services.ratelimit.SourceFetchBudget
import com.helio.services.ratelimit.{InMemoryRateLimiter, RateLimitConfig}
import com.helio.services.workspace.{WorkspaceContextService, WorkspaceSearchService, WorkspaceTeardownService}
import com.helio.spark.{PipelineRunCache, SparkJobSubmitter}
import com.helio.infrastructure.persistence.agents.{AgentMemoryRepository, AgentPreferencesRepository}
import com.helio.infrastructure.persistence.alerts.{AlertEventRepository, AlertRuleRepository}
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.services.audit.AuditService
import com.helio.domain.history.PayloadHistoryConfig
import com.helio.domain.util.SystemClock
import com.helio.infrastructure.persistence.telemetry.ProductEventRepository
import com.helio.services.telemetry.{ProductEventService, ProductTelemetryConfig}
import com.helio.api.routes.telemetry.ProductEventRoutes
import com.helio.api.routes.admin.AdminUsageRoutes
import com.helio.infrastructure.persistence.telemetry.ProductUsageRepository
import com.helio.services.auth.AdminAccessService
import com.helio.services.telemetry.AdminUsageService
import com.helio.infrastructure.persistence.auth.{ApiTokenRepository, ConnectorCredentialRepository, InviteCodeRepository, McpRefreshFamilyRepository, MfaRepository, OAuthStateRepository, ResourcePermissionRepository, UserPreferenceRepository, UserRepository, UserSessionRepository}
import com.helio.infrastructure.persistence.assistant.{AssistantConversationRepository, AssistantDailyUsageRepository}
import com.helio.infrastructure.persistence.proposals.AuthoringConversationRepository
import com.helio.infrastructure.persistence.pipelines.{BinaryRefRepository, NodePayloadHistoryRepository, NodeSnapshotRepository, OutputHistoryRepository, OutputInsightRepository, OutputRepository, PipelineAutoRunDebounceRepository, PipelineRepository, PipelineRootRepository, PipelineRunGuardRepository, PipelineRunRepository, PipelineScheduleRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.dashboards.{DashboardChangesRepository, DashboardFolderRepository, DashboardRepository}
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, ImageUploadRepository, StoredObjectDeletionRepository}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.storage.FileSystem
import com.helio.infrastructure.persistence.home.HomeSummaryRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.patchsets.PatchSetApplicationRepository
import com.helio.infrastructure.persistence.workspace.WorkspaceTeardownRepository
import org.slf4j.LoggerFactory

import java.net.InetAddress
import scala.collection.mutable.ListBuffer
import scala.concurrent.Future
import scala.util.{Failure, Success, Try}

final class ApiRoutes(
    dashboardRepo: DashboardRepository,
    panelRepo: PanelRepository,
    dataSourceRepo: DataSourceRepository,
    permissionRepo: ResourcePermissionRepository,
    fileSystem: FileSystem,
    connector: RestApiConnectorDriver,
    userRepo: UserRepository,
    userSessionRepo: UserSessionRepository,
    userPreferenceRepo: UserPreferenceRepository,
    pipelineRepo: PipelineRepository,
    pipelineStepRepo: PipelineStepRepository,
    pipelineRunCache: PipelineRunCache,
    sparkJobSubmitter: SparkJobSubmitter,
    pipelineRunRepo: PipelineRunRepository = null,
    apiTokenRepo: ApiTokenRepository = null,
    // HEL-216: first real caller of BinaryRefRepository.overwriteForNode (renamed from
    // overwriteForDataType by HEL-904 task 3.4)
    // (HEL-217 shipped the class with no wired caller). Nullable default
    // mirrors pipelineRunRepo — fixtures that don't pass one
    // simply skip the binary_refs write (PipelineRunService's null-checked
    // pattern).
    binaryRefRepo: BinaryRefRepository = null,
    // HEL-246: nullable default mirrors apiTokenRepo/binaryRefRepo above —
    // fixtures that don't pass one simply don't get the
    // /api/uploads/image routes mounted (imageUploadServiceOpt.fold(reject)).
    imageUploadRepo: ImageUploadRepository = null,
    googleClientId: String = "",
    googleClientSecret: String = "",
    googleRedirectUri: String = "",
    corsAllowedOrigins: Seq[String] = Seq("http://localhost:5173"),
    // HEL-287: default preserves existing test fixtures that construct
    // ApiRoutes without an explicit cookie config (dev-shaped: not Secure).
    cookieConfig: CookieConfig = CookieConfig(secure = false),
    // HEL-215 cycle-2 SSRF fix: real DNS resolution in production (never
    // overridden by Main.scala); tests may inject a fake resolver so a
    // known local-test-server hostname can be exercised end-to-end without
    // weakening the guard for any other host (see DataSourceService).
    dataSourceUrlResolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
    // HEL-215 cycle-3 fix: real (host-agnostic) denylist in production (never
    // overridden by Main.scala); tests may admit a single known-safe test
    // hostname without weakening the guard for any other host (see
    // DataSourceService — this is the seam that replaced the now-removed
    // "lying resolver" test pattern once fetchUrl started pinning the actual
    // TCP connection to the resolved address).
    dataSourceUrlIsBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr),
    // HEL-952: same fromEnv-once, real-in-production-never-overridden-by-Main convention as
    // dataSourceUrlResolveHost/dataSourceUrlIsBlocked above, threaded to every SQL-path
    // construction below (SourceService/PipelineService/PipelineRunService's InProcessPipelineEngine)
    // rather than each falling back to its own default independently.
    sqlUrlResolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
    sqlUrlIsBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr),
    // HEL-447: nullable-optional wiring mirrors apiTokenRepo/binaryRefRepo/
    // imageUploadRepo above — fixtures that don't pass an AlertRuleRepository
    // simply don't get the /api/alert-rules routes mounted
    // (alertRuleServiceOpt.fold(reject)). Appended last (rather than beside
    // the other nullable repos) so it stays purely additive for every
    // existing positional caller of this constructor.
    alertRuleRepo: AlertRuleRepository = null,
    // HEL-455: same nullable-optional wiring pattern as alertRuleRepo above —
    // fixtures that don't pass an AlertEventRepository simply don't get the
    // /api/alerts routes mounted (alertEventServiceOpt.fold(reject)).
    // Appended last for the same purely-additive reason.
    alertEventRepo: AlertEventRepository = null,
    // HEL-414: same nullable-optional wiring pattern as alertRuleRepo/
    // alertEventRepo above — fixtures that don't pass a
    // PipelineScheduleRepository simply don't get the
    // /api/pipelines/:id/schedule routes mounted
    // (pipelineScheduleServiceOpt.fold(reject)). Appended last for the same
    // purely-additive reason.
    pipelineScheduleRepo: PipelineScheduleRepository = null,
    // HEL-366: required (HEL-1295); /api/workspace/teardown is always mounted.
    // Unlike the nullable params above this is a raw
    // DbContext rather than a repository: WorkspaceTeardownRepository's
    // entire teardown transaction must run via `ctx.withUserContext` (design.md
    // Decision 3's hard constraint), which no existing repository exposes.
    dbContext: DbContext,
    // HEL-904 task 4.1: `metricRepo` removed outright — metrics no longer exist.
    // HEL-472 (420-A): same nullable-optional wiring pattern as the repos
    // above — fixtures that don't pass an AgentPreferencesRepository simply
    // don't get the /api/preferences routes mounted
    // (agentPreferencesServiceOpt.fold(reject)). Appended last for the same
    // purely-additive reason.
    agentPreferencesRepo: AgentPreferencesRepository = null,
    // HEL-478 (420-B): same nullable-optional wiring pattern as the repos
    // above — fixtures that don't pass an AgentMemoryRepository simply don't
    // get the /api/agent/memory routes mounted
    // (agentMemoryServiceOpt.fold(reject)). Appended last for the same
    // purely-additive reason.
    agentMemoryRepo: AgentMemoryRepository = null,
    // HEL-702: same nullable-optional wiring pattern as the repos above —
    // fixtures that don't pass an MfaRepository simply get an AuthService
    // built with `mfaService = None` (its own default), and neither the
    // authenticated MFA routes nor the public verify route are mounted.
    // Appended last for the same purely-additive reason.
    mfaRepo: MfaRepository = null,
    // HEL-477: same nullable-optional wiring pattern as the repos above —
    // fixtures that don't pass an AuditEventRepository get every mutating
    // service constructed with `auditService = null` (each service's own
    // `audit(...)` helper no-ops on `null` — see design.md Decision 1).
    auditEventRepo: AuditEventRepository = null,
    // HEL-505: same nullable-optional wiring pattern as the repos above — fixtures that don't pass
    // a PipelineRunGuardRepository get `pipelineRunService` constructed with `pipelineRunGuardRepo
    // = null`, which skips the rate-limit check entirely (PipelineRunService's own null-checked
    // pattern). Threaded explicitly (like pipelineRunRepo) rather than derived from `dbContext`
    // here, since `Main.scala`/`PipelineSchedulerService` also need the SAME instance for its
    // cleanup tick (design.md Decision 2) — mirrors pipelineRunRepo's own explicit-param wiring,
    // not `outputRepo`'s dbContext-derived one. Appended last for the same purely-additive reason.
    pipelineRunGuardRepo: PipelineRunGuardRepository = null,
    // HEL-505: explicit constructor param (default `fromEnv()`), NOT a private fromEnv()-only val
    // like rateLimitConfig/userTierConfig above — a spec needs to inject a small
    // `sourceFetchRateLimitPerWindow`/`maxConcurrent` to exercise the guard deterministically
    // (mirrors cookieConfig's own overridable-with-a-default convention, not rateLimitConfig's).
    pipelineRunGuardConfig: PipelineRunGuardConfig = PipelineRunGuardConfig.fromEnv(),
    // HEL-1093 (design.md Decision 1/2): same nullable-optional wiring pattern as
    // pipelineRunGuardRepo above — fixtures that don't pass a PipelineAutoRunDebounceRepository
    // simply get `dataSourceService` constructed with `autoRunTriggerService = null`, which skips
    // debounce-scheduling entirely. Threaded explicitly (like pipelineRunRepo/pipelineRunGuardRepo)
    // rather than derived from `dbContext` here, since `Main.scala`/`PipelineSchedulerService` also
    // need the SAME instance for its claim-and-fire tick pass (design.md Decision 3) — mirrors
    // pipelineRunGuardRepo's own explicit-param, single-instance-shared-across-both-sites wiring.
    autoRunDebounceRepo: PipelineAutoRunDebounceRepository = null,
    // HEL-1168 (design.md D6): same nullable-optional wiring pattern as the repos above --
    // fixtures/tests that don't pass a PipelineRunNotifyBus get `runRegistry` constructed with
    // `eventBus = null`, which keeps today's pure local-only broadcast (PipelineRunRegistrySpec's
    // existing tests are unaffected). `Main.scala` constructs the real one from `helio.db.*`
    // once per process and passes it here. Appended last for the same purely-additive reason.
    pipelineRunNotifyBus: PipelineRunNotifyBus = null,
    // HEL-1208: read once from env like rateLimitConfig/pipelineRunGuardConfig; a spec passes its own
    // value (e.g. a tiny rate limit) rather than depending on the process environment.
    productTelemetryConfig: ProductTelemetryConfig = ProductTelemetryConfig.fromEnv(),
    // HEL-1209: test seams so a spec can wire a counting Claude transport through EVERY Claude-bearing
    // service and assert the first-run path never touches it; production passes neither (Main.scala).
    claudeConfigProvider: () => Either[String, ClaudeConfig] = () => ClaudeConfig.fromEnv(),
    claudeTransportFactory: Option[String => ClaudeTransport] = None,
    // HEL-1271: owned by Main so the retention leaf can schedule against the same instance; null in
    // fixtures, where a DbContext-backed one is derived below (see `resolvedOutputHistoryRepo`).
    outputHistoryRepo: OutputHistoryRepository = null,
    // HEL-1276: owned by Main (shared with the retention service); derived from `dbContext` when absent.
    nodePayloadHistoryRepo: NodePayloadHistoryRepository = null,
    payloadHistoryConfig: PayloadHistoryConfig = PayloadHistoryConfig.fromEnv(),
    // HEL-1630: injectable (default `fromEnv()` once), so a spec passes a tiny general limit or a tiny draft-preview one
    // instead of depending on the process environment.
    rateLimitConfig: RateLimitConfig = RateLimitConfig.fromEnv(),
    draftPreviewConfig: DraftPreviewConfig = DraftPreviewConfig.fromEnv(),
    // HEL-1630: test-only seam, see DraftPreviewService.NodeHook; production never overrides it.
    draftPreviewAfterNode: DraftPreviewService.NodeHook = DraftPreviewService.NoHook,
    draftPreviewEngine: Option[InProcessPipelineEngine] = None
)(implicit system: ActorSystem[_])
    extends Directives
    with JsonProtocols {

  private val log = LoggerFactory.getLogger(getClass)

  private implicit val ec = system.executionContext
  private def transportFor(apiKey: String): ClaudeTransport =
    claudeTransportFactory.fold[ClaudeTransport](new HttpClaudeTransport(apiKey))(_(apiKey))
  private implicit val mat: Materializer = SystemMaterializer(system).materializer

  // One per-instance permit pool shared by the infer and multipart-create CSV routes.
  private val csvUploadGate = new CsvUploadGate(CsvUploadGate.maxConcurrentFromEnv())

  // HEL-477: constructed once, shared by every mutating service below —
  // `null` when no AuditEventRepository was passed (fixtures), matching the
  // rest of this file's nullable-optional convention.
  private val auditService: AuditService = Option(auditEventRepo).map(new AuditService(_)).orNull

  // HEL-1295: `dbContext` is required, so there is always a real OutputRepository; the services
  // that take one never receive null.
  private val outputRepo: OutputRepository = new OutputRepository(dbContext)
  // HEL-913 task 5.8a: threaded into `outputService` below so `CreateOutputRequest.rootId`
  // can be validated against the pipeline's real roots instead of silently ignored.
  private val pipelineRootRepo: PipelineRootRepository = new PipelineRootRepository(dbContext)
  private val nodeSnapshotRepo: NodeSnapshotRepository = new NodeSnapshotRepository(dbContext)
  // HEL-1271: Main's instance when passed, else one derived from `dbContext` so DB-backed fixtures
  // record history through the real path with no constructor churn. Named `resolved*` because the
  // plain names are the (nullable) constructor params above.
  val resolvedOutputHistoryRepo: OutputHistoryRepository =
    Option(outputHistoryRepo).getOrElse(new OutputHistoryRepository(dbContext))
  // HEL-1276: same derive-from-`dbContext` fallback as `resolvedOutputHistoryRepo`.
  val resolvedNodePayloadHistoryRepo: NodePayloadHistoryRepository =
    Option(nodePayloadHistoryRepo).getOrElse(new NodePayloadHistoryRepository(dbContext))
  // HEL-1093 (design.md Decision 2): built from `pipelineRootRepo` above and the explicitly
  // threaded `autoRunDebounceRepo` (nullable-optional, see that constructor param's own doc) --
  // `None` unless the debounce repo is present, so a fixture that passes none simply gets
  // `dataSourceService` constructed with `autoRunTriggerService = null` (debounce-scheduling
  // skipped entirely on every row-mutation call).
  val autoRunTriggerServiceOpt: Option[AutoRunTriggerService] =
    Option(autoRunDebounceRepo).map(debounceRepo =>
      new AutoRunTriggerService(pipelineRootRepo, pipelineRepo, pipelineStepRepo, dataSourceRepo, debounceRepo)
    )
  // HEL-590: ShareTokenValidatorImpl takes an Option repo (its own None-repo branch is a separate
  // optionality this ticket does not change), so the always-present repo is passed as `Some`.
  private val shareTokenRepo: ShareTokenRepository = new ShareTokenRepository(dbContext)
  private val shareTokenValidator = new ShareTokenValidatorImpl(Some(shareTokenRepo))

  // HEL-488: same nullable-optional wiring pattern as auditService above —
  // fixtures that don't pass an AuditEventRepository simply don't get the
  // GET /api/audit-events route mounted (see the `.fold(reject)` mount site
  // below). Unlike auditService (write path, several consuming services),
  // this Option is consumed by exactly one route class, so it stays local
  // rather than becoming a `...Opt` field mirrored on every service.
  private val auditEventRepoOpt: Option[AuditEventRepository] = Option(auditEventRepo)

  // Privileged callsite: resolvers here resolve ownership FOR the ACL check —
  // they must use *Internal variants (no user context at registry resolution time).
  private val registry = new ResourceTypeRegistry(
    ResourceType("dashboard",   id => dashboardRepo.findByIdInternal(DashboardId(id)).map(_.map(_.ownerId.value))),
    ResourceType("panel",       id => panelRepo.findByIdInternal(PanelId(id)).map(_.map(_.ownerId.value))),
    ResourceType("data-source", id => dataSourceRepo.findByIdInternal(DataSourceId(id)).map(_.map(_.ownerId.value))),
    ResourceType("pipeline",    id => pipelineRepo.findByIdInternal(PipelineId(id)).map(_.map(_.ownerId.value)))
  )

  private val authDirectives = new AuthDirectives(userSessionRepo, Option(apiTokenRepo))
  private val aclDirective   = new AclDirective(permissionRepo, registry, Some(shareTokenValidator))
  // HEL-495: same-instance-once construction as authDirectives/aclDirective above. Config is
  // read from env once here (fromEnv-once-inject-explicitly convention, design.md D6).
  private val rateLimitDirective = new RateLimitDirective(
    new InMemoryRateLimiter(),
    userSessionRepo,
    Option(apiTokenRepo),
    rateLimitConfig.requestsPerWindow,
    rateLimitConfig.windowSeconds
  )
  // HEL-505 (design.md Decision 6): a SEPARATE `RateLimitDirective` instance -- own
  // `InMemoryRateLimiter`, hence its own per-principal bucket map -- rather than reusing
  // `rateLimitDirective` above. `SourcePreviewRoutes`/`DataSourcePreviewRoutes` are always nested
  // INSIDE the general `/api` wrap (line ~736 below), so BOTH checks run on every matched
  // request; `InMemoryRateLimiter.tryAcquire` keys its bucket purely by principal, with no
  // per-route/per-limit scoping, so reusing the SAME instance for both would let one matched
  // request increment ONE shared counter twice (once via the general 120-default check, once via
  // this tighter one), silently halving the configured tighter limit's real capacity -- caught by
  // this ticket's own route-level test. A second, independent `InMemoryRateLimiter` instance
  // keeps the two budgets genuinely separate while still reusing `RateLimitDirective` itself
  // unmodified (design.md Decision 6's own framing).
  // HEL-1638 (C12): ONE limiter instance shared with the propose-time source-fetch budget below, so an inline rest/sql
  // dry-run fetch and an HTTP preview/infer draw from the same per-principal bucket.
  private val sourceFetchLimiter = new InMemoryRateLimiter()
  private val sourceFetchRateLimitDirective = new RateLimitDirective(
    sourceFetchLimiter,
    userSessionRepo,
    Option(apiTokenRepo),
    pipelineRunGuardConfig.sourceFetchRateLimitPerWindow,
    rateLimitConfig.windowSeconds
  )
  // HEL-1208: SEPARATE limiter instance (own bucket map), same reasoning as
  // `sourceFetchRateLimitDirective` above: `POST /api/events` is nested inside the general `/api`
  // wrap, so sharing that instance would count one request twice against one bucket.
  // HEL-1630: the draft-preview endpoint's OWN limiter (own bucket map, own 429 message), exempted from the general `/api`
  // bucket by path below so a drag spends only this budget.
  private val draftPreviewRateLimitDirective = new RateLimitDirective(
    new InMemoryRateLimiter(),
    userSessionRepo,
    Option(apiTokenRepo),
    draftPreviewConfig.requestsPerWindow,
    rateLimitConfig.windowSeconds,
    "Draft preview rate limit exceeded"
  )
  private val draftPreviewGate = new DraftPreviewGate(draftPreviewConfig.maxInFlight, draftPreviewConfig.maxInFlightPerPrincipal)
  // HEL-1743: `INSIGHT_REFRESH_RATE_LIMIT_PER_WINDOW` (default 6; non-numeric or < 1 falls back with a WARN), read once.
  private val insightRefreshRateLimitPerWindow: Int = {
    val default = 6
    sys.env.get("INSIGHT_REFRESH_RATE_LIMIT_PER_WINDOW") match {
      case None => default
      case Some(raw) =>
        raw.trim.toIntOption.filter(_ >= 1).getOrElse {
          log.warn(s"INSIGHT_REFRESH_RATE_LIMIT_PER_WINDOW='$raw' is not a whole number >= 1; using $default")
          default
        }
    }
  }
  private val productEventsRateLimitDirective = new RateLimitDirective(
    new InMemoryRateLimiter(),
    userSessionRepo,
    Option(apiTokenRepo),
    productTelemetryConfig.rateLimitPerWindow,
    rateLimitConfig.windowSeconds
  )
  // HEL-1743 D9: the insight refresh route's OWN limiter (own bucket map, own 429 message), nested inside the general `/api`
  // wrap like the others, so it is a separate budget: a refresh that is allowed here still counts once against the general one.
  private val insightRefreshRateLimitDirective = new RateLimitDirective(
    new InMemoryRateLimiter(),
    userSessionRepo,
    Option(apiTokenRepo),
    insightRefreshRateLimitPerWindow,
    rateLimitConfig.windowSeconds,
    "Insight refresh rate limit exceeded"
  )
  // HEL-1511: not private -- `Main` hands the SAME registry to the scheduler so a reaped run's terminal `failed` event
  // reaches the SSE subscribers (local fan-out plus the cross-instance bus) exactly like a run's own events.
  val runRegistry            = new PipelineRunRegistry(eventBus = pipelineRunNotifyBus)
  private val health         = new HealthRoutes()
  // HEL-116: propagates the Cloud Run trace id (X-Cloud-Trace-Context) into the
  // MDC for every request handled below, including the async onComplete error
  // logs in this file. Wrapped inside `cors` so it covers `health.routes` too
  // (Cloud Run tags health probes with a trace as well); one header read plus an
  // MDC put/remove is negligible and keeps the traced scope uniform.
  private val traceContext = new TraceContextDirective()

  // HEL-1574: builds every user-returning auth response with the saved preferences attached.
  private val userResponses     = new UserResponseAssembler(Option(userPreferenceRepo))
  private val accessChecker     = new AccessCheckerImpl(permissionRepo, registry)
  // HEL-703: read once, shared by authService (register/login/OAuth tier assignment) and
  // chatAccessServiceOpt (beta daily cap) below — mirrors cookieConfig's fromEnv-once convention.
  private val userTierConfig    = UserTierConfig.fromEnv()
  // HEL-702: same nullable-optional wiring pattern as apiTokenServiceOpt
  // below — fixtures that don't pass an MfaRepository get `mfaServiceOpt =
  // None`, which AuthService's own defaulted ctor param treats identically
  // to the feature being entirely absent (design.md D3).
  private val mfaServiceOpt: Option[MfaService] =
    Option(mfaRepo).map(new MfaService(_, userRepo, auditService, Option(userPreferenceRepo)))
  // HEL-1019: OAuthStateRepository doesn't touch the DB at construction time.
  private val oauthStateStore   = new OAuthStateRepository(dbContext)
  // HEL-1208: AuthService takes the product-event service as an Option (its own optionality is
  // unchanged by this ticket), so the always-present service is passed as `Some`.
  // HEL-1211: owner-only usage view; reads the rollup tables only via ProductUsageRepository.
  private val adminUsageService = new AdminUsageService(new ProductUsageRepository(dbContext), new StoredObjectDeletionRepository(dbContext), SystemClock)
  private val adminAccessService = new AdminAccessService(userRepo)

  private val productEventService = new ProductEventService(new ProductEventRepository(dbContext), SystemClock)
  private val authService       = new AuthService(userRepo, userTierConfig, mfaServiceOpt, auditService, oauthStateStore, Some(productEventService), Option(userPreferenceRepo))
  private val dashboardFolderService = new DashboardFolderService(new DashboardFolderRepository(dbContext), accessChecker)
  private val dashboardChangesService = new DashboardChangesService(new DashboardChangesRepository(dbContext))
  // HEL-1578: Home reuses the change-signal service for `dashboardIds` (never a second query).
  private val homeSummaryService = new HomeSummaryService(new HomeSummaryRepository(dbContext), dashboardChangesService, SystemClock)
  private val dashboardService  = new DashboardService(dashboardRepo, accessChecker, auditService, outputRepo)
  // HEL-822: same nullable-optional wiring pattern as connectorEntityServiceOpt below —
  // constructed early (before sourceService) so SourceService.createRest's legacy-url
  // dual-support path (task 1.2a) has a repository to synthesize an implicit Connector
  // through; reused (not re-constructed) at connectorEntityServiceOpt's site below.
  // HEL-1497: declared BEFORE `dataSourceService`, which takes it; a `private val` read before its initializer has
  // run is `null` (no compile error), which would silently disable the source-delete Connector cleanup.
  private val connectorRepo: ConnectorRepository = {
    val masterKeyProvider = new EnvMasterKeyProvider()
    val secretBackend     = new EncryptedSecretBackend(masterKeyProvider)
    val connectorCredentialRepo = new ConnectorCredentialRepository(dbContext, secretBackend)
    new ConnectorRepository(dbContext, connectorCredentialRepo)
  }
  // HEL-1087: constructed ahead of `panelService` (moved up from its former position below
  // `autoLayoutService`) so `panelService` can wire it in for `submitForm` — no behavior change
  // to `dataSourceService` itself, only its construction ORDER.
  private val dataSourceService = new DataSourceService(dataSourceRepo, fileSystem, dataSourceUrlResolveHost, dataSourceUrlIsBlocked, auditService, autoRunTriggerServiceOpt.orNull, connectorRepo)
  // HEL-904 task 4.1: `PanelService` no longer takes `dataTypeRepo`/
  // `metricRepo` — Text/Markdown's data-bound "Source mode" and metrics are
  // both removed outright.
  private val panelService      = new PanelService(panelRepo, accessChecker, dashboardRepo, auditService, outputRepo, dataSourceRepo, dataSourceService, fileSystem, nodeSnapshotRepo, new StoredObjectDeletionRepository(dbContext))
  // HEL-1193: one validator instance shared by the propose-time control checks below; the same
  // class (and eligibility function) PanelService constructs internally for the write path.
  private val outputControlsValidator = new OutputControlsValidator(outputRepo, nodeSnapshotRepo)
  private val proposalService   = new DashboardProposalService(dashboardService, panelService, outputRepo, outputControlsValidator, dataSourceRepo)
  // HEL-363: atomic replace-contents — reuses the same dashboardRepo/panelService/
  // accessChecker instances the other dashboard/panel services use.
  private val dashboardContentsService = new DashboardContentsService(dashboardRepo, panelService, accessChecker, auditService, outputRepo, outputControlsValidator, dataSourceRepo)
  // HEL-367: reuses the same dashboardRepo/panelRepo/accessChecker instances
  // the other dashboard/panel services use; PanelPacker (the pure geometry)
  // is invoked internally, no extra wiring needed here.
  private val autoLayoutService = new AutoLayoutService(dashboardRepo, panelRepo, accessChecker, auditService)
  // HEL-1628: owns its own engine; shares the run's URL-fetch seam and host guards but never PipelineRunService.
  private val sourceSampleService = new SourceSampleService(dataSourceRepo, fileSystem, connector, system, sqlUrlResolveHost, sqlUrlIsBlocked, pipelineRepo, pipelineStepRepo)
  private val sourceService     = new SourceService(dataSourceRepo, connector, auditService, connectorRepo, sqlUrlResolveHost, sqlUrlIsBlocked)
  // HEL-904 task 4.1: `DataTypeService`/`DataTypeRoutes` deleted outright —
  // DataTypes no longer exist.
  // HEL-365: builds the panel-capabilities report from Outputs/node
  // snapshots (design.md D6).
  private val panelCapabilityService = new PanelCapabilityService(outputRepo, nodeSnapshotRepo)
  // HEL-381: threads the same RestApiConnectorDriver instance sourceService already
  // receives — analyzeProposal's inline rest_api branch needs it (dataSourceRepo
  // above covers every other analyzeProposal branch).
  private val pipelineService   = new PipelineService(
    pipelineRepo, pipelineStepRepo, dataSourceRepo, connector, auditService, outputRepo,
    pipelineRootRepo = pipelineRootRepo,
    // HEL-913 task 7.1a: `addRoot`'s inline-source branch reuses these SAME instances
    // `POST /api/sources`/`POST /api/data-sources` already use (defined above).
    sourceService = sourceService,
    dataSourceService = dataSourceService
  )
  // HEL-466: only build the evaluation engine when both privileged repos it
  // needs are present — mirrors alertRuleServiceOpt/alertEventServiceOpt's
  // nullable-optional pattern below. `.orNull` feeds PipelineRunService's
  // nullable constructor param so fixtures that pass neither repo simply
  // skip the onRunSuccess evaluation hook.
  private val alertEvaluationServiceOpt: Option[AlertEvaluationService] =
    for {
      ruleRepo  <- Option(alertRuleRepo)
      eventRepo <- Option(alertEventRepo)
    } yield new AlertEvaluationService(ruleRepo, eventRepo, resolvedOutputHistoryRepo)
  // HEL-1743: the one catalog instance behind insight renders AND chat (an insight's `model` is validated against the same
  // allow-list, charged the same weights). Built once here, ahead of everything that reads it.
  private val claudeModelCatalog: ClaudeModelCatalog = ClaudeModelCatalog.fromEnv()
  // HEL-1743 D1/D2: insight renders. Built before `pipelineRunService` (which takes it as its post-success trigger) from
  // repositories only, so the run path holds no model client of its own. A missing `ANTHROPIC_API_KEY` leaves it wired but
  // unavailable: each render then records a no-model `failed` row and nobody is charged.
  private val insightHistoryService: OutputHistoryService =
    new OutputHistoryService(outputRepo, resolvedOutputHistoryRepo, resolvedNodePayloadHistoryRepo)
  private val insightRepository = new OutputInsightRepository(dbContext)
  val insightRenderService: InsightRenderService = {
    val serverDefault = claudeConfigProvider().toOption.map(_.model).getOrElse(ClaudeConfig.DefaultModel)
    val client: InsightModelClient = claudeConfigProvider() match {
      case Left(reason) =>
        log.warn(s"insight renders disabled (each render records a failed attempt): $reason")
        InsightModelClient.Unavailable
      case Right(claudeConfig) =>
        new ClaudeInsightClient(new ClaudeClient(claudeConfig, transportFor(claudeConfig.apiKey)), claudeModelCatalog)
    }
    new InsightRenderService(
      outputRepo, pipelineRepo, pipelineStepRepo, nodeSnapshotRepo, insightHistoryService, insightRepository,
      new AiPipelineQuotaGate.Live(userRepo, new AssistantDailyUsageRepository(dbContext), userTierConfig),
      new InsightRenderer(client), claudeModelCatalog, serverDefault, SystemClock, dbContext,
      new InsightAccess(outputRepo, accessChecker), modelAvailable = claudeConfigProvider().isRight
    )
  }

  // HEL-415: exposed (not private) so Main.scala can hand the same instance
  // to PipelineSchedulerService — scheduled runs reuse the manual-run path's
  // PipelineRunCache/PipelineRunRegistry instead of duplicating wiring.
  // HEL-758: threads the same RestApiConnectorDriver instance sourceService/
  // pipelineService already receive — runPipeline/previewStep now execute
  // rest_api sources in-process via InProcessPipelineEngine (design.md D3).
  // HEL-1106 (design.md D2): built once, ahead of pipelineRunService below (which needs it as a
  // constructor param) -- SAME ClaudeConfig.fromEnv() Left/Right log-warn pattern as
  // assistantServiceOpt, a fresh ClaudeClient/HttpClaudeTransport pair (never shared, mirroring
  // every other *ServiceOpt val's own convention). Degrades to AiStepClient.Unavailable (never
  // constructed) rather than failing ApiRoutes construction, so the backend still boots with no
  // ANTHROPIC_API_KEY (design.md D3).
  // HEL-1108 (design.md D8, design-gate N6): built from `dbContext` directly, NOT from
  // `chatAccessService` (declared below) -- referencing that val here would silently capture
  // `null` per Scala's declaration-order val initialization, with no compiler complaint. A missing
  // `ANTHROPIC_API_KEY` degrades `aiStepClient` to `AiStepClient.Unavailable` below -- an ungated
  // `ClaudeAiStepClient` is never constructible either way.
  private val aiStepClient: AiStepClient =
    claudeConfigProvider() match {
      case Left(reason) =>
        log.warn(s"pipeline 'analyzewithai' step disabled (falls back to ai-unavailable at run time): $reason")
        AiStepClient.Unavailable
      case Right(claudeConfig) =>
        val quotaGate = new AiPipelineQuotaGate.Live(userRepo, new AssistantDailyUsageRepository(dbContext), userTierConfig)
        new ClaudeAiStepClient(new ClaudeClient(claudeConfig, transportFor(claudeConfig.apiKey)), quotaGate)
    }

  val pipelineRunService = new PipelineRunService(
    pipelineRepo, pipelineStepRepo, dataSourceRepo, pipelineRunRepo,
    pipelineRunCache, runRegistry, fileSystem, binaryRefRepo,
    alertEvaluationServiceOpt.orNull, connector, auditService,
    // HEL-862: threads the same implicit ActorSystem this class already has,
    // so a scheduled/manual run over a URL-backed CSV source can re-fetch it.
    system,
    // HEL-952: PipelineRunService's `resolveHost`/`isBlocked` govern BOTH URL-backed source
    // fetches (csv/text/pdf/image) AND — now that InProcessPipelineEngine's SqlSource branch
    // enforces the connect-time guard — a real pipeline run over a SqlSource. Threads the SAME
    // sqlUrlResolveHost/sqlUrlIsBlocked this class already exposes for SourceService, so a real
    // run agrees with create-time validation on what counts as a blocked host.
    resolveHost = sqlUrlResolveHost,
    isBlocked = sqlUrlIsBlocked,
    // HEL-904 (task 3.1/3.14): resolves per-Output alert evaluation +
    // node_snapshots dual-write (`outputRepo`/`nodeSnapshotRepo` above).
    executionBackend = null,
    outputRepo = outputRepo,
    nodeSnapshotRepo = nodeSnapshotRepo,
    outputHistoryRepo = resolvedOutputHistoryRepo,
    nodePayloadRepo = resolvedNodePayloadHistoryRepo,
    payloadConfig = payloadHistoryConfig,
    aiStepClient = aiStepClient,
    // HEL-505: `pipelineRunGuardRepo` is `null` in fixtures that don't pass one (constructor
    // default `null`, purely additive) -- `pipelineRunGuardConfig` is always real (fromEnv-once
    // above), so a fixture that DOES pass a real `pipelineRunRepo` still gets a real (non-zero)
    // concurrency cap even without an explicit `PipelineRunGuardRepository`.
    pipelineRunGuardRepo = pipelineRunGuardRepo,
    guardConfig = pipelineRunGuardConfig,
    // HEL-1739: a successful real run cancels the pending dataset-write auto-run of the writes it read.
    autoRunDebounceRepo = autoRunDebounceRepo,
    // HEL-1743 D1: renders a pipeline's `on_run` insights after a real run's `succeeded` event, outside the writes chain.
    insightTrigger = insightRenderService
  )
  // HEL-906: /api/pipelines/:id/outputs and /api/outputs/:id.
  // HEL-947: moved below `pipelineRunService`'s own definition (was previously constructed
  // above it) so it can be threaded in here -- `OutputService.create`/`update` fire
  // `pipelineRunService.backfillOutputNode` off the request path on a newly-Output-bound node
  // that already has a materialized ancestor run (see OutputService.triggerBackfill's doc).
  private val outputService: OutputService =
    // HEL-906 task 2.5: threads the same `pipelineRunRepo` constructor param ApiRoutes already
    // takes (nullable, default `null`) -- fixtures that don't pass one simply get
    // `assertionStatus`'s null-checked `invalid = false` fallback, matching every other
    // nullable-optional collaborator in this file.
    new OutputService(
      outputRepo, panelRepo, accessChecker, auditService, pipelineRunRepo, nodeSnapshotRepo,
      pipelineRunService = pipelineRunService,
      pipelineRootRepo   = pipelineRootRepo
    )
  // HEL-1273: history + comparison read.
  private val outputHistoryService: OutputHistoryService = insightHistoryService
  // HEL-1742: insight render read. Takes only the two DB-backed repositories: no model client is reachable.
  private val outputInsightReadService: OutputInsightReadService =
    new OutputInsightReadService(insightRepository, new InsightAccess(outputRepo, accessChecker))
  // HEL-1206: provenance read (authenticated route + public variant below). Absent only when no
  // PipelineRunRepository was passed (the one genuinely optional input).
  private val provenanceServiceOpt: Option[ProvenanceService] =
    Option(pipelineRunRepo).map(runRepo =>
      new ProvenanceService(outputRepo, pipelineRepo, pipelineStepRepo, pipelineRootRepo, dataSourceRepo, runRepo, nodeSnapshotRepo)
    )
  // HEL-1786: dashboard-scoped panel status (freshness, run-finish trigger, data-invalid) for dashboard grantees.
  private val dashboardPanelStatusService =
    new DashboardPanelStatusService(panelRepo, outputRepo, pipelineRepo, pipelineRunRepo, resolvedOutputHistoryRepo, provenanceServiceOpt)
  // HEL-383: atomic pipeline-proposal apply — composes sourceService/
  // dataSourceService/pipelineService/pipelineRunService/dataTypeService,
  // all already constructed above, plus dataSourceRepo/dataTypeRepo for the
  // read-only lookups its own scaladoc documents (no direct DB writes).
  // HEL-1638 (C12): one source-fetch budget for every propose-time live fetch (pipeline proposals and patch-set previews).
  private val proposalSourceFetchBudget =
    new SourceFetchBudget(sourceFetchLimiter, pipelineRunGuardConfig.sourceFetchRateLimitPerWindow, rateLimitConfig.windowSeconds)
  private val pipelineProposalService = new PipelineProposalService(
    sourceService, dataSourceService, pipelineService, pipelineRunService,
    dataSourceRepo, outputRepo,
    proposalSourceFetchBudget
  )
  // HEL-387: atomic combined pipeline+dashboard proposal apply — composes the
  // already-constructed pipelineProposalService/proposalService (the latter
  // is DashboardProposalService, constructed above), no repository access of
  // its own.
  private val combinedProposalService = new CombinedProposalService(pipelineProposalService, proposalService)
  // HEL-1209: deterministic first-run builder over the same already-constructed services; takes no
  // Claude collaborator by construction and is mounted ungated by tier.
  private val firstRunDashboardService =
    new FirstRunDashboardService(
      dataSourceRepo, dataSourceService, pipelineProposalService, proposalService.apply,
      FirstRunDashboardService.chartTypeVia(panelService)
    )
  // HEL-1630: the live draft preview. Its engine is used only to walk supplied frames; every source and model path in its
  // context is replaced by a refusing stand-in, so the loaders this engine is built with are never reached.
  private val draftPreviewService = new DraftPreviewService(
    pipelineRepo, pipelineStepRepo, draftPreviewEngine.getOrElse(new InProcessPipelineEngine(fileSystem)), dataSourceRepo, draftPreviewAfterNode
  )
  // HEL-413: owner-scoped journal repository `PatchSetApplyService`'s successful-apply write and
  // `PatchSetUndoService`'s read both share -- constructed unconditionally (mirrors
  // patchSetApplyService's own always-constructed pattern below).
  private val patchSetApplicationRepo = new PatchSetApplicationRepository(dbContext)
  // HEL-1629: the atomic draft save (and its undo restore). Shares the repositories above, journals through
  // `patchSetApplicationRepo` and submits an optional run through the unchanged `pipelineRunService`.
  private val draftSaveService = new DraftSaveService(
    pipelineRepo, pipelineStepRepo, outputRepo, panelRepo, dataSourceRepo, pipelineRootRepo, patchSetApplicationRepo,
    auditEventRepo, pipelineRunService
  )
  // HEL-406: atomic patch-set apply — composes the same, already-constructed
  // per-resource services (panelService/dashboardService/dataSourceService/
  // dataTypeService/pipelineService) plus the repos/accessChecker its
  // pre-validation pass reads directly (design.md D2/D2a); no direct DB
  // writes of its own. HEL-413: also takes patchSetApplicationRepo, to
  // journal a successful (no `failure`) apply (design.md D2).
  private val patchSetApplyService = new PatchSetApplyService(
    panelService, dashboardService, dataSourceService, pipelineService,
    panelRepo, dashboardRepo, dataSourceRepo, pipelineRepo, pipelineStepRepo,
    accessChecker, patchSetApplicationRepo,
    // HEL-907 task 1.2: wires the `output` target.kind's own repo/service, mirroring every
    // other nullable-optional collaborator in this file (`.orNull`).
    outputRepo, outputService, sourceService
  )
  // HEL-408: read-only diff/impact preview -- reuses PatchSetApplyResolvers
  // (same package) for pre-validation; needs only the repos/accessChecker
  // its projection reads directly (design.md D1a/D4), never the per-resource
  // *Service instances apply's forward path writes through.
  private val patchSetPreviewService = new PatchSetPreviewService(
    panelRepo, dashboardRepo, dataSourceRepo, pipelineRepo, pipelineStepRepo,
    accessChecker,
    // HEL-1239: same nullable-optional `.orNull` as the apply service above -- a null here (no
    // DbContext) surfaces as a typed ServiceError from the output resolvers, never an NPE.
    outputRepo, sourceService, proposalSourceFetchBudget
  )
  // HEL-413: restores a successfully-journaled apply's edits (design.md D4/D5) -- composes the
  // same per-resource services/repos patchSetApplyService does (minus metricRepo/accessChecker,
  // which undo's own Phase-1/Phase-2 passes never need -- design.md D4/D4a), plus
  // patchSetApplicationRepo to load the journal row.
  private val patchSetUndoService = new PatchSetUndoService(
    panelService, dashboardService, dataSourceService, pipelineService,
    panelRepo, dashboardRepo, dataSourceRepo, pipelineRepo, pipelineStepRepo,
    patchSetApplicationRepo, outputRepo = outputRepo,
    draftRestore = new DraftRestore(draftSaveService, outputRepo, panelRepo, dashboardRepo)
  )
  // HEL-904 task 3.6/4.1: `BoundPanelService` (`POST /api/panels/bound`) is
  // deleted outright — design.md's P1.1 row lists it explicitly, and its
  // `PanelBindingSpec`/bound-`*Panel.scala` dependencies no longer exist
  // after this ticket's `PanelType` collapse.
  private val permissionService           = new PermissionService(permissionRepo, accessChecker)
  // HEL-590: /api/dashboards/:id/share-tokens.
  private val shareTokenService = new ShareTokenService(shareTokenRepo, accessChecker)
  private val pipelinePermissionService   = new PipelinePermissionService(permissionRepo, accessChecker)
  // Optional wiring mirrors the nullable constructor param: fixtures that
  // don't pass an ApiTokenRepository get session-only auth and no /api/tokens.
  // HEL-369: ApiTokenService now also takes pipelineRepo (always constructed
  // above, never null) to validate a create request's scopedPipelineIds.
  private val apiTokenServiceOpt          = Option(apiTokenRepo).map(new ApiTokenService(_, pipelineRepo, auditService))
  // HEL-1713: needs only `dbContext` (required), so it is mounted unconditionally like HomeSummaryRoutes.
  private val mcpRefreshFamilyService     = new McpRefreshFamilyService(new McpRefreshFamilyRepository(dbContext), auditService)
  // HEL-369: same nullable-optional wiring pattern as apiTokenServiceOpt
  // above — fixtures that don't pass a PipelineRunRepository simply don't
  // get the /api/hooks/run route mounted (hookTriggerServiceOpt.fold(reject)).
  private val hookTriggerServiceOpt: Option[HookTriggerService] =
    Option(pipelineRunRepo).map(new HookTriggerService(pipelineRunService, _, pipelineRepo))
  // HEL-246: same optional-wiring pattern — fixtures that don't pass an
  // ImageUploadRepository simply don't get the /api/uploads/image routes.
  private val imageUploadServiceOpt       = Option(imageUploadRepo).map(new ImageUploadService(_, fileSystem, auditService))
  // HEL-447: same optional-wiring pattern — fixtures that don't pass an
  // AlertRuleRepository simply don't get the /api/alert-rules routes.
  // HEL-904 (task 3.1): a rule's targetOutputId is validated against the (always present)
  // OutputRepository.
  private val alertRuleServiceOpt = Option(alertRuleRepo).map(new AlertRuleService(_, outputRepo))
  // HEL-455: same optional-wiring pattern — fixtures that don't pass an
  // AlertEventRepository simply don't get the /api/alerts routes.
  private val alertEventServiceOpt        = Option(alertEventRepo).map(new AlertEventService(_))
  // HEL-414: same optional-wiring pattern — fixtures that don't pass a
  // PipelineScheduleRepository simply don't get the
  // /api/pipelines/:id/schedule routes.
  private val pipelineScheduleServiceOpt  = Option(pipelineScheduleRepo).map(new PipelineScheduleService(_, pipelineRepo, auditService))
  // HEL-904 task 4.1: `MetricService`/`MetricRoutes` deleted outright —
  // metrics no longer exist.
  // HEL-472 (420-A): same optional-wiring pattern — fixtures that don't pass
  // an AgentPreferencesRepository simply don't get the /api/preferences
  // routes.
  private val agentPreferencesServiceOpt  = Option(agentPreferencesRepo).map(new AgentPreferencesService(_))
  // HEL-478 (420-B): same optional-wiring pattern — fixtures that don't pass
  // an AgentMemoryRepository simply don't get the /api/agent/memory routes.
  // HEL-531 (420-E): also requires agentPreferencesServiceOpt (AgentMemoryService's new
  // AgentPreferencesService dependency, design.md Decision 4) — a fixture that passes
  // agentMemoryRepo without agentPreferencesRepo (none currently do) simply doesn't get the
  // /api/agent/memory routes either, same nullable-optional discipline as every other pair here.
  private val agentMemoryServiceOpt: Option[AgentMemoryService] =
    for {
      memoryRepo      <- Option(agentMemoryRepo)
      preferencesSvc  <- agentPreferencesServiceOpt
    } yield new AgentMemoryService(memoryRepo, preferencesSvc)
  // HEL-663: /api/assistant-conversations. fileSystem is always present (a required,
  // non-nullable constructor param) — this is the same FileSystem instance dataSourceService/
  // pipelineRunService/imageUploadServiceOpt already share, no new selection logic (design.md D2).
  private val assistantConversationService: AssistantConversationService =
    new AssistantConversationService(new AssistantConversationRepository(dbContext), fileSystem)
  // HEL-703: the tier gate. DashboardAuthoringRoutes/RefinementRoutes take it as an Option (their
  // own optionality is unchanged by this ticket), so they are passed `Some(chatAccessService)`.
  private val chatAccessService: ChatAccessService =
    new ChatAccessService(userRepo, new AssistantDailyUsageRepository(dbContext), userTierConfig)
  // HEL-704 design.md D6: same fromEnv-once-inject-explicitly convention as ClaudeConfig above --
  // a missing RESEND_API_KEY/HELIO_EMAIL_FROM degrades ONLY POST /api/beta-access/request to its
  // own 503 (BetaAccessError.EmailUnconfigured), never the whole backend boot. Constructed once
  // here (not per-request) since HttpResendEmailSender is a cheap, stateless wrapper over the
  // shared Pekko HTTP client, mirroring HttpClaudeTransport's own reuse.
  private val emailSenderOpt: Option[EmailSender] =
    EmailConfig.fromEnv() match {
      case Left(reason) =>
        log.warn(s"POST /api/beta-access/request will return 503 (email unconfigured): $reason")
        None
      case Right(config) =>
        Some(new HttpResendEmailSender(config))
    }
  // HEL-704: /api/beta-access. emailSenderOpt is an independently nullable dependency
  // (env-sourced) -- a missing one degrades only the request-access flow internally
  // (design.md D6), never the whole route family.
  private val betaAccessService: BetaAccessService =
    new BetaAccessService(new InviteCodeRepository(dbContext), userRepo, userTierConfig, emailSenderOpt)
  // HEL-391: dependency-free, mirrors ConnectorRoutes/ConnectorRegistry — no
  // repository, so no nullable-optional wiring needed.
  private val pipelineShapeService        = new PipelineShapeService()
  // HEL-1136: dependency-free, mirrors pipelineShapeService immediately above — no
  // repository, so no nullable-optional wiring needed.
  private val pipelineStepCatalogService  = new PipelineStepCatalogService()
  // HEL-366: /api/workspace/teardown (WorkspaceRoutes takes it as an Option; passed `Some`).
  private val workspaceTeardownService: WorkspaceTeardownService =
    new WorkspaceTeardownService(new WorkspaceTeardownRepository(dbContext), fileSystem, auditService)
  // HEL-821: /api/connectors routes. `EncryptedSecretBackend`/`EnvMasterKeyProvider` are consumed as-is (HEL-536) --
  // no new encryption mechanism here (design.md).
  // HEL-822 design.md Decision 5 (revised, round-4 CR2): wires the real `dependentCount`
  // seam here (not `Main.scala` — the original design draft's wrong file) — `dataSourceRepo`
  // is already in scope at this construction site. Reuses `connectorRepo` (constructed
  // above, alongside `sourceService`) instead of building a second `ConnectorRepository`.
  private val connectorEntityService: ConnectorEntityService =
    // HEL-879 design.md Decision 5: reuses the existing dataSourceUrl*
    // seam/defaults rather than adding a second one.
    new ConnectorEntityService(
      connectorRepo,
      dependentCount = (id: ConnectorId) => dataSourceRepo.countRestSourcesReferencing(id),
      resolveHost = dataSourceUrlResolveHost,
      isBlocked = dataSourceUrlIsBlocked
    )
  // HEL-955: completion routes.
  // Expiry read once from env (design.md D9: min(configured, 24h)) -- fromEnv-once convention.
  private val connectorCompletionTokenRepo: ConnectorCompletionTokenRepository =
    new ConnectorCompletionTokenRepository(dbContext)
  private val connectorCompletionService: ConnectorCompletionService =
    new ConnectorCompletionService(
      connectorRepo,
      connectorCompletionTokenRepo,
      defaultExpiry = ConnectorCompletionService.clampExpiry(sys.env.get("CONNECTOR_COMPLETION_EXPIRY_MINUTES"))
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
  private val workspaceContextService = new WorkspaceContextService(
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
    Some(pipelineStepRepo)
  )
  // HEL-397: the authoring routes' persistence collaborator.
  private val authoringConversationRepo = new AuthoringConversationRepository(dbContext)
  // HEL-392 (extended by HEL-397): gated on ClaudeConfig.fromEnv() — a missing ANTHROPIC_API_KEY
  // degrades ONLY this route family to a clean 503, never a startup failure (mirrors HEL-390 D6's
  // "no forced startup requirement"). Composes the already-constructed workspaceContextService/panelCapabilityService/
  // proposalService above, plus a fresh ClaudeClient over the production HttpClaudeTransport.
  private val dashboardAuthoringServiceOpt: Option[DashboardAuthoringService] =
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
  private val refinementServiceOpt: Option[RefinementService] =
    claudeConfigProvider() match {
      case Left(reason) =>
        log.warn(s"POST /api/refinements disabled: $reason")
        None
      case Right(claudeConfig) =>
        val claudeClient = new ClaudeClient(claudeConfig, transportFor(claudeConfig.apiKey))
        Some(new RefinementService(refinementGrounding, patchSetPreviewService, claudeClient, authoringConversationRepo))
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
  private val assistantServiceOpt: Option[AssistantService] =
    claudeConfigProvider() match {
      case Left(reason) =>
        log.warn(s"POST /api/assistant-conversations/:id/converse disabled: $reason")
        None
      case Right(claudeConfig) =>
        val claudeClient           = new ClaudeClient(claudeConfig, transportFor(claudeConfig.apiKey))
        val workspaceSearchService = new WorkspaceSearchService(dashboardService, dataSourceService, outputRepo, pipelineService, workspaceContextService)
        Some(new AssistantService(claudeClient, workspaceSearchService, panelCapabilityService, proposalService, pipelineProposalService, combinedProposalService, patchSetPreviewService, sourceService))
    }

  // HEL-1755: the allow-list/weights (shared catalog) and the server default (`CLAUDE_MODEL`), read once at wiring.
  private val assistantModelPolicy: AssistantModelPolicy =
    new AssistantModelPolicy(
      claudeModelCatalog,
      claudeConfigProvider().toOption.map(_.model).getOrElse(ClaudeConfig.DefaultModel)
    )

  // HEL-1745: `POST /api/dashboards/:id/ask` and `/api/outputs/:id/ask`. Its own client (like every Claude-bearing
  // service here); no key degrades the routes to 503. Reads use only the explicit-SQL gates in `AskAccess`.
  private val askAccess: AskAccess =
    new AskAccess(accessChecker, outputRepo, pipelineService, panelRepo)
  private val askDataServiceOpt: Option[AskDataService] =
    claudeConfigProvider() match {
      case Left(reason) =>
        log.warn(s"POST /api/dashboards/:id/ask and /api/outputs/:id/ask disabled: $reason")
        None
      case Right(claudeConfig) =>
        val claudeClient = new ClaudeClient(claudeConfig, transportFor(claudeConfig.apiKey))
        Some(new AskDataService(claudeClient, assistantModelPolicy, askAccess, new AskReads(outputRepo, panelRepo, nodeSnapshotRepo, outputService, outputHistoryService)))
    }

  private val auth  = new AuthRoutes(authService, authDirectives, cookieConfig)
  private val oauth = new OAuthRoutes(authService, googleClientId, googleClientSecret, googleRedirectUri, cookieConfig)
  // HEL-702: constructed once (like auth/oauth above), not per-request — its
  // public `verifyRoute` has no identity to resolve, and its authenticated
  // `authenticatedRoutes(user)` is a method taking the identity the
  // `authenticate` block below already resolved.
  private val mfaRoutesOpt: Option[MfaRoutes] = mfaServiceOpt.map(new MfaRoutes(_, cookieConfig))

  private val corsSettings = CorsSettings.defaultSettings
    .withAllowedOrigins(HttpOriginMatcher(corsAllowedOrigins.map(HttpOrigin(_)): _*))
    .withAllowedMethods(Seq(HttpMethods.GET, HttpMethods.POST, HttpMethods.PUT, HttpMethods.PATCH, HttpMethods.DELETE, HttpMethods.HEAD, HttpMethods.OPTIONS))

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

  val routes: Route =
    handleRejections(TopLevelErrorHandlers.corsRejectionHandler) {
    cors(corsSettings) {
      handleExceptions(TopLevelErrorHandlers.topLevelExceptionHandler) {
      handleRejections(TopLevelErrorHandlers.topLevelRejectionHandler) {
      traceContext.withTraceContext {
      health.routes ~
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
            rateLimitDirective.rateLimit(exempt = DraftPreviewRoutes.isDraftPreviewRequest) {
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
              pathPrefix("auth") { concat(auth.routes, oauth.routes, mfaRoutesOpt.fold(reject: Route)(_.verifyRoute)) },
              // HEL-955 design.md D5 / HEL-1923: the connector completion routes, so an unauthenticated human (or one
              // whose browser holds a stale session cookie) can complete a pending Connector out-of-band, while a VALID
              // session is still checked against ownership inside the service. Mounted ahead of
              // optionalAuthenticate, which would `401` a present-but-unresolvable credential before the completion
              // token is even read. The gate MUST be the non-consuming pathPrefixTest: the routes match the full
              // path("connectors" / "completion" ...) themselves. Still behind rate-limiting and CSRF (both wrap this
              // whole branch already); any non-matching request under the prefix falls through to the branches below.
              pathPrefixTest("connectors" / "completion") {
                authDirectives.completionIdentity { userOpt =>
                  new ConnectorCompletionRoutes(connectorCompletionService, userOpt).routes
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
                              complete(StatusCodes.OK, UserPreferences(prefs.accentColor, prefs.zoomLevels, prefs.contextListWidth, prefs.contextListCollapsed, prefs.typeStyle, prefs.density, prefs.motion, prefs.dashboardTabs, prefs.assistantModel))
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
                  new DashboardChangesRoutes(dashboardChangesService, authenticatedUser).routes,
                  new DashboardPanelStatusRoutes(dashboardPanelStatusService, aclDirective, authenticatedUser).routes,
                  new DashboardRoutes(dashboardService, authenticatedUser).routes,
                  new DashboardSnapshotRoutes(dashboardService, authenticatedUser).routes,
                  // HEL-904: `BoundPanelRoutes`/`POST /api/panels/bound` removed
                  // alongside `BoundPanelService` (see its deletion note above).
                  new PanelRoutes(panelService, authenticatedUser).routes,
                  new PermissionRoutes(permissionService, authenticatedUser).routes,
                  new ShareTokenRoutes(shareTokenService, authenticatedUser).routes,
                  new DataSourceRoutes(dataSourceService, authenticatedUser, Some(csvUploadGate), Some(sourceService.configEdit)).routes,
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
                  new DataSourcePreviewRoutes(dataSourceService, authenticatedUser, sourceFetchRateLimitDirective, pipelineRunGuardConfig.sourceFetchRateLimitPerWindow, Some(csvUploadGate), sourceSampleService).routes,
                  new SourceRoutes(sourceService, authenticatedUser).routes,
                  new SourcePreviewRoutes(sourceService, authenticatedUser, sourceFetchRateLimitDirective, pipelineRunGuardConfig.sourceFetchRateLimitPerWindow).routes,
                  new ConnectorRoutes(authenticatedUser).routes,
                  // HEL-821: `ConnectorEntityRoutes` is distinct from `ConnectorRoutes` above
                  // (design.md Decision 7) -- serves the new /api/connectors entity CRUD surface,
                  // HEL-955 task 5.1: mounted BEFORE ConnectorEntityRoutes so the literal
                  // "pending" path segment is never shadowed by ConnectorEntityRoutes'
                  // `ConnectorIdSegment` matcher.
                  new ConnectorPendingRoutes(connectorCompletionService, authenticatedUser).routes,
                  new ConnectorEntityRoutes(connectorEntityService, authenticatedUser).routes,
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
                  new PipelineContextAnalyzeRoutes(pipelineService, authenticatedUser).routes,
                  // HEL-1630: `POST /api/pipelines/:id/draft-preview`; MUST precede PipelineRoutes for the same shadowing
                  // reason as above.
                  new DraftPreviewRoutes(draftPreviewService, authenticatedUser, draftPreviewRateLimitDirective, draftPreviewGate, draftPreviewConfig).routes,
                  new PipelineDraftRoutes(draftSaveService, authenticatedUser).routes,
                  new PipelineRoutes(pipelineService, authenticatedUser, Some(draftSaveService)).routes,
                  new PipelineStepRoutes(pipelineService, authenticatedUser).routes,
                  // HEL-906: `/api/pipelines/:id/outputs` + `/api/outputs/:id`.
                  new OutputRoutes(outputService, authenticatedUser, Some(outputHistoryService), Some((resolvedNodePayloadHistoryRepo, payloadHistoryConfig)), Some(outputInsightReadService), Some(InsightRefreshWiring(insightRenderService, insightRefreshRateLimitDirective, insightRefreshRateLimitPerWindow))).routes,
                  provenanceServiceOpt.fold(reject: Route)(svc => new ProvenanceRoutes(svc, authenticatedUser).routes),
                  new PipelineProposalRoutes(pipelineProposalService, authenticatedUser).routes,
                  // HEL-387: brand-new top-level `proposals` prefix (design.md
                  // D6) — shares no path space with any existing route, so
                  // mount order relative to the others is irrelevant.
                  new CombinedProposalRoutes(combinedProposalService, authenticatedUser).routes,
                  new FirstRunRoutes(firstRunDashboardService, authenticatedUser).routes,
                  // HEL-406: brand-new top-level `patch-sets` prefix (mirrors
                  // `proposals` above) — shares no path space with any
                  // existing route, so mount order is irrelevant.
                  new PatchSetRoutes(patchSetApplyService, patchSetPreviewService, authenticatedUser).routes,
                  // HEL-413: brand-new `patch-sets/:id/undo` path (id = applicationId) — own
                  // route file since it's a path-segment id, unlike apply/preview's bare
                  // PatchSet-in-body shape; mount order relative to PatchSetRoutes is irrelevant.
                  new PatchSetUndoRoutes(patchSetUndoService, authenticatedUser).routes,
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
                  // HEL-663: /api/assistant-conversations. HEL-665 (reopened composer ticket)
                  // design.md D3/D4: assistantServiceOpt is passed in as an independently
                  // nullable dependency — only the POST /:id/converse route checks it and
                  // degrades to its own 503 when it's None.
                  new AssistantConversationRoutes(
                    assistantConversationService, assistantServiceOpt, chatAccessService, authenticatedUser,
                    assistantModelPolicy, userId => userPreferenceRepo.getPreferences(userId).map(_.assistantModel)
                  ).routes,
                  new AssistantModelRoutes(
                    assistantModelPolicy, chatAccessService, authenticatedUser,
                    userId => userPreferenceRepo.getPreferences(userId).map(_.assistantModel)
                  ).routes,
                  // HEL-371: WorkspaceRoutes takes the teardown service as an Option (its own
                  // optionality is unchanged by this ticket) and gates only its `.../teardown`
                  // sub-route on it (design.md D2).
                  new WorkspaceRoutes(Some(workspaceTeardownService), workspaceContextService, authenticatedUser).routes,
                  // HEL-392: mounted UNCONDITIONALLY (unlike the `.fold(reject)`-gated route
                  // families above) — a missing ANTHROPIC_API_KEY must degrade this specific
                  // route to a clean 503, not a bare 404 that looks like the path doesn't exist
                  // (task 4.2). DashboardAuthoringRoutes itself handles the `None` case.
                  new DashboardAuthoringRoutes(dashboardAuthoringServiceOpt, authenticatedUser, Some(chatAccessService)).routes,
                  // HEL-1745: mounted UNCONDITIONALLY (a missing key is a 503, not a 404); signed-in dashboard/Output grantees only.
                  new AskRoutes(askDataServiceOpt, askAccess, chatAccessService, assistantModelPolicy, authenticatedUser).routes,
                  // HEL-411: mounted UNCONDITIONALLY, same reasoning as DashboardAuthoringRoutes
                  // above — a missing ANTHROPIC_API_KEY/DbContext must degrade this route to a
                  // clean 503, not a bare 404. RefinementRoutes itself handles the `None` case.
                  new RefinementRoutes(refinementServiceOpt, authenticatedUser, Some(chatAccessService)).routes,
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
                  new BetaAccessRoutes(betaAccessService, authenticatedUser, Option(userPreferenceRepo)).routes,
                  // HEL-488: same `.fold(reject)`-gated optional-wiring pattern as the repos
                  // above — fixtures that don't pass an AuditEventRepository simply don't get
                  // the GET /api/audit-events route mounted.
                  auditEventRepoOpt.fold(reject: Route)(repo => new AuditEventRoutes(repo, authenticatedUser).routes),
                  // HEL-1208: write-only product-telemetry ingestion, own rate limiter.
                  new ProductEventRoutes(productEventService, authenticatedUser, productEventsRateLimitDirective, productTelemetryConfig.rateLimitPerWindow).routes,
                  // HEL-1211: owner-only aggregate usage view; the gate is server-side (AdminAccessService).
                  new AdminUsageRoutes(adminAccessService, adminUsageService, authenticatedUser).routes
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
