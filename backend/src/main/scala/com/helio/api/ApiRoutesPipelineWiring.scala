package com.helio.api

import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.stream.{Materializer, SystemMaterializer}
import com.helio.domain.insights.InsightModelClient
import com.helio.infrastructure.ai.{ClaudeAiStepClient, ClaudeClient, ClaudeConfig, ClaudeInsightClient, ClaudeModelCatalog}
import com.helio.domain.ai.AiStepClient
import com.helio.domain.connectors.{BigQueryConnectorDriver, GcsConnectorDriver, RestApiConnectorDriver, S3ConnectorDriver, SnowflakeConnectorDriver}
import com.helio.domain.features.FeatureFlags
import com.helio.domain.engine.InProcessPipelineEngine
import com.helio.services.alerts.AlertEvaluationService
import com.helio.services.alerts.delivery.AlertDeliveryDispatcher
import com.helio.services.auth.AiPipelineQuotaGate
import com.helio.services.panels.{AutoLayoutService, OutputControlsValidator, PanelCapabilityService, PanelService}
import com.helio.services.firstrun.FirstRunDashboardService
import com.helio.services.proposals.{CombinedProposalService, DashboardProposalService}
import com.helio.services.sources.{DataSourceService, SourceSampleService, SourceService, WebhookIngestService, WebhookIngestSettings, WebhookIngestTokenService, WebhookSignedIngestService, WebhookSigningSecretService}
import com.helio.services.sources.signing.UnverifiedBodyPool
import com.helio.api.routes.sources.WebhookIngestRoutes
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.services.dashboards.{DashboardContentsService, DashboardPanelStatusService}
import com.helio.services.pipelines.draft.{DraftRestore, DraftSaveService}
import com.helio.services.pipelines.draftpreview.DraftPreviewService
import com.helio.services.insights.{InsightAccess, InsightRenderService, InsightRenderer, OutputInsightReadService}
import com.helio.services.pipelines.{OutputHistoryService, OutputService, PipelineProposalService, PipelineRunGuardConfig, PipelineRunService, PipelineService, ProvenanceService}
import com.helio.services.patchsets.{PatchSetApplyService, PatchSetPreviewService, PatchSetUndoService}
import com.helio.services.ratelimit.SourceFetchBudget
import com.helio.services.ratelimit.RateLimitConfig
import com.helio.spark.PipelineRunCache
import com.helio.services.twitch.TwitchSettings
import com.helio.infrastructure.persistence.alerts.{AlertEventRepository, AlertRuleRepository}
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.domain.history.PayloadHistoryConfig
import com.helio.domain.util.SystemClock
import com.helio.infrastructure.persistence.auth.{ConnectorCredentialRepository, UserRepository}
import com.helio.infrastructure.persistence.assistant.AssistantDailyUsageRepository
import com.helio.infrastructure.persistence.pipelines.{BinaryRefRepository, OutputHistoryRepository, OutputInsightRepository, PipelineAutoRunDebounceRepository, PipelineRepository, PipelineRunGuardRepository, PipelineRunRepository, PipelineScheduleRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, StoredObjectDeletionRepository}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.storage.FileSystem
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.patchsets.PatchSetApplicationRepository
import java.net.InetAddress
import java.time.Instant
import scala.concurrent.duration.FiniteDuration
import scala.util.Try
import org.slf4j.Logger
import scala.concurrent.ExecutionContextExecutor

/** HEL-1983: part of `ApiRoutes`' service wiring (pipeline, output, insight and proposal services), moved verbatim out of `ApiRoutes`'s
 *  class body. The vals are constructed here, in the order they were declared there; `ApiRoutes` constructs the
 *  holders in sequence. Holders share one instance of each collaborator and add no state of their own. */
private[api] final class ApiRoutesPipelineWiring(
    core: ApiRoutesCoreWiring,
    dashboardRepo: DashboardRepository,
    panelRepo: PanelRepository,
    dataSourceRepo: DataSourceRepository,
    fileSystem: FileSystem,
    private[api] val connector: RestApiConnectorDriver,
    userRepo: UserRepository,
    pipelineRepo: PipelineRepository,
    pipelineStepRepo: PipelineStepRepository,
    pipelineRunCache: PipelineRunCache,
    pipelineRunRepo: PipelineRunRepository,
    binaryRefRepo: BinaryRefRepository,
    dataSourceUrlResolveHost: String => Try[Array[InetAddress]],
    dataSourceUrlIsBlocked: (String, InetAddress) => Boolean,
    sqlUrlResolveHost: String => Try[Array[InetAddress]],
    sqlUrlIsBlocked: (String, InetAddress) => Boolean,
    alertRuleRepo: AlertRuleRepository,
    alertEventRepo: AlertEventRepository,
    dbContext: DbContext,
    auditEventRepo: AuditEventRepository,
    pipelineRunGuardRepo: PipelineRunGuardRepository,
    pipelineRunGuardConfig: PipelineRunGuardConfig,
    autoRunDebounceRepo: PipelineAutoRunDebounceRepository,
    claudeConfigProvider: () => Either[String, ClaudeConfig],
    outputHistoryRepo: OutputHistoryRepository,
    payloadHistoryConfig: PayloadHistoryConfig,
    rateLimitConfig: RateLimitConfig,
    draftPreviewAfterNode: DraftPreviewService.NodeHook,
    draftPreviewEngine: Option[InProcessPipelineEngine],
    webhookSettings: WebhookIngestSettings,
    twitchSettings: TwitchSettings,
    log: Logger,
    // HEL-2258: nullable like `ApiRoutes`'s; the panel status and Output reads mark live pipelines with it.
    pipelineScheduleRepo: PipelineScheduleRepository
)(implicit system: ActorSystem[_]) {

  import core._

  private implicit val ec: ExecutionContextExecutor = system.executionContext
  private implicit val mat: Materializer = SystemMaterializer(system).materializer

  // HEL-822: same nullable-optional wiring pattern as connectorEntityServiceOpt below —
  // constructed early (before sourceService) so SourceService.createRest's legacy-url
  // dual-support path (task 1.2a) has a repository to synthesize an implicit Connector
  // through; reused (not re-constructed) at connectorEntityServiceOpt's site below.
  // HEL-1497: declared BEFORE `dataSourceService`, which takes it; a `private val` read before its initializer has
  // run is `null` (no compile error), which would silently disable the source-delete Connector cleanup.
  private[api] val connectorCredentialRepo: ConnectorCredentialRepository =
    new ConnectorCredentialRepository(dbContext, new EncryptedSecretBackend(new EnvMasterKeyProvider()))
  private[api] val connectorRepo: ConnectorRepository = new ConnectorRepository(dbContext, connectorCredentialRepo)
  // HEL-527: the one BigQuery driver, over the credential repository the key is stored and read through. Declared before every service that
  // takes it (a `val` read before its initializer has run is `null`, which would silently disable the BigQuery reads).
  // HEL-2252: its owner gate is the process's feature gate (`bigquerySource`, fail closed), so every read of a `bigquery` source is refused while the
  // flag is off for the source's owner.
  private[api] val bigQuery: BigQueryConnectorDriver =
    new BigQueryConnectorDriver(connectorCredentialRepo, sqlUrlResolveHost, sqlUrlIsBlocked, ownerGate = id => core.featureGate.decide(FeatureFlags.BigQuerySource, id))
  // HEL-564: the one Cloud Storage driver. Its owner gate is the process's feature gate (`gcsSource`, fail closed), so every read of a `gcs`
  // source, whichever route or run reaches it, is refused while the flag is off for the source's owner. Declared before every service that takes it.
  private[api] val gcs: GcsConnectorDriver =
    new GcsConnectorDriver(connectorCredentialRepo, id => core.featureGate.decide(FeatureFlags.GcsSource, id), sqlUrlResolveHost, sqlUrlIsBlocked)
  // HEL-568: the one S3 driver, gated the same way (`s3Source`, fail closed); declared before every service that takes it.
  private[api] val s3: S3ConnectorDriver =
    new S3ConnectorDriver(connectorCredentialRepo, id => core.featureGate.decide(FeatureFlags.S3Source, id), sqlUrlResolveHost, sqlUrlIsBlocked)
  // HEL-2257: the Twitch grant and driver (`twitchSource`, fail closed); declared before every service that takes the driver.
  private[api] val twitch: TwitchWiring = new TwitchWiring(dbContext, core.emailProvider.appOrigin, twitchSettings, core.featureGate)
  // HEL-542: the Snowflake driver, gated the same way (`snowflakeSource`, fail closed). Runs read under the run deadline; the
  // sample service gets a second instance whose engine reads stop at the interactive one, under Pekko's request timeout.
  private def snowflakeDriver(engineDeadline: FiniteDuration): SnowflakeConnectorDriver =
    new SnowflakeConnectorDriver(connectorCredentialRepo, id => core.featureGate.decide(FeatureFlags.SnowflakeSource, id), sqlUrlResolveHost, sqlUrlIsBlocked, engineDeadline)
  private[api] val snowflake: SnowflakeConnectorDriver = snowflakeDriver(SnowflakeConnectorDriver.RunTimeout)
  // HEL-1087: constructed ahead of `panelService` (moved up from its former position below
  // `autoLayoutService`) so `panelService` can wire it in for `submitForm` — no behavior change
  // to `dataSourceService` itself, only its construction ORDER.
  private[api] val dataSourceService = new DataSourceService(dataSourceRepo, fileSystem, dataSourceUrlResolveHost, dataSourceUrlIsBlocked, auditService, autoRunTriggerServiceOpt.orNull, connectorRepo)
  // HEL-904 task 4.1: `PanelService` no longer takes `dataTypeRepo`/
  // `metricRepo` — Text/Markdown's data-bound "Source mode" and metrics are
  // both removed outright.
  private[api] val panelService      = new PanelService(panelRepo, accessChecker, dashboardRepo, auditService, outputRepo, dataSourceRepo, dataSourceService, fileSystem, nodeSnapshotRepo, new StoredObjectDeletionRepository(dbContext))
  // HEL-1193: one validator instance shared by the propose-time control checks below; the same
  // class (and eligibility function) PanelService constructs internally for the write path.
  private val outputControlsValidator = new OutputControlsValidator(outputRepo, nodeSnapshotRepo)
  private[api] val proposalService   = new DashboardProposalService(dashboardService, panelService, outputRepo, outputControlsValidator, dataSourceRepo)
  // HEL-363: atomic replace-contents — reuses the same dashboardRepo/panelService/
  // accessChecker instances the other dashboard/panel services use.
  private[api] val dashboardContentsService = new DashboardContentsService(dashboardRepo, panelService, accessChecker, auditService, outputRepo, outputControlsValidator, dataSourceRepo)
  // HEL-367: reuses the same dashboardRepo/panelRepo/accessChecker instances
  // the other dashboard/panel services use; PanelPacker (the pure geometry)
  // is invoked internally, no extra wiring needed here.
  private[api] val autoLayoutService = new AutoLayoutService(dashboardRepo, panelRepo, accessChecker, auditService)
  // HEL-1628: owns its own engine; shares the run's URL-fetch seam and host guards but never PipelineRunService.
  private[api] val sourceSampleService = new SourceSampleService(dataSourceRepo, fileSystem, connector, system, sqlUrlResolveHost, sqlUrlIsBlocked, pipelineRepo, pipelineStepRepo, bigQuery = bigQuery, gcs = gcs, s3 = s3,
    twitch = twitch.driver, snowflake = snowflakeDriver(SnowflakeConnectorDriver.InteractiveTimeout))
  private[api] val sourceService     = new SourceService(dataSourceRepo, connector, auditService, connectorRepo, sqlUrlResolveHost, sqlUrlIsBlocked, bigQuery = bigQuery, featureGate = core.featureGate, gcs = gcs, s3 = s3,
    webhookRowsPool = webhookSettings.previewRowsPool, webhookBeforeModeWrite = webhookSettings.beforeModeWrite, twitch = twitch.driver, twitchGrants = twitch.grants,
    snowflake = snowflake)
  // HEL-604: the public delivery route and the owner's token operations.
  // D7a: a stored delivery arms the auto-runs of the pipelines that read it, wherever auto-run is wired.
  private val armingWebhookSettings = webhookSettings.copy(afterDeliveryCommitted = (sourceId, ownerId, payloadId) => {
    core.autoRunTriggerServiceOpt.foreach(_.deliveries.delivered(sourceId, ownerId, payloadId, () => Instant.now()))
    webhookSettings.afterDeliveryCommitted(sourceId, ownerId, payloadId)
  })
  private val webhookIngestService = new WebhookIngestService(dataSourceRepo, core.featureGate, armingWebhookSettings)
  // HEL-2271: deliveries signed by a service, and the owner's signing secrets, under the same master keys as other stored credentials.
  private val webhookMasterKeys = Option(webhookSettings.masterKeys).getOrElse(new EnvMasterKeyProvider())
  private[api] val webhookIngestRoutes = new WebhookIngestRoutes(
    webhookIngestService,
    new WebhookSignedIngestService(dataSourceRepo, core.featureGate, webhookIngestService, webhookMasterKeys,
      Option(webhookSettings.unverified).getOrElse(UnverifiedBodyPool.shared)),
    clientIpLimiter, clientIp.config.webhookIngest, clientIp.config.webhookSignedIngest)
  private[api] val webhookTokenService = new WebhookIngestTokenService(dataSourceRepo, core.featureGate, auditService)
  private[api] val webhookSigningSecretService = new WebhookSigningSecretService(dataSourceRepo,
    new ConnectorCredentialRepository(dbContext, new EncryptedSecretBackend(webhookMasterKeys)), core.featureGate, auditService)
  // HEL-904 task 4.1: `DataTypeService`/`DataTypeRoutes` deleted outright —
  // DataTypes no longer exist.
  // HEL-365: builds the panel-capabilities report from Outputs/node
  // snapshots (design.md D6).
  private[api] val panelCapabilityService = new PanelCapabilityService(outputRepo, nodeSnapshotRepo)
  // HEL-381: threads the same RestApiConnectorDriver instance sourceService already
  // receives — analyzeProposal's inline rest_api branch needs it (dataSourceRepo
  // above covers every other analyzeProposal branch).
  private[api] val pipelineService   = new PipelineService(
    pipelineRepo, pipelineStepRepo, dataSourceRepo, connector, auditService, outputRepo,
    pipelineRootRepo = pipelineRootRepo,
    // HEL-913 task 7.1a: `addRoot`'s inline-source branch reuses these SAME instances
    // `POST /api/sources`/`POST /api/data-sources` already use (defined above).
    sourceService = sourceService,
    dataSourceService = dataSourceService
  )
  // HEL-466: only build the evaluation engine when both privileged repos it needs are present, like
  // alertRuleServiceOpt/alertEventServiceOpt below. `.orNull` feeds PipelineRunService's nullable constructor
  // param, so fixtures that pass neither repo skip the onRunSuccess evaluation hook.
  // HEL-517: the list holds the delivery channels outside the database; none is registered yet.
  private val alertEvaluationServiceOpt: Option[AlertEvaluationService] =
    for {
      ruleRepo  <- Option(alertRuleRepo)
      eventRepo <- Option(alertEventRepo)
    } yield new AlertEvaluationService(ruleRepo, eventRepo, resolvedOutputHistoryRepo, AlertDeliveryDispatcher(Nil)(system))
  // HEL-1743: the one catalog instance behind insight renders AND chat (an insight's `model` is validated against the same
  // allow-list, charged the same weights). Built once here, ahead of everything that reads it.
  private[api] val claudeModelCatalog: ClaudeModelCatalog = ClaudeModelCatalog.fromEnv()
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
    bigQuery = bigQuery,
    gcs = gcs,
    s3 = s3,
    twitch = twitch.driver,
    snowflake = snowflake,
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
    insightTrigger = insightRenderService,
    liveSchedules = pipelineScheduleRepo // HEL-2258 D16
  )
  // HEL-906: /api/pipelines/:id/outputs and /api/outputs/:id.
  // HEL-947: moved below `pipelineRunService`'s own definition (was previously constructed
  // above it) so it can be threaded in here -- `OutputService.create`/`update` fire
  // `pipelineRunService.backfillOutputNode` off the request path on a newly-Output-bound node
  // that already has a materialized ancestor run (see OutputService.triggerBackfill's doc).
  private[api] val outputService: OutputService =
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
  private[api] val outputHistoryService: OutputHistoryService = insightHistoryService
  // HEL-1742: insight render read. Takes only the two DB-backed repositories: no model client is reachable.
  private[api] val outputInsightReadService: OutputInsightReadService =
    new OutputInsightReadService(insightRepository, new InsightAccess(outputRepo, accessChecker))
  // HEL-1206: provenance read (authenticated route + public variant below). Absent only when no
  // PipelineRunRepository was passed (the one genuinely optional input).
  private[api] val provenanceServiceOpt: Option[ProvenanceService] =
    Option(pipelineRunRepo).map(runRepo =>
      new ProvenanceService(outputRepo, pipelineRepo, pipelineStepRepo, pipelineRootRepo, dataSourceRepo, runRepo, nodeSnapshotRepo)
    )
  // HEL-1786: dashboard-scoped panel status (freshness, run-finish trigger, data-invalid) for dashboard grantees.
  // HEL-2258 D10/D12: absent in fixtures without a schedule repository. Declared BEFORE its first reader (a later val
  // would still be null).
  private[api] val liveSchedulesOpt: Option[PipelineScheduleRepository] = Option(pipelineScheduleRepo)
  private[api] val dashboardPanelStatusService =
    new DashboardPanelStatusService(panelRepo, outputRepo, pipelineRepo, pipelineRunRepo, resolvedOutputHistoryRepo, provenanceServiceOpt, liveSchedulesOpt)
  // HEL-383: atomic pipeline-proposal apply — composes sourceService/
  // dataSourceService/pipelineService/pipelineRunService/dataTypeService,
  // all already constructed above, plus dataSourceRepo/dataTypeRepo for the
  // read-only lookups its own scaladoc documents (no direct DB writes).
  // HEL-1638 (C12): one source-fetch budget for every propose-time live fetch (pipeline proposals and patch-set previews).
  private val proposalSourceFetchBudget =
    new SourceFetchBudget(sourceFetchLimiter, pipelineRunGuardConfig.sourceFetchRateLimitPerWindow, rateLimitConfig.windowSeconds)
  private[api] val pipelineProposalService = new PipelineProposalService(
    sourceService, dataSourceService, pipelineService, pipelineRunService,
    dataSourceRepo, outputRepo,
    proposalSourceFetchBudget
  )
  // HEL-387: atomic combined pipeline+dashboard proposal apply — composes the
  // already-constructed pipelineProposalService/proposalService (the latter
  // is DashboardProposalService, constructed above), no repository access of
  // its own.
  private[api] val combinedProposalService = new CombinedProposalService(pipelineProposalService, proposalService)
  // HEL-1209: deterministic first-run builder over the same already-constructed services; takes no
  // Claude collaborator by construction and is mounted ungated by tier.
  private[api] val firstRunDashboardService =
    new FirstRunDashboardService(
      dataSourceRepo, dataSourceService, pipelineProposalService, proposalService.apply,
      FirstRunDashboardService.chartTypeVia(panelService)
    )
  // HEL-1630: the live draft preview. Its engine is used only to walk supplied frames; every source and model path in its
  // context is replaced by a refusing stand-in, so the loaders this engine is built with are never reached.
  private[api] val draftPreviewService = new DraftPreviewService(
    pipelineRepo, pipelineStepRepo, draftPreviewEngine.getOrElse(new InProcessPipelineEngine(fileSystem)), dataSourceRepo, draftPreviewAfterNode
  )
  // HEL-413: owner-scoped journal repository `PatchSetApplyService`'s successful-apply write and
  // `PatchSetUndoService`'s read both share -- constructed unconditionally (mirrors
  // patchSetApplyService's own always-constructed pattern below).
  private val patchSetApplicationRepo = new PatchSetApplicationRepository(dbContext)
  // HEL-1629: the atomic draft save (and its undo restore). Shares the repositories above, journals through
  // `patchSetApplicationRepo` and submits an optional run through the unchanged `pipelineRunService`.
  private[api] val draftSaveService = new DraftSaveService(
    pipelineRepo, pipelineStepRepo, outputRepo, panelRepo, dataSourceRepo, pipelineRootRepo, patchSetApplicationRepo,
    auditEventRepo, pipelineRunService
  )
  // HEL-406: atomic patch-set apply — composes the same, already-constructed
  // per-resource services (panelService/dashboardService/dataSourceService/
  // dataTypeService/pipelineService) plus the repos/accessChecker its
  // pre-validation pass reads directly (design.md D2/D2a); no direct DB
  // writes of its own. HEL-413: also takes patchSetApplicationRepo, to
  // journal a successful (no `failure`) apply (design.md D2).
  private[api] val patchSetApplyService = new PatchSetApplyService(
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
  private[api] val patchSetPreviewService = new PatchSetPreviewService(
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
  private[api] val patchSetUndoService = new PatchSetUndoService(
    panelService, dashboardService, dataSourceService, pipelineService,
    panelRepo, dashboardRepo, dataSourceRepo, pipelineRepo, pipelineStepRepo,
    patchSetApplicationRepo, outputRepo = outputRepo,
    draftRestore = new DraftRestore(draftSaveService, outputRepo, panelRepo, dashboardRepo),
    outputService = outputService
  )
}
