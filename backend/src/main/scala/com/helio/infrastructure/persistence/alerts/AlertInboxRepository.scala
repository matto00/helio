package com.helio.infrastructure.persistence.alerts

import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import slick.jdbc.{GetResult, PositionedResult}
import slick.jdbc.PostgresProfile.api._
import spray.json.JsValue

import java.time.Instant
import scala.concurrent.{ExecutionContext, Future}

/** The caller's unread entries: how many, how many of those are new to them since `since`, and the database's time to ask
 *  from next (`asOf`, 5 s back so an entry whose transaction is still open is not skipped). */
final case class AlertInboxStatus(unread: Int, unannounced: Int, asOf: Instant)

final case class AlertInboxOutput(id: String, name: String, pipelineId: String)

final case class AlertInboxItem(
    eventId: String,
    ruleName: String,
    severity: Severity,
    state: AlertEventState,
    value: JsValue,
    firedAt: Instant,
    deliveredAt: Instant,
    read: Boolean,
    output: Option[AlertInboxOutput]
)

/** One alert handed to the caller by `announce`. */
final case class AlertAnnouncement(ruleName: String, severity: Severity)

/** HEL-517: the in-app inbox (`alert_inbox_entries`, V181). Every method runs as the user, so row-level security applies,
 *  and names the owner in its WHERE as well. */
class AlertInboxRepository(ctx: DbContext)(implicit ec: ExecutionContext) {

  import AlertInboxRepository._

  def status(user: UserId, since: Option[Instant]): Future[AlertInboxStatus] =
    ctx.withUserContext(user.value)(statusAction(user, since))

  private def statusAction(user: UserId, since: Option[Instant]): DBIO[AlertInboxStatus] =
    statusQuery(user.value, since.map(_.toString)).as[AlertInboxStatus](statusResult).head

  /** Newest delivered first, `limit` rows from after `before`. */
  def list(user: UserId, before: Option[(Instant, String)], limit: Int): Future[Vector[AlertInboxItem]] = {
    val beforeAt = before.map(_._1.toString)
    val beforeId = before.map(_._2)
    ctx.withUserContext(user.value)(
      sql"""SELECT e.alert_event_id, r.name, ev.severity,
                   CASE WHEN ev.state = 'snoozed' AND ev.snoozed_until < now() THEN 'firing' ELSE ev.state END,
                   ev.value::text, ev.first_fired_at, e.delivered_at, e.read_at IS NOT NULL, o.id, o.name, o.pipeline_id
            FROM alert_inbox_entries e
            JOIN alert_events ev ON ev.id = e.alert_event_id
            JOIN alert_rules r ON r.id = ev.alert_rule_id
            LEFT JOIN outputs o ON o.id = ev.target_output_id
            WHERE e.owner_id = ${user.value}::uuid AND e.dismissed_at IS NULL
              AND ($beforeAt::timestamptz IS NULL OR (e.delivered_at, e.alert_event_id) < ($beforeAt::timestamptz, $beforeId::text))
            ORDER BY e.delivered_at DESC, e.alert_event_id DESC
            LIMIT $limit""".as[AlertInboxItem](itemResult)
    )
  }

  /** Claims every unread, unannounced entry delivered since `since`: each is handed to one caller only. A second caller
   *  waits for the row lock, re-reads the WHERE and gets nothing. Rows are locked in id order, as `readAll` does. */
  def announce(user: UserId, since: Instant): Future[Vector[AlertAnnouncement]] = {
    val from = since.toString
    ctx.withUserContext(user.value)(
      sql"""WITH picked AS (
              SELECT alert_event_id FROM alert_inbox_entries
              WHERE owner_id = ${user.value}::uuid AND read_at IS NULL AND dismissed_at IS NULL AND announced_at IS NULL
                AND delivered_at >= $from::timestamptz
              ORDER BY alert_event_id FOR UPDATE
            ), claimed AS (
              UPDATE alert_inbox_entries e SET announced_at = now() FROM picked
              WHERE e.alert_event_id = picked.alert_event_id RETURNING e.alert_event_id
            )
            SELECT r.name, ev.severity FROM claimed
            JOIN alert_events ev ON ev.id = claimed.alert_event_id
            JOIN alert_rules r ON r.id = ev.alert_rule_id""".as[AlertAnnouncement](announcementResult)
    )
  }

  /** False when the caller has no such entry. */
  def markRead(user: UserId, eventId: String): Future[Boolean] =
    ctx.withUserContext(user.value)(
      sqlu"""UPDATE alert_inbox_entries SET read_at = COALESCE(read_at, now())
             WHERE owner_id = ${user.value}::uuid AND alert_event_id = $eventId"""
    ).map(_ > 0)

  /** Dismissed is also read. False when the caller has no such entry. */
  def dismiss(user: UserId, eventId: String): Future[Boolean] =
    ctx.withUserContext(user.value)(
      sqlu"""UPDATE alert_inbox_entries SET dismissed_at = COALESCE(dismissed_at, now()), read_at = COALESCE(read_at, now())
             WHERE owner_id = ${user.value}::uuid AND alert_event_id = $eventId"""
    ).map(_ > 0)

  /** Marks the entries delivered up to `upTo` (the newest the caller saw) and answers the status after it. */
  def readAll(user: UserId, upTo: Instant): Future[AlertInboxStatus] = {
    val to = upTo.toString
    ctx.withUserContext(user.value)(
      sqlu"""WITH picked AS (
               SELECT alert_event_id FROM alert_inbox_entries
               WHERE owner_id = ${user.value}::uuid AND read_at IS NULL AND dismissed_at IS NULL
                 AND delivered_at <= $to::timestamptz
               ORDER BY alert_event_id FOR UPDATE
             )
             UPDATE alert_inbox_entries e SET read_at = now() FROM picked WHERE e.alert_event_id = picked.alert_event_id"""
        .andThen(statusAction(user, None))
    )
  }
}

object AlertInboxRepository {

  /** The unread count: one query, served by `idx_alert_inbox_entries_unread`. */
  private[helio] def statusQuery(userId: String, since: Option[String]) =
    sql"""SELECT count(*), count(*) FILTER (WHERE announced_at IS NULL AND delivered_at >= $since::timestamptz),
                 now() - interval '5 seconds'
          FROM alert_inbox_entries
          WHERE owner_id = $userId::uuid AND read_at IS NULL AND dismissed_at IS NULL"""

  private val statusResult: GetResult[AlertInboxStatus] =
    GetResult(r => AlertInboxStatus(r.nextInt(), r.nextInt(), r.nextTimestamp().toInstant))

  private def severity(r: PositionedResult): Severity =
    Severity.fromString(r.nextString()).fold(err => throw new IllegalStateException(err), identity)

  private val itemResult: GetResult[AlertInboxItem] = GetResult { r =>
    AlertInboxItem(
      eventId     = r.nextString(),
      ruleName    = r.nextString(),
      severity    = severity(r),
      state       = AlertEventState.fromString(r.nextString()).fold(err => throw new IllegalStateException(err), identity),
      value       = StoredJson.parse(r.nextString()),
      firedAt     = r.nextTimestamp().toInstant,
      deliveredAt = r.nextTimestamp().toInstant,
      read        = r.nextBoolean(),
      output      = (r.nextStringOption(), r.nextStringOption(), r.nextStringOption()) match {
        case (Some(id), Some(name), Some(pipelineId)) => Some(AlertInboxOutput(id, name, pipelineId))
        case _                                        => None
      }
    )
  }

  private val announcementResult: GetResult[AlertAnnouncement] =
    GetResult(r => AlertAnnouncement(r.nextString(), severity(r)))
}
