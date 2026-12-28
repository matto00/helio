package com.helio.infrastructure.persistence.sources

import com.helio.domain.engine.{ColumnMerge, SchemaField}
import com.helio.domain.model.{DataSourceId, StoredDelivery, StoredShape, StoredWebhookRows, UserId}
import slick.jdbc.GetResult
import slick.jdbc.PostgresProfile.api._

import java.sql.Timestamp
import scala.concurrent.Future
import scala.util.control.NoStackTrace

/** HEL-606 design D3: the mode and the decided paths a delivery was (or is about to be) parsed with. */
final case class WebhookPlan(incremental: Boolean, structPaths: Set[String], mapPaths: Set[String]) {
  /** `replace` reads no paths, so only a change of mode makes its parse stale. */
  def sameParseAs(other: WebhookPlan): Boolean = if (incremental) this == other else !other.incremental
}

sealed trait WebhookStoreResult
object WebhookStoreResult {
  /** `payload`: a payload row was stored (not so for an empty delivery in `incremental` mode). */
  final case class Stored(payload: Boolean) extends WebhookStoreResult
  /** The delivery's credential (its token, or the signing secret that verified it) is no longer the source's, or the source is gone. */
  case object TokenGone extends WebhookStoreResult
  /** The mode or the paths changed since the parse: parse again. */
  case object Changed extends WebhookStoreResult
  final case class Refused(message: String) extends WebhookStoreResult

  /** Rolls the write transaction back with its answer. */
  private[sources] final case class Undo(result: WebhookStoreResult) extends RuntimeException with NoStackTrace
}

/** HEL-604, HEL-606: the stored deliveries of a webhook source: the write (replace, or append and trim) and the reads. */
private[sources] trait DataSourceWebhookStoreOps { self: DataSourceRepository =>

  import DataSourceRepository._
  import WebhookStoreResult._

  private implicit val planResult: GetResult[WebhookPlan] = GetResult { r =>
    val incremental = r.nextBoolean()
    val shape       = r.nextStringOption().map(WebhookShapeCodec.decode).getOrElse(StoredShape())
    WebhookPlan(incremental, shape.structPaths, shape.mapPaths)
  }

  private def planOf(id: DataSourceId): DBIO[Option[WebhookPlan]] =
    sql"""SELECT coalesce(ds.config::jsonb ->> 'syncMode' = 'incremental', false), s.shape::text
          FROM data_sources ds LEFT JOIN source_row_state s ON s.data_source_id = ds.id
          WHERE ds.id = ${id.value}""".as[WebhookPlan].headOption

  /** The unlocked read a delivery parses with; `None` once the source is gone. */
  def webhookPlan(owner: UserId, id: DataSourceId): Future[Option[WebhookPlan]] =
    ctx.withUserContext(owner.value)(planOf(id))

  /** Stores a delivery parsed under `parsedWith` in ONE transaction under the owner's RLS context, the source row locked: the mode in force is
   *  the one stored now, and `credential` must still be the source's (checked first, on every try). Anything but `Stored` leaves nothing
   *  changed, the credential's `last_used_at` and result included. */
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
                else appendRows(id, delivery).flatMap {
                  case Some(refusal) => undo(Refused(refusal))
                  case None          => DBIO.successful(true)
                }
    } yield Stored(stored): WebhookStoreResult
    ctx.withUserContext(owner.value)(action.transactionally).recover { case Undo(result) => result }
  }

  private def nextSeq(id: DataSourceId): DBIO[Long] =
    sql"SELECT COALESCE(MAX(seq), 0) + 1 FROM webhook_payloads WHERE data_source_id = ${id.value}".as[Long].head

  private def insertPayload(id: DataSourceId, seq: Long, delivery: WebhookDelivery, heapBytes: Option[Long]): DBIO[Int] = {
    val at = Timestamp.from(delivery.receivedAt)
    sqlu"""INSERT INTO webhook_payloads (id, data_source_id, seq, received_at, row_count, byte_count, rows, heap_bytes)
           VALUES (${delivery.id.toString}::uuid, ${id.value}, $seq, $at, ${delivery.rowCount}, ${delivery.byteCount}, ${delivery.rows}, $heapBytes)"""
  }

  private def writeColumns(id: DataSourceId, fields: Option[Vector[SchemaField]], delivery: WebhookDelivery): DBIO[Int] = {
    val source = table.filter(_.id === id.value)
    fields.fold(source.map(_.updatedAt).update(delivery.receivedAt))(f =>
      source.map(r => (r.inferredSchema, r.updatedAt)).update((f, delivery.receivedAt)))
  }

  /** `replace`: one payload, its own columns, no state. */
  private def replaceRows(id: DataSourceId, delivery: WebhookDelivery): DBIO[Int] = for {
    seq <- nextSeq(id)
    _   <- sqlu"DELETE FROM webhook_payloads WHERE data_source_id = ${id.value}"
    _   <- sqlu"DELETE FROM source_row_state WHERE data_source_id = ${id.value}"
    _   <- insertPayload(id, seq, delivery, None)
    n   <- writeColumns(id, delivery.schema, delivery)
  } yield n

  /** `incremental`: merge the columns, insert after the stored deliveries, drop the oldest past the cap. `Some` is a refusal. */
  private def appendRows(id: DataSourceId, delivery: WebhookDelivery): DBIO[Option[String]] = {
    val facts    = delivery.incremental.getOrElse(throw new IllegalStateException("an incremental delivery carries its facts"))
    val incoming = ColumnMerge.Columns(delivery.schema.getOrElse(Vector.empty), facts.untyped)
    for {
      holds   <- sql"SELECT EXISTS (SELECT 1 FROM webhook_payloads WHERE data_source_id = ${id.value})".as[Boolean].head
      columns <- table.filter(_.id === id.value).map(_.inferredSchema).result.head
      held    <- shapeOf(id)
      // With nothing stored there is nothing to merge with: this delivery's columns and paths replace the old ones.
      merged   = if (holds) ColumnMerge.merge(ColumnMerge.Columns(columns, held.untyped), incoming) else incoming
      before   = if (holds) held else StoredShape()
      shape    = StoredShape(before.structPaths ++ facts.structPaths, before.mapPaths ++ facts.mapPaths, merged.untyped)
      refusal  = ColumnMerge.violation(merged.fields, shape)
      _       <- refusal.fold[DBIO[Int]](
                   for {
                     seq     <- nextSeq(id)
                     _       <- insertPayload(id, seq, delivery, Some(facts.heapBytes))
                     dropped <- trim(id)
                     _       <- writeState(id, shape, dropped, delivery)
                     n       <- writeColumns(id, Some(merged.fields), delivery)
                   } yield n
                 )(_ => DBIO.successful(0))
    } yield refusal
  }

  private def shapeOf(id: DataSourceId): DBIO[StoredShape] =
    sql"SELECT shape::text FROM source_row_state WHERE data_source_id = ${id.value}".as[String].headOption
      .map(_.map(WebhookShapeCodec.decode).getOrElse(StoredShape()))

  private def writeState(id: DataSourceId, shape: StoredShape, dropped: Long, delivery: WebhookDelivery): DBIO[Int] = {
    val json = WebhookShapeCodec.encode(shape)
    val at   = Option.when(dropped > 0)(Timestamp.from(delivery.receivedAt))
    sqlu"""INSERT INTO source_row_state (data_source_id, shape, dropped_rows, last_dropped_at) VALUES (${id.value}, $json::jsonb, $dropped, $at)
           ON CONFLICT (data_source_id) DO UPDATE SET shape = EXCLUDED.shape, dropped_rows = source_row_state.dropped_rows + EXCLUDED.dropped_rows,
             last_dropped_at = COALESCE(EXCLUDED.last_dropped_at, source_row_state.last_dropped_at)"""
  }

  /** Design D5: the newest delivery stays whole; an older one stays while bytes and heap fit; the one that crosses the row cap keeps its newest
   *  rows by raising `skipped_rows`; everything older goes. Reads no stored text. Answers how many rows went. */
  private def trim(id: DataSourceId): DBIO[Long] = {
    val cap = storedRowsCap
    implicit val boundary: GetResult[(Long, Long, Long, Long, Long)] =
      GetResult(r => (r.nextLong(), r.nextLong(), r.nextLong(), r.nextLong(), r.nextLong()))
    sql"""SELECT seq, live, rows_incl, bytes_incl, heap_incl FROM (
            SELECT seq, (row_count - skipped_rows)::bigint AS live,
                   (SUM(row_count - skipped_rows) OVER w)::bigint AS rows_incl,
                   (SUM(byte_count) OVER w)::bigint AS bytes_incl,
                   (SUM(COALESCE(heap_bytes, byte_count::bigint * 128)) OVER w)::bigint AS heap_incl,
                   row_number() OVER w AS n
            FROM webhook_payloads WHERE data_source_id = ${id.value} WINDOW w AS (ORDER BY seq DESC)) t
          WHERE n > 1 AND (rows_incl > ${cap.maxRows.toLong} OR bytes_incl > ${cap.maxBytes} OR heap_incl > ${cap.maxHeapBytes})
          ORDER BY seq DESC LIMIT 1""".as[(Long, Long, Long, Long, Long)].headOption.flatMap {
      case None => DBIO.successful(0L)
      case Some((seq, live, rowsIncl, bytesIncl, heapIncl)) =>
        val room = cap.maxRows - (rowsIncl - live) // rows the boundary delivery may keep
        if (bytesIncl <= cap.maxBytes && heapIncl <= cap.maxHeapBytes && room > 0) {
          val skip = (live - room).toInt
          deleteBefore(id, seq).flatMap(deleted =>
            sqlu"UPDATE webhook_payloads SET skipped_rows = skipped_rows + $skip WHERE data_source_id = ${id.value} AND seq = $seq"
              .map(_ => deleted + skip))
        } else deleteBefore(id, seq + 1)
    }
  }

  private def deleteBefore(id: DataSourceId, seq: Long): DBIO[Long] =
    sql"""WITH gone AS (DELETE FROM webhook_payloads WHERE data_source_id = ${id.value} AND seq < $seq
                        RETURNING row_count - skipped_rows AS n)
          SELECT COALESCE(SUM(n), 0)::bigint FROM gone""".as[Long].head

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
