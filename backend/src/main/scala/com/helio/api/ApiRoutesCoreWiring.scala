package com.helio.api

import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.stream.{Materializer, SystemMaterializer}
import com.helio.infrastructure.ai.{ClaudeTransport, HttpClaudeTransport}
import com.helio.api.http._
import com.helio.api.routes.HealthRoutes
import com.helio.api.routes.pipelines._
import com.helio.domain.model.{DashboardId, DataSourceId, PanelId, PipelineId}
import com.helio.infrastructure.email.EmailProvider
import com.helio.infrastructure.persistence.auth.EmailLinkTokenRepository
import com.helio.services.auth.{EmailVerificationService, PasswordResetService}
import com.helio.services.auth.{AuthService, LoginThrottle, LoginThrottleConfig, MfaService, UserResponseAssembler, UserTierConfig}
import com.helio.domain.features.FeatureFlagResolver
import com.helio.services.features.FeatureGate
import com.helio.services.home.HomeSummaryService
import com.helio.services.sharing.ShareTokenValidatorImpl
import com.helio.infrastructure.persistence.sharing.ShareTokenRepository
import com.helio.services.dashboards.{DashboardChangesService, DashboardFolderService, DashboardService}
import com.helio.services.folders.ResourceFolderService
import com.helio.infrastructure.persistence.folders.ResourceFolderRepository
import com.helio.services.pipelines.draftpreview.{DraftPreviewConfig, DraftPreviewGate}
import com.helio.services.pipelines.{AutoRunTriggerService, PipelineRunGuardConfig}
import com.helio.services.ratelimit.{InMemoryRateLimiter, RateLimitConfig, TopologyLog}
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.services.audit.AuditService
import com.helio.domain.util.{Clock, SystemClock}
import com.helio.infrastructure.persistence.telemetry.ProductEventRepository
import com.helio.services.telemetry.{ProductEventService, ProductTelemetryConfig}
import com.helio.infrastructure.persistence.telemetry.ProductUsageRepository
import com.helio.services.auth.AdminAccessService
import com.helio.services.telemetry.AdminUsageService
import com.helio.infrastructure.persistence.auth.{ApiTokenRepository, LoginAttemptRepository, MfaRepository, OAuthStateRepository, ResourcePermissionRepository, UserPreferenceRepository, UserRepository, UserSessionRepository}
import com.helio.infrastructure.persistence.pipelines.{NodePayloadHistoryRepository, NodeSnapshotRepository, OutputHistoryRepository, OutputRepository, PipelineAutoRunDebounceRepository, PipelineRepository, PipelineRootRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.dashboards.{DashboardChangesRepository, DashboardFolderRepository, DashboardRepository}
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, StoredObjectDeletionRepository}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.home.HomeSummaryRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import org.slf4j.Logger
import java.util.concurrent.TimeUnit
import scala.concurrent.duration.FiniteDuration

/** HEL-1983: part of `ApiRoutes`' service wiring (infrastructure, rate limits, auth and core services), moved verbatim out of `ApiRoutes`'s
 *  class body. The vals are constructed here, in the order they were declared there; `ApiRoutes` constructs the
 *  holders in sequence. Holders share one instance of each collaborator and add no state of their own. */
private[api] final class ApiRoutesCoreWiring(
    dashboardRepo: DashboardRepository,
    panelRepo: PanelRepository,
    dataSourceRepo: DataSourceRepository,
    permissionRepo: ResourcePermissionRepository,
    userRepo: UserRepository,
    userSessionRepo: UserSessionRepository,
    userPreferenceRepo: UserPreferenceRepository,
    pipelineRepo: PipelineRepository,
    pipelineStepRepo: PipelineStepRepository,
    apiTokenRepo: ApiTokenRepository,
    dbContext: DbContext,
    mfaRepo: MfaRepository,
    auditEventRepo: AuditEventRepository,
    pipelineRunGuardConfig: PipelineRunGuardConfig,
    autoRunDebounceRepo: PipelineAutoRunDebounceRepository,
    pipelineRunNotifyBus: PipelineRunNotifyBus,
    productTelemetryConfig: ProductTelemetryConfig,
    claudeTransportFactory: Option[String => ClaudeTransport],
    outputHistoryRepo: OutputHistoryRepository,
    nodePayloadHistoryRepo: NodePayloadHistoryRepository,
    rateLimitConfig: RateLimitConfig,
    draftPreviewConfig: DraftPreviewConfig,
    loginThrottleConfig: LoginThrottleConfig,
    loginThrottleClock: Clock,
    // HEL-2093: whether the e2e-only test hooks are mounted; decided once by `ApiRoutes` (see `TestHooksConfig`).
    private[api] val testHooksConfig: TestHooksConfig,
    // HEL-1715: the sender (beta-request mail) and app origin; verification and welcome mail need both.
    private[api] val emailProvider: EmailProvider,
    emailSendDeadlineMillis: Long,
    // HEL-837: per-address limiting; the env map is passed in (decided once by `ApiRoutes`), never read here.
    clientIpEnv: Map[String, String],
    clientIpClock: Clock,
    clientIpTopologyLog: Option[TopologyLog],
    // HEL-2216: the process's one resolver; shared by every user response (`userResponses`) and by `featureGate`.
    private[api] val featureFlags: FeatureFlagResolver,
    log: Logger
)(implicit system: ActorSystem[_]) {


  private implicit val ec = system.executionContext
  private[api] def transportFor(apiKey: String): ClaudeTransport =
    claudeTransportFactory.fold[ClaudeTransport](new HttpClaudeTransport(apiKey))(_(apiKey))
  private implicit val mat: Materializer = SystemMaterializer(system).materializer

  // One per-instance permit pool shared by the infer and multipart-create CSV routes.
  private[api] val csvUploadGate = new CsvUploadGate(CsvUploadGate.maxConcurrentFromEnv())

  // HEL-477: constructed once, shared by every mutating service below —
  // `null` when no AuditEventRepository was passed (fixtures), matching the
  // rest of this file's nullable-optional convention.
  private[api] val auditService: AuditService = Option(auditEventRepo).map(new AuditService(_)).orNull

  // HEL-1295: `dbContext` is required, so there is always a real OutputRepository; the services
  // that take one never receive null.
  private[api] val outputRepo: OutputRepository = new OutputRepository(dbContext)
  // HEL-913 task 5.8a: threaded into `outputService` below so `CreateOutputRequest.rootId`
  // can be validated against the pipeline's real roots instead of silently ignored.
  private[api] val pipelineRootRepo: PipelineRootRepository = new PipelineRootRepository(dbContext)
  private[api] val nodeSnapshotRepo: NodeSnapshotRepository = new NodeSnapshotRepository(dbContext)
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
  private[api] val shareTokenRepo: ShareTokenRepository = new ShareTokenRepository(dbContext)
  private val shareTokenValidator = new ShareTokenValidatorImpl(Some(shareTokenRepo))

  // HEL-488: same nullable-optional wiring pattern as auditService above —
  // fixtures that don't pass an AuditEventRepository simply don't get the
  // GET /api/audit-events route mounted (see the `.fold(reject)` mount site
  // below). Unlike auditService (write path, several consuming services),
  // this Option is consumed by exactly one route class, so it stays local
  // rather than becoming a `...Opt` field mirrored on every service.
  private[api] val auditEventRepoOpt: Option[AuditEventRepository] = Option(auditEventRepo)

  // Privileged callsite: resolvers here resolve ownership FOR the ACL check —
  // they must use *Internal variants (no user context at registry resolution time).
  private val registry = new ResourceTypeRegistry(
    ResourceType("dashboard",   id => dashboardRepo.findByIdInternal(DashboardId(id)).map(_.map(_.ownerId.value))),
    ResourceType("panel",       id => panelRepo.findByIdInternal(PanelId(id)).map(_.map(_.ownerId.value))),
    ResourceType("data-source", id => dataSourceRepo.findByIdInternal(DataSourceId(id)).map(_.map(_.ownerId.value))),
    ResourceType("pipeline",    id => pipelineRepo.findByIdInternal(PipelineId(id)).map(_.map(_.ownerId.value)))
  )

  private[api] val authDirectives = new AuthDirectives(userSessionRepo, Option(apiTokenRepo))
  private[api] val aclDirective   = new AclDirective(permissionRepo, registry, Some(shareTokenValidator))
  // HEL-495: same-instance-once construction as authDirectives/aclDirective above. Config is
  // read from env once here (fromEnv-once-inject-explicitly convention, design.md D6).
  // HEL-2093: the general limiter is a named val so the e2e test hook resets THIS store (and no other limiter).
  private[api] val generalRateLimiter = new InMemoryRateLimiter()
  // HEL-837: per-address limits (a credential-less request, sign-up, sign-in, Google start) and the hop-count monitor.
  private[api] val clientIp = new ClientIpWiring(
    clientIpEnv, rateLimitConfig.windowSeconds, clientIpClock, clientIpTopologyLog.getOrElse(ClientIpWiring.slf4jLog(log)), log
  )
  private[api] val clientIpLimiter: ClientIpRateLimiter = clientIp.limiter
  private[api] val rateLimitDirective = new RateLimitDirective(
    generalRateLimiter,
    userSessionRepo,
    Option(apiTokenRepo),
    rateLimitConfig.requestsPerWindow,
    rateLimitConfig.windowSeconds,
    credentialless = clientIpLimiter.limit(clientIp.config.anonymous)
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
  private[api] val sourceFetchLimiter = new InMemoryRateLimiter()
  private[api] val sourceFetchRateLimitDirective = new RateLimitDirective(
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
  private[api] val draftPreviewRateLimitDirective = new RateLimitDirective(
    new InMemoryRateLimiter(),
    userSessionRepo,
    Option(apiTokenRepo),
    draftPreviewConfig.requestsPerWindow,
    rateLimitConfig.windowSeconds,
    "Draft preview rate limit exceeded"
  )
  private[api] val draftPreviewGate = new DraftPreviewGate(draftPreviewConfig.maxInFlight, draftPreviewConfig.maxInFlightPerPrincipal)
  // HEL-1743: `INSIGHT_REFRESH_RATE_LIMIT_PER_WINDOW` (default 6; non-numeric or < 1 falls back with a WARN), read once.
  private[api] val insightRefreshRateLimitPerWindow: Int = {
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
  private[api] val productEventsRateLimitDirective = new RateLimitDirective(
    new InMemoryRateLimiter(),
    userSessionRepo,
    Option(apiTokenRepo),
    productTelemetryConfig.rateLimitPerWindow,
    rateLimitConfig.windowSeconds
  )
  // HEL-1743 D9: the insight refresh route's OWN limiter (own bucket map, own 429 message), nested inside the general `/api`
  // wrap like the others, so it is a separate budget: a refresh that is allowed here still counts once against the general one.
  private[api] val insightRefreshRateLimitDirective = new RateLimitDirective(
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
  private[api] val health         = new HealthRoutes()
  // HEL-116: propagates the Cloud Run trace id (X-Cloud-Trace-Context) into the
  // MDC for every request handled below, including the async onComplete error
  // logs in this file. Wrapped inside `cors` so it covers `health.routes` too
  // (Cloud Run tags health probes with a trace as well); one header read plus an
  // MDC put/remove is negligible and keeps the traced scope uniform.
  private[api] val traceContext = new TraceContextDirective()

  // HEL-1715: verification links, welcome mail and the wire `emailVerification`. Tokens live in the privileged-only
  // `email_link_tokens` table; the sender is whatever `emailProvider` carries (a recording fake in specs).
  private val emailLinkTokenRepo = new EmailLinkTokenRepository(dbContext)
  private[api] val emailVerificationService = new EmailVerificationService(
    userRepo, emailLinkTokenRepo, emailProvider.delivery, auditService,
    system.classicSystem.scheduler, FiniteDuration(emailSendDeadlineMillis, TimeUnit.MILLISECONDS)
  )
  // HEL-1716: password reset by email, on the same token store, sender rules and send deadline.
  private[api] val passwordResetService = new PasswordResetService(
    userRepo, emailLinkTokenRepo, emailVerificationService, emailProvider.delivery, auditService,
    system.classicSystem.scheduler, FiniteDuration(emailSendDeadlineMillis, TimeUnit.MILLISECONDS)
  )
  // HEL-1574: builds every user-returning auth response with the saved preferences attached.
  private[api] val userResponses     = new UserResponseAssembler(Option(userPreferenceRepo), emailVerificationService, featureFlags)
  // HEL-2216 C2: the ONE "is this flag on for this user" helper every route and service uses (the caller's tier, read by user id).
  private[api] val featureGate       = new FeatureGate(featureFlags, FeatureGate.tierLookup(userRepo))
  private[api] val accessChecker     = new AccessCheckerImpl(permissionRepo, registry)
  // HEL-703: read once, shared by authService (register/login/OAuth tier assignment) and
  // chatAccessServiceOpt (beta daily cap) below — mirrors cookieConfig's fromEnv-once convention.
  private[api] val userTierConfig    = UserTierConfig.fromEnv()
  // HEL-702: same nullable-optional wiring pattern as apiTokenServiceOpt
  // below — fixtures that don't pass an MfaRepository get `mfaServiceOpt =
  // None`, which AuthService's own defaulted ctor param treats identically
  // to the feature being entirely absent (design.md D3).
  // HEL-499: ONE login throttle, shared by password login and MFA verify, so both count against the same email.
  private[api] val loginThrottle = new LoginThrottle(new LoginAttemptRepository(dbContext), loginThrottleConfig, loginThrottleClock, auditService)
  private[api] val mfaServiceOpt: Option[MfaService] =
    Option(mfaRepo).map(new MfaService(_, userRepo, auditService, Option(userPreferenceRepo), Some(loginThrottle), emailVerificationService, featureFlags))
  // HEL-1019: OAuthStateRepository doesn't touch the DB at construction time.
  private val oauthStateStore   = new OAuthStateRepository(dbContext)
  // HEL-1208: AuthService takes the product-event service as an Option (its own optionality is
  // unchanged by this ticket), so the always-present service is passed as `Some`.
  // HEL-1211: owner-only usage view; reads the rollup tables only via ProductUsageRepository.
  private[api] val adminUsageService = new AdminUsageService(new ProductUsageRepository(dbContext), new StoredObjectDeletionRepository(dbContext), SystemClock)
  private[api] val adminAccessService = new AdminAccessService(userRepo)

  private[api] val productEventService = new ProductEventService(new ProductEventRepository(dbContext), SystemClock)
  private[api] val authService       = new AuthService(userRepo, userTierConfig, mfaServiceOpt, auditService, oauthStateStore, Some(productEventService), Option(userPreferenceRepo), Some(loginThrottle), emailVerification = Some(emailVerificationService), featureFlags = featureFlags)
  private[api] val dashboardFolderService = new DashboardFolderService(new DashboardFolderRepository(dbContext), accessChecker)
  private[api] val resourceFolderService = new ResourceFolderService(new ResourceFolderRepository(dbContext), accessChecker)
  private[api] val dashboardChangesService = new DashboardChangesService(new DashboardChangesRepository(dbContext))
  // HEL-1578: Home reuses the change-signal service for `dashboardIds` (never a second query).
  private[api] val homeSummaryService = new HomeSummaryService(new HomeSummaryRepository(dbContext), dashboardChangesService, SystemClock)
  private[api] val dashboardService  = new DashboardService(dashboardRepo, accessChecker, auditService, outputRepo)
}
