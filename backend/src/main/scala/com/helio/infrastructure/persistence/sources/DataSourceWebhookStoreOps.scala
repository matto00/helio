package com.helio.infrastructure.persistence.sources

import com.helio.api.protocols.sources.WebhookConfigCodec
import com.helio.domain.model.{DataSourceId, RowKey, StoredDelivery, StoredShape, StoredWebhookRows, UserId}
import slick.jdbc.GetResult
import slick.jdbc.PostgresProfile.api._

import java.sql.Timestamp
import scala.concurrent.Future
import scala.util.control.NoStackTrace

/** HEL-606 design D3, HEL-609 D5: the mode, the decided paths, the row key and the skip setting a delivery was (or is about to be) parsed
 *  and written with. */
final case class WebhookPlan(incremental: Boolean, structPaths: Set[String], mapPaths: Set[String], rowKey: Option[RowKey] = None,
                             skipRepeats: Boolean = false) {
  /** `replace` reads no paths and has no settings, so only a change of mode makes its parse stale. */
  def sameParseAs(other: WebhookPlan): Boolean = if (incremental) this == other else !other.incremental
}

sealed trait WebhookStoreResult
object WebhookStoreResult {
  /** `payload`: a payload row was stored (not so for an empty delivery, nor for one that added nothing new). */
  final case class Stored(payload: Boolean) extends WebhookStoreResult
  /** The delivery's credential (its token, or the signing secret that verified it) is no longer the source's, or the source is gone. */
  case object TokenGone extends WebhookStoreResult
  /** The mode, the paths or the settings changed since the parse: parse again. */
  case object Changed extends WebhookStoreResult
  final case class Refused(message: String) extends WebhookStoreResult

  /** Rolls the write transaction back with its answer. */
  private[sources] final case class Undo(result: WebhookStoreResult) extends RuntimeException with NoStackTrace
}

/** HEL-604, HEL-606: the stored deliveries of a webhook source: the write (replace, or append) and the reads. */
private[sources] trait DataSourceWebhookStoreOps { self: DataSourceRepository =>

  import DataSourceRepository._
  import DataSourceRowAppendOps.NewPayload
  import WebhookStoreResult._

  private implicit val planResult: GetResult[WebhookPlan] = GetResult { r =>
    val config = WebhookConfigCodec.decode(r.nextString())
    val shape  = r.nextStringOption().map(WebhookShapeCodec.decode).getOrElse(StoredShape())
    WebhookPlan(config.incremental, shape.structPaths, shape.mapPaths, config.rowKey, config.skipRepeatedDeliveries)
  }

  private def planOf(id: DataSourceId): DBIO[Option[WebhookPlan]] =
    sql"""SELECT ds.config::text, s.shape::text
          FROM data_sources ds LEFT JOIN source_row_state s ON s.data_source_id = ds.id
          WHERE ds.id = ${id.value}""".as[WebhookPlan].headOption

  /** The unlocked read a delivery parses with; `None` once the source is gone. */
  def webhookPlan(owner: UserId, id: DataSourceId): Future[Option[WebhookPlan]] =
    ctx.withUserContext(owner.value)(planOf(id))

  /** Stores a delivery parsed under `parsedWith` in ONE transaction under the owner's RLS context, the source row locked: the mode and the
   *  settings in force are the ones stored now, and `credential` must still be the source's (checked first, on every try). Anything but
   *  `Stored` leaves nothing changed, the credential's `last_used_at` and result and a remembered delivery id included. */
  def storeWebhookDelivery(owner: UserId, id: DataSourceId, credential: WebhookCredential, delivery: WebhookDelivery, parsedWith: WebhookPlan)
      : Future[WebhookStoreResult] = {
    val at = Timestamp.from(delivery.receivedAt)
    def undo(r: WebhookStoreResult): DBIO[Nothing] = DBIO.failed(Undo(r))
    val action = for {
      _      <- lockSource(id)
      used   <- credential.claim(id.value, at)
      _      <- if (used == 1) DBIO.successful(()) else undo(TokenGone)
      plan   <- planOf(id)
      _      <- if (plan.exists(parsedWith.sameParseAs)) DBIO.successful(()) else undo(Changed)
      stored <- if (!parsedWith.incremental) replaceRows(id, delivery).map(_ => true)
                else if (delivery.rowCount == 0) DBIO.successful(false)
                else append(id, delivery, parsedWith)
    } yield Stored(stored): WebhookStoreResult
    ctx.withUserContext(owner.value)(action.transactionally).recover { case Undo(result) => result }
  }

  private def append(id: DataSourceId, delivery: WebhookDelivery, plan: WebhookPlan): DBIO[Boolean] = {
    val facts = delivery.incremental.getOrElse(throw new IllegalStateException("an incremental delivery carries its facts"))
    val batch = AppendBatch(delivery.id, delivery.rows, delivery.rowCount, delivery.byteCount, delivery.schema, delivery.receivedAt, facts)
    val identity =
      if (!plan.skipRepeats) BatchIdentity.Unchecked
      else delivery.deliveryIdHash.fold[BatchIdentity](BatchIdentity.Missing)(BatchIdentity.Known(_))
    appendRows(id, batch, AppendPolicy(plan.rowKey.map(_.keep), identity)).flatMap {
      case AppendOutcome.Stored           => DBIO.successful(true)
      case AppendOutcome.NothingNew       => DBIO.successful(false)
      case AppendOutcome.Refused(message) => DBIO.failed(Undo(Refused(message)))
    }
  }

  /** `replace`: one payload, its own columns, no state. */
  private def replaceRows(id: DataSourceId, delivery: WebhookDelivery): DBIO[Int] = for {
    seq <- nextSeq(id)
    _   <- sqlu"DELETE FROM webhook_payloads WHERE data_source_id = ${id.value}"
    _   <- sqlu"DELETE FROM source_row_state WHERE data_source_id = ${id.value}"
    _   <- insertPayload(id, seq, NewPayload(delivery.id, delivery.receivedAt, delivery.rows, delivery.rowCount, delivery.byteCount, None))
    n   <- writeColumns(id, delivery.schema, delivery.receivedAt)
  } yield n

  private implicit val deliveryRow: GetResult[(StoredDelivery, Option[String], Option[Long], Option[Boolean])] = GetResult(r =>
    (StoredDelivery(r.nextString(), r.nextInt(), r.nextInt(), r.nextLongOption()), r.nextStringOption(), r.nextLongOption(), r.nextBooleanOption()))

  /** The stored deliveries of a source, oldest first, with its state, read by ONE statement so a concurrent replace or trim is seen whole or
   *  not at all; the state is carried on the first row only. `newest` reads only the latest deliveries that hold that many rows. Privileged
   *  callsite: the engine reads rows for an already authorized preview or run, whose caller need not be the owner. */
  def readStoredWebhookRows(id: DataSourceId, newest: Option[Int] = None): Future[StoredWebhookRows] = {
    val wanted = newest.fold(Long.MaxValue)(_.toLong)
    ctx.withSystemContext(
      sql"""SELECT p.rows, p.skipped_rows, p.byte_count, p.heap_bytes,
                   CASE WHEN row_number() OVER w = 1 THEN s.shape::text END,
                   CASE WHEN row_number() OVER w = 1 THEN s.dropped_rows END,
                   CASE WHEN row_number() OVER w = 1 THEN coalesce(ds.config::jsonb ->> 'syncMode' = 'incremental', false) END
            FROM (SELECT *, SUM(row_count - skipped_rows) OVER (ORDER BY seq DESC) - (row_count - skipped_rows) AS newer
                  FROM webhook_payloads WHERE data_source_id = ${id.value}) p
            JOIN data_sources ds ON ds.id = p.data_source_id
            LEFT JOIN source_row_state s ON s.data_source_id = p.data_source_id
            WHERE p.newer < $wanted
            WINDOW w AS (ORDER BY p.seq)
            ORDER BY p.seq""".as[(StoredDelivery, Option[String], Option[Long], Option[Boolean])]
    ).map { rows =>
      val first = rows.headOption
      StoredWebhookRows(
        deliveries  = rows.map(_._1),
        shape       = first.flatMap(_._2).map(WebhookShapeCodec.decode),
        droppedRows = first.flatMap(_._3).getOrElse(0L),
        incremental = first.flatMap(_._4).contains(true),
        rowCap      = storedRowsCap.maxRows
      )
    }
  }

  /** The stored texts only, oldest first. */
  def readWebhookRows(id: DataSourceId): Future[Vector[String]] = readStoredWebhookRows(id).map(_.deliveries.map(_.rows))
}
