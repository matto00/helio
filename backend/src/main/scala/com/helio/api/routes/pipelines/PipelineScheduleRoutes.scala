package com.helio.api.routes.pipelines

import com.helio.api.routes.ServiceResponse
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Directives._
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.api.{ErrorResponse, JsonProtocols, PipelineScheduleResponse, PutPipelineScheduleRequest}
import com.helio.api.protocols.pipelines.{LiveScheduleLimitsResponse, PipelineScheduleListResponse}
import com.helio.api.protocols.IdParsing.PipelineIdSegment
import com.helio.domain.model.AuthenticatedUser
import com.helio.services.pipelines.PipelineScheduleService

import scala.concurrent.ExecutionContext

/** Thin HTTP shell for `/api/pipelines/:id/schedule`. All logic in
 *  [[PipelineScheduleService]]. Nested under the existing `pipelines` path
 *  prefix, mirroring `PipelineStepRoutes`'s nested-path shape. `PUT` is
 *  upsert (create-or-replace) since a pipeline has at most one schedule. */
class PipelineScheduleRoutes(
    pipelineScheduleService: PipelineScheduleService,
    user: AuthenticatedUser
)(implicit ec: ExecutionContext)
    extends JsonProtocols {

  val routes: Route = concat(listRoute, liveLimitsRoute, itemRoutes)

  /** `GET /api/pipeline-schedules/live-limits` (HEL-2258): the caller's minimum interval, limit and use. */
  private def liveLimitsRoute: Route =
    path("pipeline-schedules" / "live-limits") {
      get {
        onSuccess(pipelineScheduleService.liveLimits(user)) { l =>
          complete(LiveScheduleLimitsResponse(l.minIntervalSeconds, l.maxLive, l.usedLive))
        }
      }
    }

  /** `GET /api/pipeline-schedules` (HEL-1574). */
  private def listRoute: Route =
    path("pipeline-schedules") {
      get {
        parameters("include".optional) { include =>
          // HEL-2096: `include=shared` also lists the schedules of pipelines shared with the caller; absent is unchanged.
          if (include.exists(_ != "shared"))
            complete(StatusCodes.BadRequest, ErrorResponse("include must be 'shared'"))
          else
            onSuccess(pipelineScheduleService.listEnabled(user, includeShared = include.isDefined))(list =>
              complete(PipelineScheduleListResponse.fromDomain(list)))
        }
      }
    }

  private def itemRoutes: Route =
    pathPrefix("pipelines" / PipelineIdSegment / "schedule") { pipelineId =>
      pathEndOrSingleSlash {
        concat(
          get {
            ServiceResponse.run(pipelineScheduleService.find(pipelineId, user))(PipelineScheduleResponse.fromDomain)
          },
          put {
            entity(as[PutPipelineScheduleRequest]) { req =>
              ServiceResponse.run(pipelineScheduleService.put(pipelineId, req, user))(PipelineScheduleResponse.fromDomain)
            }
          },
          delete {
            ServiceResponse.runNoContent(pipelineScheduleService.delete(pipelineId, user))
          }
        )
      }
    }
}
