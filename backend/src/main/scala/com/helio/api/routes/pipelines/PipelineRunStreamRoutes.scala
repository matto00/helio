package com.helio.api.routes.pipelines

import org.apache.pekko.http.scaladsl.model.{ContentType, HttpCharsets, HttpEntity, HttpResponse, MediaType, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Directives._
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.api.{ErrorResponse, JsonProtocols}
import com.helio.api.protocols.IdParsing.PipelineIdSegment
import com.helio.domain.model.AuthenticatedUser
import com.helio.services.pipelines.PipelineRunService
import org.slf4j.LoggerFactory

import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString

import scala.concurrent.ExecutionContext
import scala.concurrent.duration.{DurationInt, FiniteDuration}
import scala.util.{Failure, Success}

/** HEL-1643: keep-alive for an idle run-events subscription. One frame is also sent as soon as the stream opens, so
 *  a buffering proxy (Vite's dev proxy forwards headers only with the first body byte) flushes the response headers
 *  at once instead of looking hung until the first heartbeat. An SSE comment frame (a line starting with `:`) is
 *  ignored by every SSE parser; sending one whenever the stream has been quiet for `Interval` keeps the server's
 *  connection idle-timeout (Pekko default 60 s) from cutting a subscription that has no run in flight. */
object RunEventsHeartbeat {
  val Interval: FiniteDuration = 15.seconds
  val Frame: ByteString        = ByteString(":\n\n")
}

/** GET `/api/pipelines/:id/run-events` — SSE stream of run status events. */
final class PipelineRunStreamRoutes(
    runService: PipelineRunService,
    user: AuthenticatedUser,
    heartbeatInterval: FiniteDuration = RunEventsHeartbeat.Interval
)(implicit ec: ExecutionContext)
    extends JsonProtocols {

  private val log = LoggerFactory.getLogger(getClass)

  private val sseContentType: ContentType =
    ContentType(MediaType.customWithOpenCharset("text", "event-stream"), HttpCharsets.`UTF-8`)

  val routes: Route =
    pathPrefix("pipelines" / PipelineIdSegment / "run-events") { pipelineId =>
      pathEndOrSingleSlash {
        get {
          // HEL-279: sharing-aware — owner, editor, and viewer grantees can subscribe.
          onComplete(runService.pipelineExistsShared(pipelineId, user)) {
            case Failure(ex) =>
              // The access check should never fail for a valid request; if it
              // does, log the full exception server-side for diagnosis and
              // return a generic body so we do not leak internal detail to the
              // client (HEL-299).
              log.error(s"run-events access check failed for pipeline ${pipelineId.value}", ex)
              complete(StatusCodes.InternalServerError, ErrorResponse("Internal server error"))
            case Success(false) =>
              complete(StatusCodes.NotFound, ErrorResponse("Pipeline not found: " + pipelineId.value))
            case Success(true) =>
              val registry = runService.eventRegistry
              if (registry == null)
                complete(StatusCodes.ServiceUnavailable, ErrorResponse("SSE registry not available"))
              else {
                val byteSource = registry.subscribe(pipelineId.value)
                  .map(RunStatusEvent.toSseBytes)
                  .keepAlive(heartbeatInterval, () => RunEventsHeartbeat.Frame)
                  .prepend(Source.single(RunEventsHeartbeat.Frame))
                complete(HttpResponse(entity = HttpEntity.Chunked.fromData(sseContentType, byteSource)))
              }
          }
        }
      }
    }
}
