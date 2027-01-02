package com.helio.api

import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.server.{Directives, Route}
import com.helio.infrastructure.ai.{ClaudeConfig, ClaudeTransport}
import com.helio.infrastructure.email.EmailProvider
import com.helio.api.http._
import com.helio.api.routes.assistant.AssistantConversationRoutes
import com.helio.services.assistant.ProposalApplyHooks
import com.helio.api.routes.pipelines._
import scala.concurrent.duration.FiniteDuration
import com.helio.domain.connectors.{RestApiConnectorDriver, SchemaUnits}
import com.helio.domain.features.FeatureFlagResolver
import com.helio.domain.engine.InProcessPipelineEngine
import com.helio.services.sources.{ContentSourceSupport, WebhookIngestSettings}
import com.helio.services.pipelines.draftpreview.{DraftPreviewConfig, DraftPreviewService}
import com.helio.services.insights.InsightRenderService
import com.helio.services.account.AccountDeletionService
import scala.concurrent.Future
import com.helio.services.pipelines.{AutoRunTriggerService, PipelineRunGuardConfig}
import com.helio.services.ratelimit.{RateLimitConfig, TopologyLog}
import com.helio.spark.PipelineRunCache
import com.helio.infrastructure.persistence.agents.{AgentMemoryRepository, AgentPreferencesRepository}
import com.helio.infrastructure.persistence.alerts.{AlertEventRepository, AlertRuleRepository}
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.domain.history.PayloadHistoryConfig
import com.helio.services.telemetry.ProductTelemetryConfig
import com.helio.infrastructure.persistence.auth.{ApiTokenRepository, MfaRepository, ResourcePermissionRepository, UserPreferenceRepository, UserRepository, UserSessionRepository}
import com.helio.infrastructure.persistence.pipelines.{BinaryRefRepository, NodePayloadHistoryRepository, OutputHistoryRepository, PipelineAutoRunDebounceRepository, PipelineRepository, PipelineRunGuardRepository, PipelineRunRepository, PipelineScheduleRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, ImageUploadRepository}
import com.helio.infrastructure.persistence.DbContext
import com.helio.domain.util.{Clock, SystemClock}
import com.helio.services.auth.LoginThrottleConfig
import com.helio.services.googlesheets.{GoogleSheetsSettings, GoogleSheetsTokenProvider}
import com.helio.services.twitch.{TwitchSettings, TwitchValidationPass}
import com.helio.infrastructure.storage.FileSystem
import com.helio.infrastructure.persistence.panels.PanelRepository
import org.slf4j.LoggerFactory
import java.net.InetAddress
import scala.util.Try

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
    draftPreviewEngine: Option[InProcessPipelineEngine] = None,
    // HEL-499: email-keyed login lockout; a spec passes its own config and a controllable clock (cooldown expiry,
    // deterministic Retry-After) instead of depending on the process environment or the wall clock.
    loginThrottleConfig: LoginThrottleConfig = LoginThrottleConfig.fromEnv(),
    loginThrottleClock: Clock = SystemClock,
    // HEL-2093: the ONE production construction site of the e2e test-hook gate (`sys.env` read once, here); a spec passes
    // `TestHooksConfig.fromEnv(Map(...))`, never a hand-set boolean.
    testHooksConfig: TestHooksConfig = TestHooksConfig.fromEnv(sys.env),
    // HEL-2038: production never overrides it (270 s, under Cloud Run's 300 s); a spec passes a short one to prove the cut-off.
    converseRequestTimeout: FiniteDuration = AssistantConversationRoutes.DefaultConverseRequestTimeout,
    // HEL-2043: test-only seam, see ProposalApplyHooks; production never overrides it.
    proposalApplyHooks: ProposalApplyHooks = ProposalApplyHooks.None,
    // HEL-1715: `None` reads RESEND_API_KEY / HELIO_EMAIL_FROM / HELIO_APP_URL once; a spec passes a recording sender so no test
    // can send real mail. `emailSendDeadlineMillis` is the send route's deadline (12 s in production, under Pekko's 20 s request timeout).
    emailProvider: Option[EmailProvider] = None,
    emailSendDeadlineMillis: Long = 12000L,
    // HEL-837: the ONE production read of the process environment for per-address limiting (`sys.env`, here); a spec passes
    // its own map, a controllable clock and a capturing log sink.
    clientIpEnv: Map[String, String] = sys.env,
    clientIpClock: Clock = SystemClock,
    clientIpTopologyLog: Option[TopologyLog] = None,
    // HEL-492: Main passes only `GOOGLE_SHEETS_REDIRECT_URI`; a spec passes its own token client, key backend and clock.
    googleSheets: GoogleSheetsSettings = GoogleSheetsSettings(),
    // HEL-2216: the process's ONE feature-flag resolver (`Main` builds it from the environment via `FeatureFlagWiring`). The default is the
    // config object as written with every flag ready, so a spec gets Google Sheets off, exactly as production ships.
    featureFlags: FeatureFlagResolver = FeatureFlagResolver.default,
    // HEL-2257: `Main` passes the three optional `TWITCH_*` settings; a spec passes its own loopback HTTP client and key backend.
    twitch: TwitchSettings = TwitchSettings(),
    // HEL-2215 D3: where the REST-inference routes get their request-scoped schema unit; production uses the shared rows pool, a spec injects a small one.
    schemaUnits: SchemaUnits = SchemaUnits.production,
    // HEL-604: `None` reads `WEBHOOK_INGEST_RATE_LIMIT_PER_MINUTE` once; a spec passes its own pools, limit and after-delivery hook.
    webhookIngest: Option[WebhookIngestSettings] = None,
    // HEL-2275: reads `HELIO_API_URL` once; a spec passes its own origins and a loopback token client.
    connectorSignIn: ConnectorSignInSettings = ConnectorSignInSettings()
)(implicit system: ActorSystem[_])
    extends Directives
    with JsonProtocols {

  private val log = LoggerFactory.getLogger(getClass)

  // HEL-1983: the service wiring lives in `ApiRoutes{Core,Pipeline,Service}Wiring` (constructed here, in the order the vals were declared
  // in this class body); the route tree lives in `ApiRoutesTree`. `log` stays the one logger of this class and is passed in.
  private val core = new ApiRoutesCoreWiring(
    dashboardRepo, panelRepo, dataSourceRepo, permissionRepo, userRepo, userSessionRepo, userPreferenceRepo,
    pipelineRepo, pipelineStepRepo, apiTokenRepo, dbContext, mfaRepo, auditEventRepo, pipelineRunGuardConfig,
    autoRunDebounceRepo, pipelineRunNotifyBus, productTelemetryConfig, claudeTransportFactory, outputHistoryRepo,
    nodePayloadHistoryRepo, rateLimitConfig, draftPreviewConfig, loginThrottleConfig, loginThrottleClock, testHooksConfig,
    emailProvider.getOrElse(EmailProvider.fromEnv()), emailSendDeadlineMillis, clientIpEnv, clientIpClock, clientIpTopologyLog, featureFlags, log
  )
  private val pipelines = new ApiRoutesPipelineWiring(
    core, dashboardRepo, panelRepo, dataSourceRepo, fileSystem, connector, userRepo, pipelineRepo, pipelineStepRepo,
    pipelineRunCache, pipelineRunRepo, binaryRefRepo, dataSourceUrlResolveHost, dataSourceUrlIsBlocked,
    sqlUrlResolveHost, sqlUrlIsBlocked, alertRuleRepo, alertEventRepo, dbContext, auditEventRepo,
    pipelineRunGuardRepo, pipelineRunGuardConfig, autoRunDebounceRepo, claudeConfigProvider, outputHistoryRepo,
    payloadHistoryConfig, rateLimitConfig, draftPreviewAfterNode, draftPreviewEngine,
    webhookIngest.getOrElse(WebhookIngestSettings.fromEnv(sys.env, log.warn(_))), twitch, log, pipelineScheduleRepo
  )
  private val services = new ApiRoutesServiceWiring(
    core, pipelines, dashboardRepo, panelRepo, dataSourceRepo, permissionRepo, fileSystem, userRepo, pipelineRepo,
    pipelineStepRepo, pipelineRunRepo, apiTokenRepo, imageUploadRepo, googleClientId, googleClientSecret,
    googleRedirectUri, corsAllowedOrigins, cookieConfig, dataSourceUrlResolveHost, dataSourceUrlIsBlocked,
    alertRuleRepo, alertEventRepo, pipelineScheduleRepo, dbContext, agentPreferencesRepo, agentMemoryRepo,
    claudeConfigProvider, googleSheets, connectorSignIn, log
  )

  // The six public members of the former class body, forwarded to the same instances.
  val resolvedOutputHistoryRepo: OutputHistoryRepository = core.resolvedOutputHistoryRepo
  val resolvedNodePayloadHistoryRepo: NodePayloadHistoryRepository = core.resolvedNodePayloadHistoryRepo
  val autoRunTriggerServiceOpt: Option[AutoRunTriggerService] = core.autoRunTriggerServiceOpt
  // HEL-1511: not private -- `Main` hands the SAME registry to the scheduler so a reaped run's terminal `failed` event
  // reaches the SSE subscribers (local fan-out plus the cross-instance bus) exactly like a run's own events.
  val runRegistry = core.runRegistry
  // HEL-415: exposed (not private) so Main.scala can hand the same instance to PipelineSchedulerService.
  val insightRenderService: InsightRenderService = pipelines.insightRenderService
  val pipelineRunService = pipelines.pipelineRunService
  // HEL-504 D6: the provider the Sheets grant routes read tokens through (a spec asserts it is the one `Main` shares with the driver).
  val googleSheetsTokenProvider: GoogleSheetsTokenProvider = services.googleSheetsWiring.tokenProvider

  // HEL-2257: `Main` arms the background validation timer over this.
  val twitchValidationPass: TwitchValidationPass = pipelines.twitch.validationPass

  // HEL-562: `Main` runs the deletion job on the scheduler tick; a spec passes its own clock.
  def accountDeletionJob(
      clock: Clock = SystemClock,
      afterStep: String => Future[Unit] = _ => Future.unit,
      ownerEmails: Set[String] = core.userTierConfig.ownerEmails
  ): AccountDeletionService =
    services.accountDeletion.job(clock, afterStep, ownerEmails)

  // Evaluated last, exactly as the old `val routes` was the last val of the class body.
  val routes: Route = new ApiRoutesTree(
      core, pipelines, services, dashboardRepo, panelRepo, dataSourceRepo, userRepo, userPreferenceRepo,
      pipelineRepo, pipelineRunGuardConfig, productTelemetryConfig, payloadHistoryConfig, draftPreviewConfig,
      converseRequestTimeout, proposalApplyHooks, schemaUnits, log
  ).routes
}
