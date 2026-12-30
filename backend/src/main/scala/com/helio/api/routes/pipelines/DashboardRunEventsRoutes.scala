package com.helio.api.routes.pipelines

import com.helio.api.{ErrorResponse, JsonProtocols}
import com.helio.api.protocols.pipelines.RunSharingRequests
import com.helio.domain.model.{AuthenticatedUser, PipelineId}
import com.helio.infrastructure.persistence.pipelines.FinishedRun
import com.helio.services.ratelimit.AccountSlots
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.server.Directives._
import org.apache.pekko.http.scaladsl.server.{Directive1, Route}
import org.apache.pekko.stream.Materializer
import org.slf4j.LoggerFactory

import scala.concurrent.{ExecutionContext, Future}
import scala.util.{Failure, Success}

object DashboardRunEventsRoutes {
  val MaxBodyBytes: Int           = 16 * 1024
  val MaxStreamsPerAccount: Int   = 20
  val RetryAfterSeconds: Long     = 30L

  val EventStream: ContentType =
    ContentType(MediaType.customWithOpenCharset("text", "event-stream"), HttpCharsets.`UTF-8`)
}

/** `POST /api/run-events` (HEL-2276): one long-lived stream of the finished runs of every pipeline a page shows. A POST
 *  because 100 ids do not fit a URI; mounted inside `authenticate`, so the CSRF header, scoped-token confinement and the
 *  general limiter (one request) apply. An unknown and a forbidden id are both silently absent. */
final class DashboardRunEventsRoutes(
    user: AuthenticatedUser,
    credential: Directive1[() => Future[Boolean]],
    accessibleIds: Set[PipelineId] => Future[Set[PipelineId]],
    latestFinished: Set[PipelineId] => Future[Map[PipelineId, Vector[FinishedRun]]],
    registry: PipelineRunRegistry,
    slots: AccountSlots,
    settings: RunEventsSettings = RunEventsSettings()
)(implicit ec: ExecutionContext, mat: Materializer)
    extends JsonProtocols {
  import DashboardRunEventsRoutes._

  private val log = LoggerFactory.getLogger(getClass)

  val routes: Route =
    path("run-events") {
      post {
        RunSharingHttp.jsonBody(MaxBodyBytes) { json =>
          RunSharingRequests.events(json) match {
            case Left(message) => complete(StatusCodes.BadRequest, ErrorResponse(message))
            case Right(request) =>
              credential { stillSignedIn =>
                slots.tryAcquire(user.id.value) match {
                  case None          => RunSharingHttp.tooMany(RetryAfterSeconds, "Too many run streams are open")
                  case Some(release) => open(request.pipelineIds.map(PipelineId(_)), stillSignedIn, release)
                }
              }
          }
        }
      }
    }

  /** Design D3: check, register, read, then send what was read and after it what was buffered meanwhile, so a run is in
   *  the snapshot, on the stream or both, never in neither. */
  private def open(asked: Vector[PipelineId], stillSignedIn: () => Future[Boolean], release: () => Unit): Route = {
    val askedAt = settings.nanoTime()
    val opening = Future.delegate(accessibleIds(asked.toSet)).flatMap { seen =>
      val ids          = asked.filter(seen.contains)
      val subscription = registry.subscribeMany(ids.map(_.value))
      Future.delegate(latestFinished(seen)).transform {
        case Success(finished) => Success((ids, subscription, finished))
        case Failure(e)        => subscription.close(); Failure(e)
      }
    }
    onComplete(opening) {
      case Failure(e) =>
        release()
        // HEL-299: full detail server-side, a generic body to the client.
        log.error("Opening a run stream failed", e)
        complete(StatusCodes.InternalServerError, ErrorResponse("Internal server error"))
      case Success((ids, subscription, finished)) =>
        val access   = new RunStreamAccess(ids.toSet, askedAt, stillSignedIn, accessibleIds, subscription.remove, settings)
        val snapshot = DashboardRunFrames.latestRuns(ids, finished, settings.now())
        val frames = RunSharingHttp.releasedWhenDone(
          DashboardRunEventsStream(snapshot, subscription, access, settings), settings.unreadAfter
        ) { () => subscription.close(); release() }
        complete(HttpResponse(entity = HttpEntity.Chunked.fromData(EventStream, frames)))
    }
  }
}
