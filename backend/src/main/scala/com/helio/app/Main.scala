package com.helio.app

import com.helio.infrastructure.persistence.telemetry.ProductEventRepository
import com.helio.services.telemetry.{ProductEventRollupService, ProductTelemetryConfig}
import org.apache.pekko.actor.CoordinatedShutdown
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.Behavior
import org.apache.pekko.actor.typed.scaladsl.ActorContext
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.Done
import com.helio.api.http.CookieConfig
import com.helio.api.ApiRoutes
import com.helio.api.routes.pipelines.PipelineRunNotifyBus
import com.helio.logging.JulBridge
import com.helio.spark.PipelineRunCache
import com.helio.domain.connectors.{RestApiConnectorDriver, SqlPoolRegistry}
import com.helio.domain.util.SystemClock
import com.helio.infrastructure.persistence.agents.{AgentMemoryRepository, AgentPreferencesRepository}
import com.helio.infrastructure.persistence.alerts.{AlertEventRepository, AlertRuleRepository}
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.infrastructure.persistence.auth.{ApiTokenRepository, LoginAttemptRepository, MfaRepository, ResourcePermissionRepository, SlickUserSessionRepository, UserPreferenceRepository, UserRepository}
import com.helio.infrastructure.persistence.pipelines.{BinaryRefRepository, NodePayloadHistoryRepository, OutputHistoryRepository, OutputInsightRepository, OutputRepository, PipelineAutoRunDebounceRepository, PipelineRepository, PipelineRunGuardRepository, PipelineRunRepository, PipelineScheduleRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.{Database, DbContext}
import com.helio.infrastructure.persistence.dashboards.{DashboardRepository, DashboardWriteGuard}
import com.helio.infrastructure.persistence.sources.{ConnectorRepository, DataSourceRepository, ImageUploadRepository, StoredObjectDeletionRepository}
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.googlesheets.GoogleSheetsGrantRepository
import com.helio.services.twitch.TwitchSettings
import com.helio.services.features.FeatureGate
import com.helio.services.googlesheets.{GoogleSheetsSettings, GoogleSheetsTokenWiring, GoogleTokenClient}
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider, LoginThrottle, LoginThrottleConfig}
import com.helio.services.sources.{ContentSourceSupport, RestSourceConnectorMigration, StoredObjectDeletionService}
import com.helio.services.oauth.{AuthorizationCodeTokens, ClientCredentialsTokens, OAuthTokenClient}
import com.helio.infrastructure.storage.{GcsFileSystem, LocalFileSystem}
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.domain.history.PayloadHistoryConfig
import com.helio.services.pipelines.{OutputHistoryRetentionConfig, OutputHistoryRetentionService, PipelineSchedulerService, RunHeartbeatService}
import com.typesafe.config.ConfigFactory

import scala.concurrent.{Await, Future}
import scala.concurrent.duration.DurationInt
import scala.util.Failure
import scala.util.Success

object Main {
  def main(args: Array[String]): Unit = {
    val system = ActorSystem[Nothing](guardian(), "helio")
    Await.result(system.whenTerminated, 24.hours)
  }

  private def guardian(): Behavior[Nothing] =
    Behaviors.setup[Nothing] { context =>
      // Startup-failure hygiene (v0.7.8 Cloud Run deploy incident): the
      // ActorSystem is created and started ASYNCHRONOUSLY -- Behaviors.setup's
      // body below runs on an actor thread, not on main()'s call stack, so an
      // exception thrown here (e.g. Database.initApp's Flyway migrate() call)
      // does NOT propagate to a try/catch wrapped around
      // `ActorSystem[Nothing](guardian(), "helio")` in main(); it only fails
      // this one (guardian) actor. Left unhandled, Pekko's default
      // supervision for a failing top-level guardian actor STOPS the actor
      // system as part of ordinary (non-exceptional) shutdown -- so
      // `system.whenTerminated` in main() completes SUCCESSFULLY, `Await.result`
      // returns without throwing, main() returns normally, no non-daemon
      // threads remain, and the JVM exits 0. That is a silent, "successful"
      // exit with zero application log output and no stack trace, even
      // though startup genuinely failed -- and it happens before `logger`
      // above (system.log) is safe/guaranteed to have flushed anything, since
      // the actor-system logging infrastructure is itself mid-bootstrap.
      //
      // Fix: run the entire setup body inside this try, and on any escaping
      // exception, print it directly to stderr (bypassing the actor-system
      // logger) and hard-`halt` the JVM with a non-zero code -- `halt` (not
      // `System.exit`) skips shutdown hooks/Pekko's own termination
      // machinery entirely, so nothing downstream can rewrite this into a
      // clean exit(0) again. This turns this whole bug class into a loud,
      // diagnosable Cloud Run crash-loop instead of a mysteriously
      // "successful" empty exit.
      try {
        guardianSetup(context)
      } catch {
        case e: Throwable =>
          System.err.println("FATAL: helio backend failed to start")
          e.printStackTrace(System.err)
          Runtime.getRuntime.halt(1)
          throw e // unreachable; satisfies the return type if halt somehow doesn't
      }
    }

  private def guardianSetup(context: ActorContext[Nothing]): Behavior[Nothing] = {
      implicit val system: ActorSystem[Nothing] = context.system
      implicit val ec = context.executionContext
      val logger = system.log

      val config      = ConfigFactory.load()
      // HEL-274: two pools — app (non-privileged) and privileged (BYPASSRLS).
      // initApp runs Flyway migrations; initPrivileged opens the pool only.
      // DbContext routes withUserContext → app pool, withSystemContext → privileged pool.
      val db          = Database.initApp(config)
      val privilegedDb = Database.initPrivileged(config)
      val ctx         = new DbContext(db, privilegedDb)

      // HEL-1168 (design.md D2/D3/D6): the cross-instance run-event bus. Reuses the SAME plain,
      // non-privileged `helio.db.*` credentials as the app pool above (never helio_privileged --
      // LISTEN/NOTIFY needs no table access and no BYPASSRLS) for its own dedicated,
      // outside-both-pools LISTEN connection. Construction opens that connection synchronously
      // and throws if the database is unreachable -- fails loud at startup like every other
      // required-at-boot dependency here, rather than silently degrading to local-only broadcast.
      val dbConfigStanza = config.getConfig("helio.db")
      val pipelineRunNotifyBus = new PipelineRunNotifyBus(
        db,
        dbConfigStanza.getString("url"),
        if (dbConfigStanza.hasPath("user")) dbConfigStanza.getString("user") else "",
        if (dbConfigStanza.hasPath("password")) dbConfigStanza.getString("password") else ""
      )
      // Best-effort JVM hygiene (design.md D8) -- not load-bearing for correctness, since events
      // are ephemeral and a thread that never gets to close its connection before the process
      // dies (Cloud Run's SIGTERM-then-kill teardown) causes no data loss. This is the FIRST use
      // of CoordinatedShutdown in this codebase -- there is no existing graceful-shutdown pattern
      // to register alongside (a repo-wide grep found none); mainly matters for a clean `sbt
      // test`/local-dev process exit rather than production correctness.
      CoordinatedShutdown.get(system.classicSystem).addTask(CoordinatedShutdown.PhaseBeforeActorSystemTerminate, "pipeline-run-notify-bus-shutdown") { () =>
        pipelineRunNotifyBus.shutdown()
        Future.successful(Done)
      }
      // HEL-534: close every pooled saved-source SQL connection (and stop the pool sweep thread) before the system terminates.
      CoordinatedShutdown.get(system.classicSystem).addTask(CoordinatedShutdown.PhaseBeforeActorSystemTerminate, "sql-connection-pools-close") { () =>
        SqlPoolRegistry.default.closeAll()
        Future.successful(Done)
      }

      def requireEnv(name: String): String =
        sys.env.get(name).filter(_.nonEmpty).getOrElse {
          logger.error(s"Missing required environment variable: $name")
          system.terminate()
          throw new IllegalStateException(s"Missing required environment variable: $name")
        }

      val googleClientId     = requireEnv("GOOGLE_CLIENT_ID")
      val googleClientSecret = requireEnv("GOOGLE_CLIENT_SECRET")
      val googleRedirectUri  = requireEnv("GOOGLE_REDIRECT_URI")

      val dashboardRepo      = new DashboardRepository(ctx, DashboardWriteGuard.Enforced)
      val panelRepo          = new PanelRepository(ctx, DashboardWriteGuard.Enforced)
      val dataSourceRepo     = new DataSourceRepository(ctx, dashboardWriteGuard = DashboardWriteGuard.Enforced)
      val userRepo           = new UserRepository(db)
      val userSessionRepo    = new SlickUserSessionRepository(db)
      val userPreferenceRepo = new UserPreferenceRepository(db)
      val permissionRepo     = new ResourcePermissionRepository(ctx)
      val pipelineRepo       = new PipelineRepository(ctx, dataSourceRepo)
      val pipelineStepRepo   = new PipelineStepRepository(ctx)
      val outputRepo         = new OutputRepository(ctx)
      val pipelineRunRepo    = new PipelineRunRepository(ctx)
      // HEL-505: shared with both ApiRoutes (rate-limit check inside PipelineRunExecutor.executeRun)
      // and PipelineSchedulerService (cleanupOldWindows piggybacked on its tick cadence) below --
      // mirrors pipelineRunRepo's own single-instance-shared-across-both-sites wiring.
      val pipelineRunGuardRepo = new PipelineRunGuardRepository(ctx)
      // HEL-1093 (design.md Decision 1): shared with both ApiRoutes (the write-time UPSERT inside
      // DataSourceService's row-mutation methods, via AutoRunTriggerService) and
      // PipelineSchedulerService (the claim-and-fire tick pass) below -- mirrors
      // pipelineRunGuardRepo's own single-instance-shared-across-both-sites wiring.
      // HEL-1167: the arming instance wakes at the row's fire_at (design.md D2); the actor is spawned below, after the scheduler
      // service it fires through, and bound into this holder -- a notification before that is dropped (the tick is the backstop).
      val autoRunDeadlineWake = new AutoRunDeadlineWake
      val autoRunDebounceRepo = new PipelineAutoRunDebounceRepository(ctx, autoRunDeadlineWake.notifyArmed _)
      // HEL-1271: per-Output summary history; ApiRoutes wires it into PipelineRunService's snapshot
      // write. Constructed here (not inside ApiRoutes) so the retention leaf can schedule against it.
      val outputHistoryRepo = new OutputHistoryRepository(ctx)
      // HEL-1276: opt-in node payload history; built once so the run path, the read route and the
      // retention pass share one repository and one set of caps.
      val nodePayloadHistoryRepo = new NodePayloadHistoryRepository(ctx)
      val payloadHistoryConfig   = PayloadHistoryConfig.fromEnv()
      val apiTokenRepo       = new ApiTokenRepository(ctx)
      val binaryRefRepo      = new BinaryRefRepository(ctx)
      val imageUploadRepo    = new ImageUploadRepository(ctx)
      val alertRuleRepo      = new AlertRuleRepository(ctx)
      // HEL-466: HEL-455 left this unconstructed, so /api/alerts and the
      // evaluation engine were both unreachable in production — fixes that
      // pre-existing gap (see proposal.md "Gap found during planning").
      val alertEventRepo     = new AlertEventRepository(ctx)
      // HEL-2258: told of schedule writes and, on each tick, of the live schedules; bound to the live scheduler below.
      val liveScheduleWake     = new LiveScheduleWake
      val pipelineScheduleRepo = new PipelineScheduleRepository(ctx, onChanged = liveScheduleWake.changed _)
      // HEL-904 task 4.1: `MetricRepository`/`/api/metrics` deleted outright —
      // metrics no longer exist.
      // HEL-472 (420-A): /api/preferences persistence for the in-app agent's authoring defaults.
      val agentPreferencesRepo = new AgentPreferencesRepository(ctx)
      // HEL-478 (420-B): /api/agent/memory persistence for the in-app agent's free-form memory.
      val agentMemoryRepo = new AgentMemoryRepository(ctx)
      // HEL-702: TOTP MFA — raw Slick Database, not DbContext (no RLS; read
      // pre-identity on the login path, like userRepo/userSessionRepo above).
      val mfaRepo = new MfaRepository(db)
      // HEL-471/HEL-477: audit event append-only store, wired into every
      // mutating service via ApiRoutes(auditEventRepo = ...) below.
      val auditEventRepo = new AuditEventRepository(ctx)

      val fileSystem = sys.env.get("HELIO_UPLOADS_BACKEND").map(_.toLowerCase) match {
        case None | Some("local") => LocalFileSystem.fromEnv()
        case Some("gcs") => GcsFileSystem.fromEnv()
        case Some(unknown) =>
          logger.error("Unknown HELIO_UPLOADS_BACKEND value: {}. Supported values: local, gcs", unknown)
          system.terminate()
          throw new IllegalStateException(s"Unknown HELIO_UPLOADS_BACKEND value: $unknown")
      }

      // HEL-2309: from here on java.util.logging records (Google libraries, the PostgreSQL driver) go through Logback.
      JulBridge.install()

      val pipelineRunCache = new PipelineRunCache()

      // HEL-904 task 2.10: `SourceSchemaHealthCheck` (HEL-256) is retired
      // outright, not rewired -- its entire purpose was flagging a
      // `data_sources` row with no linked `data_types` companion row, and
      // the DataType/companion-row concept it was built to police no
      // longer exists (`data_sources.inferred_schema` holds the schema
      // directly now).

      // HEL-822 task 8.3: injected ConnectorRepository/ConnectorCredentialRepository, wired
      // as optional/defaulted constructor params so the 20 fetchOverride-based test
      // constructions of RestApiConnectorDriver keep compiling unchanged.
      val connectorMasterKeyProvider = new EnvMasterKeyProvider()
      val connectorSecretBackend     = new EncryptedSecretBackend(connectorMasterKeyProvider)
      val connectorCredentialRepo    = new ConnectorCredentialRepository(ctx, connectorSecretBackend)
      val connectorRepo              = new ConnectorRepository(ctx, connectorCredentialRepo)
      // HEL-879 design.md Decision 5: the driver's resolveHost/isBlocked
      // egress guard is wired HERE, its sole production construction site --
      // ApiRoutes receives a ready-made driver as a constructor param and
      // cannot reach this seam.
      // HEL-504 D6: the ONE Google Sheets token provider of this process. The driver reads Sheets tokens through it and `ApiRoutes` hands the
      // same instance to the grant routes (`GoogleSheetsSettings.tokenProvider`), so a refresh by either is seen by both. Built from the same
      // inputs `GoogleSheetsWiring` uses: the grant repository, the credential repository, a token client, the clock.
      val sheetsRedirectUri = sys.env.get("GOOGLE_SHEETS_REDIRECT_URI")
      // HEL-2216: the process's ONE feature-flag resolver; the SAME instance goes to `ApiRoutes` (every user response, the brand list, the
      // Sheets routes and writes) and into the token wiring, whose gate every Sheets read passes through.
      val featureFlags      = FeatureFlagWiring.build(sys.env)
      val sheetsTokenWiring = GoogleSheetsTokenWiring.build(
        connectorCredentialRepo,
        new GoogleSheetsGrantRepository(ctx, connectorCredentialRepo),
        new GoogleTokenClient(googleClientId, googleClientSecret, sheetsRedirectUri.map(_.trim).filter(_.nonEmpty).getOrElse("")),
        SystemClock,
        featureFlags,
        FeatureGate.tierLookup(userRepo)
      )
      val connector = new RestApiConnectorDriver(
        connectorRepoOpt = Some(connectorRepo),
        credentialRepoOpt = Some(connectorCredentialRepo),
        resolveHost = ContentSourceSupport.defaultResolveHost,
        isBlocked = (_, addr) => ContentSourceSupport.isBlockedAddress(addr),
        tokenSource = Some(sheetsTokenWiring.tokenSource),
        // HEL-595: the ONE client-credentials token cache of this process, in memory only, over the same egress guard.
        clientCredentials = Some(new ClientCredentialsTokens(
          new OAuthTokenClient(ContentSourceSupport.defaultResolveHost, (_, addr) => ContentSourceSupport.isBlockedAddress(addr)).fetch
        )(context.executionContext)),
        // HEL-2275: the sign-in tokens of authorization-code Connectors, read from the database for each read.
        authorizationCode = Some(new AuthorizationCodeTokens(connectorRepo.oauthGrants, connectorRepo,
          new OAuthTokenClient(ContentSourceSupport.defaultResolveHost, (_, addr) => ContentSourceSupport.isBlockedAddress(addr))))
      )

      // HEL-822 design.md Decision 7: idempotent startup migration, after Flyway
      // (Database.initApp above) and before HttpServer.start below — the backend does not
      // begin serving traffic on a REST source until any legacy rows it owns have either
      // been migrated or explicitly logged as failed-and-skipped.
      val migrationDone: Future[Unit] = RestSourceConnectorMigration.run(dataSourceRepo, connectorRepo, ctx, logger)

      val host      = sys.env.getOrElse("HELIO_HTTP_HOST", "0.0.0.0")
      val port      = sys.env.get("PORT")
        .orElse(sys.env.get("HELIO_HTTP_PORT"))
        .flatMap(_.toIntOption)
        .getOrElse(8080)
      val corsAllowedOrigins = sys.env
        .getOrElse("CORS_ALLOWED_ORIGINS", "http://localhost:5173")
        .split(",")
        .map(_.trim)
        .filter(_.nonEmpty)
        .toSeq
      logger.info("CORS allowed origins: {}", corsAllowedOrigins.mkString(", "))
      // HEL-287 D1: COOKIE_SECURE drives both the session cookie's `Secure`
      // attribute and its derived `SameSite` (None iff secure, else Lax) —
      // see CookieConfig and design.md for the deployment-topology evidence.
      val cookieConfig = CookieConfig.fromEnv()
      logger.info("Session cookie config: secure={} sameSite={}", cookieConfig.secure, cookieConfig.sameSite)
      val apiRoutes = new ApiRoutes(
        dashboardRepo,
        panelRepo,
        dataSourceRepo,
        permissionRepo,
        fileSystem,
        connector,
        userRepo,
        userSessionRepo,
        userPreferenceRepo,
        pipelineRepo,
        pipelineStepRepo,
        pipelineRunCache,
        pipelineRunRepo,
        apiTokenRepo,
        binaryRefRepo,
        imageUploadRepo,
        googleClientId,
        googleClientSecret,
        googleRedirectUri,
        corsAllowedOrigins,
        cookieConfig,
        alertRuleRepo = alertRuleRepo,
        alertEventRepo = alertEventRepo,
        pipelineScheduleRepo = pipelineScheduleRepo,
        dbContext = ctx,
        agentPreferencesRepo = agentPreferencesRepo,
        agentMemoryRepo = agentMemoryRepo,
        mfaRepo = mfaRepo,
        auditEventRepo = auditEventRepo,
        pipelineRunGuardRepo = pipelineRunGuardRepo,
        autoRunDebounceRepo = autoRunDebounceRepo,
        pipelineRunNotifyBus = pipelineRunNotifyBus,
        outputHistoryRepo = outputHistoryRepo,
        nodePayloadHistoryRepo = nodePayloadHistoryRepo,
        payloadHistoryConfig = payloadHistoryConfig,
        // HEL-492: optional; while this is unset the googleSheets flag resolves off for every tier (403 FEATURE_OFF), see FeatureFlagWiring.
        googleSheets = GoogleSheetsSettings(redirectUri = sheetsRedirectUri, tokenProvider = Some(sheetsTokenWiring.provider)),
        featureFlags = featureFlags,
        twitch = TwitchSettings.fromEnv(sys.env)
      )
      // HEL-2257: the hourly-or-better token validation Twitch's rules ask for.
      context.spawn(TwitchTokenValidationActor(apiRoutes.twitchValidationPass), "twitch-token-validation")

      // HEL-415: scheduler runtime — reuses apiRoutes.pipelineRunService so
      // scheduled runs share the manual-run path's PipelineRunCache/
      // PipelineRunRegistry (design.md Decision 5).
      val schedulerTickInterval = config.getInt("helio.scheduler.tick-interval-seconds").seconds
      // HEL-1208: same ProductTelemetryConfig.fromEnv() values ApiRoutes reads for its own limiter.
      val productEventRollupService =
        new ProductEventRollupService(new ProductEventRepository(ctx), ProductTelemetryConfig.fromEnv(), SystemClock)
      val outputHistoryRetentionService =
        new OutputHistoryRetentionService(
          outputHistoryRepo, OutputHistoryRetentionConfig.fromEnv(), SystemClock, nodePayloadHistoryRepo, payloadHistoryConfig, new OutputInsightRepository(ctx)
        )
      // HEL-1434: drains the stored-object deletion queue (V128) over the SAME FileSystem the uploads are written to.
      val storedObjectDeletionService =
        new StoredObjectDeletionService(new StoredObjectDeletionRepository(ctx), fileSystem, SystemClock)
      val pipelineSchedulerService = new PipelineSchedulerService(
        pipelineScheduleRepo,
        pipelineRepo,
        pipelineStepRepo,
        pipelineRunRepo,
        apiRoutes.pipelineRunService,
        SystemClock,
        pipelineRunGuardRepo = pipelineRunGuardRepo,
        autoRunDebounceRepo = autoRunDebounceRepo,
        // HEL-1384: the SAME trigger service the write path uses, so the fire-time verdict cannot drift.
        autoRunTriggerService = apiRoutes.autoRunTriggerServiceOpt.orNull,
        productEventRollupService = productEventRollupService,
        outputHistoryRetentionService = outputHistoryRetentionService,
        // HEL-1511: the reaper publishes each reaped run's terminal `failed` event on the run service's own registry.
        registry = apiRoutes.runRegistry,
        storedObjectDeletionService = storedObjectDeletionService,
        // HEL-1743 D5: the SAME service the run path and the refresh route use; `daily` renders at 06:00 UTC on this tick.
        insightTickPass = apiRoutes.insightRenderService,
        // HEL-499: same env-sourced limits as the routes' throttle (it only needs the window to judge a row stale).
        loginThrottle = new LoginThrottle(new LoginAttemptRepository(ctx), LoginThrottleConfig.fromEnv(), SystemClock),
        liveSchedules = liveScheduleWake,
        // HEL-562: account deletions, one job per tick.
        accountDeletionService = apiRoutes.accountDeletionJob()
      )
      // HEL-2258: bound BEFORE the first tick is scheduled, so that tick already reaches it.
      liveScheduleWake.start(context, pipelineScheduleRepo, pipelineSchedulerService)
      context.spawn(PipelineSchedulerActor(pipelineSchedulerService, schedulerTickInterval), "pipeline-scheduler")
      // HEL-1167: the real system clock -- the write path's fire_at comes from Instant.now().
      autoRunDeadlineWake.set(
        context.spawn(AutoRunWakeActor(pipelineSchedulerService.fireDueAutoRun _, SystemClock), "auto-run-deadline-wake")
      )
      // HEL-1511: the liveness heartbeat is its own 30 s timer (the scheduler tick is stalled for a long scheduled
      // run's whole duration) and stamps exactly the runs the run service's tracker says this process is executing.
      context.spawn(
        RunHeartbeatActor(new RunHeartbeatService(apiRoutes.pipelineRunService.liveRunTracker, pipelineRunRepo), RunHeartbeatService.IntervalSeconds.seconds),
        "run-heartbeat"
      )

      // HEL-822 design.md Decision 7: the migration future is awaited (via flatMap, not
      // blocked) before HttpServer.start — the backend does not begin serving traffic on a
      // REST source until any legacy rows it owns have either been migrated or explicitly
      // logged as failed-and-skipped. A hard failure of the migration future itself (as
      // opposed to a per-row skip, which the migration handles internally) is logged and the
      // server still starts, rather than hanging startup forever on an unexpected error.
      migrationDone
        .recover { case e =>
          logger.error("RestSourceConnectorMigration failed unexpectedly; continuing startup", e)
        }
        .flatMap(_ => HttpServer.start(apiRoutes.routes, host, port))
        .onComplete {
        case Success(binding) =>
          logger.info("Helio backend listening on {}", binding.localAddress)
        case Failure(exception) =>
          logger.error("Failed to start HTTP server", exception)
          system.terminate()
      }(context.executionContext)

      Behaviors.empty
  }
}
