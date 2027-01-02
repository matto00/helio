package com.helio.services.account

import com.helio.domain.util.Clock
import com.helio.infrastructure.persistence.account.AccountDeletionJobRepository
import com.helio.infrastructure.persistence.account.AccountDeletionJobRepository.Job
import org.postgresql.util.PSQLException
import org.slf4j.LoggerFactory

import java.time.{Duration, Instant}
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import scala.concurrent.{ExecutionContext, Future}
import scala.jdk.CollectionConverters._
import scala.util.control.NonFatal

/** HEL-562 D7/D12: runs the account deletion jobs, at most one more job per pass and a few at a time per process. Never fails. A job
 *  is retried with growing pauses and no limit; log lines name the job id and the step, never the user or a value. A job that
 *  has not renewed its lease for the lease time gives up its place, so one that hangs for good holds back no other.
 *  The owner is told by email about a job that stays unfinished ([[StuckDeletionNotice]]).
 *
 *  `afterStep` is for specs that stop a worker between two steps. */
class AccountDeletionService(
    jobs: AccountDeletionJobRepository,
    steps: AccountDeletionSteps,
    clock: Clock,
    notice: StuckDeletionNotice,
    leaseSeconds: Long = AccountDeletionService.LeaseSeconds,
    afterStep: String => Future[Unit] = _ => Future.unit
)(implicit ec: ExecutionContext) {

  import AccountDeletionService._

  private val log             = LoggerFactory.getLogger(getClass)
  /** One entry per job this process is working on: when its lease was last taken or renewed. */
  private val places          = new ConcurrentHashMap[AnyRef, Instant]()
  private val lastOverdueLog  = new AtomicReference(Instant.EPOCH)

  /** `true` when this pass finished a deletion. The owner's email and the overdue report are made whether or not a job can be
   *  claimed, so a job that hangs in this process is still reported; and one long job does not hold back the others (a pass
   *  claims one more, up to [[MaxConcurrentJobs]]). The email comes first, so its step is not one of a try this pass starts. */
  def runPass(): Future[Boolean] =
    Future.unit
      .flatMap(_ => notice.sendDue())
      .flatMap(_ => reportOverdue())
      .flatMap(_ => claimAndRun())
      .recover { case NonFatal(e) =>
        log.error("Account deletion pass failed ({})", describe(e))
        false
      }

  /** A new place, unless [[MaxConcurrentJobs]] others hold a lease that has not run out. */
  private def takePlace(): Option[AnyRef] = places.synchronized {
    val now  = clock.now()
    val live = places.values.asScala.count(_.plusSeconds(leaseSeconds).isAfter(now))
    Option.when(live < MaxConcurrentJobs) {
      val place = new AnyRef
      places.put(place, now)
      place
    }
  }

  private def claimAndRun(): Future[Boolean] =
    takePlace().fold(Future.successful(false)) { place =>
      jobs.claim(clock.now(), leaseSeconds)
        .flatMap {
          case None      => Future.successful(false)
          case Some(job) => run(job, place)
        }
        .andThen { case _ => places.remove(place) }
    }

  private def reportOverdue(): Future[Unit] = {
    val now = clock.now()
    if (now.isBefore(lastOverdueLog.get.plusSeconds(OverdueLogSeconds))) Future.unit
    else
      jobs.olderThan(now.minusSeconds(OverdueSeconds)).map { overdue =>
        if (overdue.nonEmpty) lastOverdueLog.set(now)
        overdue.foreach { case (id, step, requestedAt) =>
          log.error("Account deletion job {} is {} hours old and not finished; last step: {}", id,
            Long.box(Duration.between(requestedAt, now).toHours), step.getOrElse("none"))
        }
      }
  }

  private def run(job: Job, place: AnyRef): Future[Boolean] = {
    // A job that kills its process never reaches the failure log, so an earlier attempt count is reported at the claim.
    if (job.attempts - 1 >= FailuresBeforeError)
      log.error("Account deletion job {} claimed for attempt {}", job.id, Int.box(job.attempts))
    @volatile var step = "claim"
    val keepLease: () => Future[Unit] = () =>
      jobs.renew(job, step, clock.now(), leaseSeconds).flatMap { held =>
        if (held) {
          places.replace(place, clock.now())
          Future.unit
        } else Future.failed(new LeaseLost)
      }

    steps.all(job.userId, keepLease).foldLeft(Future.unit) { case (done, (name, work)) =>
      done.flatMap { _ => step = name; keepLease() }.flatMap(_ => work()).flatMap(_ => afterStep(name))
    }.map { _ =>
      log.info("Account deletion job {} finished on attempt {}", job.id, Int.box(job.attempts))
      true
    }.recoverWith {
      case _: LeaseLost =>
        log.warn("Account deletion job {} lost its lease at step {}; another worker has it", job.id, step)
        Future.successful(false)
      case NonFatal(e) =>
        val message = "Account deletion job {} failed at step {} on attempt {} ({})"
        val args    = Seq[AnyRef](job.id, step, Int.box(job.attempts), describe(e))
        if (job.attempts > FailuresBeforeError) log.error(message, args: _*) else log.warn(message, args: _*)
        jobs.fail(job, step, clock.now().plusSeconds(backoffSeconds(job.attempts))).map(_ => false)
    }
  }
}

object AccountDeletionService {
  val MaxConcurrentJobs: Int        = 3
  val LeaseSeconds: Long            = 600L
  val FailuresBeforeError: Int      = 2
  val OverdueSeconds: Long          = 24L * 60 * 60
  val OverdueLogSeconds: Long       = 60L * 60
  private val MaxBackoffSeconds     = 6L * 60 * 60

  final class LeaseLost extends RuntimeException("the lease is held by another worker")

  /** 1 minute, doubled per attempt, at most 6 hours. */
  def backoffSeconds(attempts: Int): Long = math.min(MaxBackoffSeconds, 60L << math.min(math.max(attempts - 1, 0), 20))

  /** Exception class, and for the database SQLSTATE and constraint name. Never a message: it can carry values. */
  private[account] def describe(e: Throwable): String = e match {
    case p: PSQLException =>
      val constraint = Option(p.getServerErrorMessage).flatMap(m => Option(m.getConstraint)).getOrElse("none")
      s"${p.getClass.getName}, SQLSTATE ${p.getSQLState}, constraint $constraint"
    case other => other.getClass.getName
  }
}
