package com.helio.services.pipelines

import com.helio.domain.model.{PipelineId, PipelineSchedule, PipelineScheduleId, UserId}
import com.helio.domain.util.{Clock, ScheduleCadence}
import com.helio.infrastructure.persistence.pipelines.TickCandidate
import org.slf4j.LoggerFactory

import java.time.Instant
import scala.collection.mutable
import scala.concurrent.{ExecutionContext, Future}
import scala.util.{Failure, Success, Try}

/** Where the scheduler tick reports the enabled live schedules it saw. */
trait LiveScheduleSink {
  def sync(live: Vector[TickCandidate]): Unit
}

/** HEL-2258 D4/D5: when each live schedule of this backend is due, and which may run now. It submits nothing without the
 *  database claim, so two backends can hold the same schedules.
 *
 *  Not thread-safe: every call is one [[handle]] on one thread ([[com.helio.app.LiveScheduleActor]]). Work it starts
 *  comes back as an [[LiveScheduleEngine.Event]] through `dispatch`. It owns no timer: after each event the caller
 *  wakes it again at [[nextWakeAt]].
 *
 *  Places: at most `runsPerOwner` of one owner's and `runsPerBackend` of all schedules are claiming or running at once.
 *  A place is taken BEFORE the claim, so a schedule that must wait stays unclaimed for the other backend. */
final class LiveScheduleEngine(
    port: LiveSchedulePort,
    clock: Clock,
    config: LiveScheduleConfig,
    dispatch: Future[LiveScheduleEngine.Event] => Unit
)(implicit ec: ExecutionContext) {

  import LiveScheduleEngine._

  private val log = LoggerFactory.getLogger(getClass)

  private sealed trait Phase
  private case object Idle    extends Phase
  private case object Arming  extends Phase // computing a first next_run_at; holds no place
  private case object Claiming extends Phase
  private case object Running extends Phase

  private final class Entry(var candidate: TickCandidate, var tryAt: Instant) {
    var due: Option[Instant] = candidate.schedule.nextRunAt
    var phase: Phase         = Idle
    var dropped              = false
    var reportedWaiting      = false
    def schedule: PipelineSchedule = candidate.schedule
    def holdsPlace: Boolean        = phase == Claiming || phase == Running
    def period: Long               = ScheduleCadence.livePeriodSeconds(schedule.kind, schedule.expression).getOrElse(config.minIntervalSeconds)
  }

  private val entries = mutable.LinkedHashMap.empty[PipelineScheduleId, Entry]

  def handle(event: Event): Unit = {
    event match {
      case Sync(live) =>
        val seen = live.map(_.schedule.id).toSet
        entries.keys.filterNot(seen).toVector.foreach(drop)
        live.foreach(upsert)
      case Changed(pipelineId) => request(port.read(pipelineId), Read(pipelineId, _))
      case Read(pipelineId, result) =>
        result match {
          case Success(found) =>
            entries.values.filter(e => e.schedule.pipelineId == pipelineId && !found.exists(_.schedule.id == e.schedule.id))
              .map(_.schedule.id).toVector.foreach(drop)
            found.foreach(upsert)
          case Failure(ex) => log.warn(s"Live schedules: reading pipeline ${pipelineId.value} failed; the next tick retries", ex)
        }
      case Armed(id, result)   => entries.get(id).foreach(armed(_, result))
      case Claimed(id, result) => entries.get(id).foreach(claimed(_, result))
      case Reread(id, result)  => entries.get(id).foreach(reread(_, result))
      case RunEnded(id) =>
        entries.get(id).foreach { e =>
          e.phase = Idle
          if (e.dropped) entries -= id
        }
      case Wake => ()
    }
    startDue()
  }

  /** The earliest future time an idle schedule wants to be tried. A schedule already due and waiting for a place is not
   *  in it: the end of a run is what starts it. */
  def nextWakeAt: Option[Instant] = {
    val now = clock.now()
    entries.values.filter(e => e.phase == Idle && e.tryAt.isAfter(now)).map(_.tryAt).minOption
  }

  private def upsert(candidate: TickCandidate): Unit =
    entries.get(candidate.schedule.id) match {
      case None =>
        entries(candidate.schedule.id) = new Entry(candidate, candidate.schedule.nextRunAt.getOrElse(clock.now()))
      case Some(e) =>
        e.dropped = false
        e.candidate = candidate
        // A busy entry learns the stored time from its own claim. An unchanged one keeps its retry time.
        if (e.phase == Idle && candidate.schedule.nextRunAt != e.due) adopt(e, candidate.schedule.nextRunAt)
    }

  private def drop(id: PipelineScheduleId): Unit =
    entries.get(id).foreach { e =>
      if (e.phase == Idle) entries -= id else e.dropped = true
    }

  private def adopt(e: Entry, stored: Option[Instant]): Unit = {
    e.due = stored
    e.tryAt = stored.getOrElse(clock.now())
    e.reportedWaiting = false
  }

  /** Starts every schedule whose time has come, the oldest due first, as far as places allow. */
  private def startDue(): Unit = {
    val now = clock.now()
    entries.values.filter(e => e.phase == Idle && !e.tryAt.isAfter(now)).toVector
      .sortBy(e => e.due.getOrElse(now))
      .foreach { e =>
        e.due match {
          case None =>
            e.phase = Arming
            val id = e.schedule.id
            request(port.arm(e.schedule, now.plusSeconds(e.period)), Armed(id, _))
          case Some(due) if hasPlace(e.candidate.ownerId) =>
            e.phase = Claiming
            e.reportedWaiting = false
            val id = e.schedule.id
            val next     = ScheduleCadence.nextLive(due, now, e.period)
            val idleNext = ScheduleCadence.nextLive(due, now, config.idlePeriodSeconds)
            request(port.claim(id, due, now, next, idleNext), Claimed(id, _))
          case Some(due) =>
            if (!e.reportedWaiting && now.isAfter(due.plusSeconds(e.period))) {
              e.reportedWaiting = true
              log.warn(s"Live schedules: pipeline ${e.schedule.pipelineId.value} has waited more than its interval for a free place")
            }
        }
      }
  }

  private def hasPlace(owner: UserId): Boolean = {
    val held = entries.values.filter(_.holdsPlace)
    held.size < config.runsPerBackend && held.count(_.candidate.ownerId == owner) < config.runsPerOwner
  }

  private def armed(e: Entry, result: Try[Option[TickCandidate]]): Unit = {
    e.phase = Idle
    result match {
      case Success(Some(found)) if !e.dropped => e.candidate = found; adopt(e, found.schedule.nextRunAt)
      case Success(_)                         => entries -= e.schedule.id
      case Failure(ex)                        => retryLater(e, "arming", ex)
    }
  }

  private def claimed(e: Entry, result: Try[Option[Option[Instant]]]): Unit =
    result match {
      // Claimed: arm from the time as STORED, then run.
      case Success(Some(stored)) =>
        adopt(e, stored)
        e.phase = Running
        val id = e.schedule.id
        request(port.run(e.schedule), (_: Try[Unit]) => RunEnded(id))
      // Refused: keep the place until the row has been read again.
      case Success(None) =>
        val id = e.schedule.id
        request(port.read(e.schedule.pipelineId), Reread(id, _))
      case Failure(ex) =>
        e.phase = Idle
        if (e.dropped) entries -= e.schedule.id else retryLater(e, "claiming", ex)
    }

  private def reread(e: Entry, result: Try[Option[TickCandidate]]): Unit = {
    e.phase = Idle
    val now = clock.now()
    result match {
      case Success(Some(found)) if !e.dropped && found.schedule.id == e.schedule.id =>
        e.candidate = found
        if (found.schedule.nextRunAt != e.due) adopt(e, found.schedule.nextRunAt)
        // Still the same time: not due yet by the database's measure, or a run of the pipeline is open.
        else e.tryAt = e.due.filter(_.isAfter(now)).getOrElse(now.plusSeconds(RetrySeconds))
      case Success(_)  => entries -= e.schedule.id
      case Failure(ex) => retryLater(e, "reading", ex)
    }
  }

  private def retryLater(e: Entry, what: String, ex: Throwable): Unit = {
    log.warn(s"Live schedules: $what the schedule of pipeline ${e.schedule.pipelineId.value} failed; retrying", ex)
    e.tryAt = clock.now().plusSeconds(RetrySeconds)
  }

  private def request[A](work: => Future[A], event: Try[A] => Event): Unit =
    dispatch(Future.delegate(work).transform(result => Success(event(result))))
}

object LiveScheduleEngine {
  /** How long a schedule that is due but cannot be claimed waits before the next try. */
  val RetrySeconds: Long = 1L

  sealed trait Event
  /** The tick's list of every enabled live schedule. */
  final case class Sync(live: Vector[TickCandidate]) extends Event
  /** A schedule of this pipeline was written or deleted on this backend. */
  final case class Changed(pipelineId: PipelineId) extends Event
  case object Wake extends Event
  final case class Read(pipelineId: PipelineId, result: Try[Option[TickCandidate]]) extends Event
  final case class Armed(id: PipelineScheduleId, result: Try[Option[TickCandidate]]) extends Event
  final case class Claimed(id: PipelineScheduleId, result: Try[Option[Option[Instant]]]) extends Event
  final case class Reread(id: PipelineScheduleId, result: Try[Option[TickCandidate]]) extends Event
  final case class RunEnded(id: PipelineScheduleId) extends Event
}
