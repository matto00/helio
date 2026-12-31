package com.helio.api.routes.pipelines

import com.helio.api.{ApiRoutesCoreWiring, ApiRoutesPipelineWiring}
import com.helio.api.http.TopLevelErrorHandlers
import com.helio.domain.connectors.SchemaUnits
import com.helio.domain.history.PayloadHistoryConfig
import com.helio.domain.model.AuthenticatedUser
import com.helio.infrastructure.persistence.pipelines.PipelineRepository
import com.helio.services.ratelimit.AccountSlots
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.server.Directives._
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.http.scaladsl.settings.ServerSettings
import org.apache.pekko.stream.{Materializer, SystemMaterializer}

import scala.concurrent.ExecutionContext

/** HEL-2276: the shared run stream and the joint read, mounted together. It also builds the Output and Pipeline routes the
 *  tree mounts, so a joint read is answered by the same routes, built the same way, as the single request. Holds the
 *  process's per-account limits, so there is one instance per route tree. */
private[api] final class DashboardRunRouteGroup(
    core: ApiRoutesCoreWiring,
    pipelines: ApiRoutesPipelineWiring,
    pipelineRepo: PipelineRepository,
    payloadHistoryConfig: PayloadHistoryConfig,
    schemaUnits: SchemaUnits
)(implicit system: ActorSystem[_]) {

  private implicit val ec: ExecutionContext = system.executionContext
  private implicit val mat: Materializer    = SystemMaterializer(system).materializer

  private val streams      = new AccountSlots(DashboardRunEventsRoutes.MaxStreamsPerAccount)
  private val limits       = JointReadLimits()
  private val readSettings = JointReadSettings(maxUriLength = ServerSettings(system.classicSystem).parserSettings.maxUriLength)

  def pipelineRoutes(user: AuthenticatedUser): Route =
    new PipelineRoutes(pipelines.pipelineService, user, Some(pipelines.draftSaveService), schemaUnits).routes

  def outputRoutes(user: AuthenticatedUser): Route =
    new OutputRoutes(pipelines.outputService, user, Some(pipelines.outputHistoryService),
      Some((core.resolvedNodePayloadHistoryRepo, payloadHistoryConfig)), Some(pipelines.outputInsightReadService),
      Some(InsightRefreshWiring(pipelines.insightRenderService, core.insightRefreshRateLimitDirective, core.insightRefreshRateLimitPerWindow)), pipelines.liveSchedulesOpt).routes

  /** This user's single-request routes as a function, sealed with the same top-level handlers as the tree. */
  private def single(user: AuthenticatedUser) =
    Route.toFunction(
      handleExceptions(TopLevelErrorHandlers.topLevelExceptionHandler) {
        handleRejections(TopLevelErrorHandlers.topLevelRejectionHandler) {
          concat(pipelineRoutes(user), outputRoutes(user))
        }
      }
    )(system.classicSystem)

  def routes(user: AuthenticatedUser): Route =
    concat(
      new DashboardRunEventsRoutes(
        user, core.authDirectives.credentialRecheck(user), pipelineRepo.accessibleIds(_, user),
        pipelines.pipelineRunService.latestFinishedInternal, core.runRegistry, streams
      ).routes,
      new JointReadRoutes(user, () => single(user), limits, readSettings, JointReadPrice.of(_, priceLookups(user))).routes
    )

  private def priceLookups(user: AuthenticatedUser) =
    JointReadPrice.Lookups(core.nodeSnapshotRepo.outputNodes, pipelineRepo.accessibleIds(_, user), core.nodeSnapshotRepo.savedRowCounts)
}
