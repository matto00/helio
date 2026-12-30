package com.helio.api.routes.pipelines

import com.helio.domain.model.PipelineId
import com.helio.infrastructure.persistence.pipelines.FinishedRun
import org.apache.pekko.NotUsed
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import org.slf4j.LoggerFactory
import spray.json._

import java.time.Instant
import scala.concurrent.{ExecutionContext, Future}
import scala.concurrent.duration.{DurationInt, FiniteDuration}
import scala.util.control.NonFatal

/** HEL-2276: the times of the shared run stream (design D4, D5). Constructor values, not settings; a spec shortens them. */
final case class RunEventsSettings(
    heartbeat: FiniteDuration = RunEventsHeartbeat.Interval,
    // 12 s, so an idle stream is closed within 15 s of access or session ending, the query included.
    checkEvery: FiniteDuration = 12.seconds,
    staleAfter: FiniteDuration = 5.seconds,
    reopenAfter: FiniteDuration = 240.seconds,
    endAfter: FiniteDuration = 270.seconds,
    unreadAfter: FiniteDuration = 10.seconds,
    nanoTime: () => Long = () => System.nanoTime(),
    now: () => Instant = () => Instant.now()
)

/** The frames of `POST /api/run-events` (`schemas/pipelines/run-events-frame`). No error text ever goes on this stream. */
private[pipelines] object DashboardRunFrames {

  private def event(name: String, data: JsValue): ByteString = ByteString(s"event: $name\ndata: ${data.compactPrint}\n\n")

  /** One entry per pipeline in `ids`, in that order; no runs when none has finished. */
  def latestRuns(ids: Vector[PipelineId], finished: Map[PipelineId, Vector[FinishedRun]], now: Instant): ByteString =
    event("latest-runs", JsObject("pipelines" -> JsArray(ids.map { id =>
      JsObject(
        "pipelineId" -> JsString(id.value),
        "runs" -> JsArray(finished.getOrElse(id, Vector.empty).map { run =>
          JsObject(
            "runId"  -> JsString(run.runId),
            "status" -> JsString(run.status),
            "ageMs"  -> JsNumber(math.max(0L, now.toEpochMilli - run.completedAt.toEpochMilli))
          )
        })
      )
    })))

  def runStatus(pipelineId: String, run: RunStatusEvent): ByteString =
    event("run-status", JsObject(
      Map[String, JsValue]("pipelineId" -> JsString(pipelineId), "status" -> JsString(run.status)) ++
        run.runId.map(id => "runId" -> JsString(id))
    ))

  val Reopen: ByteString = event("reopen", JsObject())
}

/** The access of one open stream (design D4): which pipelines it may still carry, and when that was last asked. One check
 *  asks whether the credential still resolves to the same user and which of the pipelines that user may still see. Used by
 *  one `mapAsync(1)` stage only, so its state needs no lock. */
private[pipelines] final class RunStreamAccess(
    opened: Set[PipelineId],
    openedAt: Long,
    stillSignedIn: () => Future[Boolean],
    accessibleIds: Set[PipelineId] => Future[Set[PipelineId]],
    drop: String => Unit,
    settings: RunEventsSettings
)(implicit ec: ExecutionContext) {

  private val log = LoggerFactory.getLogger(getClass)

  @volatile private var held      = opened
  @volatile private var checkedAt = openedAt

  /** `false` when the stream must end: the credential is gone, or the check itself failed (nothing is sent then). */
  def check(): Future[Boolean] = {
    val started = settings.nanoTime()
    Future.delegate(stillSignedIn()).flatMap {
      case false => Future.successful(false)
      case true =>
        accessibleIds(held).map { seen =>
          (held -- seen).foreach(lost => drop(lost.value))
          held = seen
          checkedAt = started
          true
        }
    }.recover { case NonFatal(e) =>
      // The class only: a driver's message may carry a credential's hash or a connection string.
      log.warn("Run stream access check failed ({}); ending the stream", e.getClass.getName)
      false
    }
  }

  /** What to send for a finished run: nothing for a pipeline no longer held, `None` when the stream must end. */
  def framesFor(pipelineId: String, run: RunStatusEvent): Future[Option[Vector[ByteString]]] = {
    val fresh =
      if (settings.nanoTime() - checkedAt > settings.staleAfter.toNanos) check() else Future.successful(true)
    fresh.map { ok =>
      if (!ok) None
      else if (!held.contains(PipelineId(pipelineId))) Some(Vector.empty)
      else Some(Vector(DashboardRunFrames.runStatus(pipelineId, run)))
    }
  }
}

private[pipelines] object DashboardRunEventsStream {

  private sealed trait Signal
  private final case class Finished(pipelineId: String, run: RunStatusEvent) extends Signal
  private case object Check                                                  extends Signal
  private case object Reopen                                                 extends Signal

  /** `:` and the snapshot at once, then the finished runs of `subscription`, asked to reopen before it ends. */
  def apply(
      snapshot: ByteString,
      subscription: SharedRunSubscription,
      access: RunStreamAccess,
      settings: RunEventsSettings
  )(implicit ec: ExecutionContext): Source[ByteString, NotUsed] = {
    val live = subscription.source
      .map[Signal] { case (pipelineId, run) => Finished(pipelineId, run) }
      .merge(Source.tick(settings.checkEvery, settings.checkEvery, Check), eagerComplete = true)
      .merge(Source.tick(settings.reopenAfter, settings.reopenAfter, Reopen), eagerComplete = true)
      .mapAsync(1) {
        case Finished(pipelineId, run) => access.framesFor(pipelineId, run)
        case Check                     => access.check().map(ok => if (ok) Some(Vector.empty[ByteString]) else None)
        case Reopen                    => Future.successful(Some(Vector(DashboardRunFrames.Reopen)))
      }
      .takeWhile(_.isDefined)
      .mapConcat(_.getOrElse(Vector.empty))

    Source(Vector(RunEventsHeartbeat.Frame, snapshot))
      .concat(live)
      .keepAlive(settings.heartbeat, () => RunEventsHeartbeat.Frame)
      .takeWithin(settings.endAfter)
  }
}
