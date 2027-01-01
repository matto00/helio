package com.helio.services.alerts

import com.helio.domain.model._
import com.helio.infrastructure.persistence.alerts.{AlertAnnouncement, AlertInboxItem, AlertInboxRepository, AlertInboxStatus}
import com.helio.services.ServiceError

import java.time.Instant
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try

final case class AlertInboxPage(items: Vector[AlertInboxItem], nextCursor: Option[String])

/** One claim: how many alerts, the highest severity, and the rule's name when there is one. */
final case class AlertInboxClaim(count: Int, severity: Option[Severity], ruleName: Option[String])

/** HEL-517: `/api/alert-inbox`, always for the signed-in user. Times and cursors go back to the caller as the exact
 *  strings the server sent (microseconds). */
final class AlertInboxService(repo: AlertInboxRepository)(implicit ec: ExecutionContext) {

  import AlertInboxService._

  def status(user: AuthenticatedUser, since: Option[String]): Future[Either[ServiceError, AlertInboxStatus]] =
    since match {
      case None      => repo.status(user.id, None).map(Right(_))
      case Some(raw) => withInstant("since", raw)(at => repo.status(user.id, Some(at)).map(Right(_)))
    }

  def list(user: AuthenticatedUser, before: Option[String]): Future[Either[ServiceError, AlertInboxPage]] =
    before.map(parseCursor) match {
      case Some(None) => Future.successful(Left(ServiceError.BadRequest("before is not a cursor this list returned")))
      case cursor     =>
        repo.list(user.id, cursor.flatten, PageSize + 1).map { rows =>
          val items = rows.take(PageSize)
          val next  = Option.when(rows.size > PageSize)(items.last).map(i => s"${i.deliveredAt}_${i.eventId}")
          Right(AlertInboxPage(items, next))
        }
    }

  def announce(user: AuthenticatedUser, since: String): Future[Either[ServiceError, AlertInboxClaim]] =
    withInstant("since", since)(at => repo.announce(user.id, at).map(claimed => Right(claimOf(claimed))))

  def readAll(user: AuthenticatedUser, upTo: String): Future[Either[ServiceError, AlertInboxStatus]] =
    withInstant("upTo", upTo)(at => repo.readAll(user.id, at).map(Right(_)))

  def markRead(user: AuthenticatedUser, eventId: String): Future[Either[ServiceError, AlertInboxStatus]] =
    change(user, eventId)(repo.markRead)

  def dismiss(user: AuthenticatedUser, eventId: String): Future[Either[ServiceError, AlertInboxStatus]] =
    change(user, eventId)(repo.dismiss)

  /** Another user's id and an unknown one answer alike. */
  private def change(user: AuthenticatedUser, eventId: String)(
      write: (UserId, String) => Future[Boolean]
  ): Future[Either[ServiceError, AlertInboxStatus]] =
    // PostgreSQL text cannot hold U+0000, so such an id names nothing.
    (if (eventId.indexOf(0) >= 0) Future.successful(false) else write(user.id, eventId)).flatMap {
      case false => Future.successful(Left(ServiceError.NotFound("Alert not found")))
      case true  => repo.status(user.id, None).map(Right(_))
    }

  private def withInstant[A](field: String, raw: String)(
      run: Instant => Future[Either[ServiceError, A]]
  ): Future[Either[ServiceError, A]] =
    parseInstant(raw) match {
      case None     => Future.successful(Left(ServiceError.BadRequest(s"$field must be an ISO-8601 instant")))
      case Some(at) => run(at)
    }
}

object AlertInboxService {

  val PageSize: Int = 50

  private val Latest = Instant.parse("9999-01-01T00:00:00Z")

  /** Bounded, so a far year is refused here and not by the database. */
  private def parseInstant(raw: String): Option[Instant] =
    Try(Instant.parse(raw)).toOption.filter(at => at.isAfter(Instant.EPOCH) && at.isBefore(Latest))

  /** `<deliveredAt>_<eventId>`. An instant holds no `_`, so the first one splits. */
  private def parseCursor(raw: String): Option[(Instant, String)] =
    raw.split("_", 2) match {
      case Array(at, id) if id.nonEmpty && id.indexOf(0) < 0 => parseInstant(at).map(_ -> id)
      case _                                                 => None
    }

  private def rank(severity: Severity): Int = severity match {
    case Severity.Info     => 0
    case Severity.Warning  => 1
    case Severity.Critical => 2
  }

  private def claimOf(claimed: Vector[AlertAnnouncement]): AlertInboxClaim =
    AlertInboxClaim(
      count    = claimed.size,
      severity = claimed.map(_.severity).maxByOption(rank),
      ruleName = claimed match {
        case Vector(only) => Some(only.ruleName)
        case _            => None
      }
    )
}
