package com.helio.infrastructure.persistence.sources

import com.helio.domain.engine.{ColumnMerge, RowKeyDecision, RowKeyHash, SchemaField, StoredRowsCut}
import com.helio.domain.model.{DataSourceId, RowKey, StoredShape}
import slick.jdbc.{GetResult, SetParameter}
import slick.jdbc.PostgresProfile.api._

import java.nio.charset.StandardCharsets.UTF_8
import java.sql.{Timestamp, Types}
import java.time.Instant
import java.util.UUID
import scala.collection.immutable.BitSet

/** HEL-609 D13: rows to add to a source that keeps the rows of several batches, already parsed. `id` becomes the stored payload's id. */
final case class AppendBatch(id: UUID, rows: String, rowCount: Int, byteCount: Int, schema: Option[Vector[SchemaField]], receivedAt: Instant,
                             facts: IncrementalFacts, runArmed: Boolean = false)

/** Whether this batch was received before: not asked, unanswerable (no id came with it), or the id's hash. */
sealed trait BatchIdentity
object BatchIdentity {
  case object Unchecked extends BatchIdentity
  case object Missing extends BatchIdentity
  final case class Known(hash: Array[Byte]) extends BatchIdentity
}

/** `key` is set when the rows carry keys (`facts.rowKeys`). */
final case class AppendPolicy(key: Option[RowKey] = None, identity: BatchIdentity = BatchIdentity.Unchecked)

sealed trait AppendOutcome
object AppendOutcome {
  /** A payload was stored. */
  case object Stored extends AppendOutcome
  /** Its id or every one of its keys was already known: counted, nothing else changed. */
  case object NothingNew extends AppendOutcome
  /** The columns would pass a limit; the caller rolls the transaction back. */
  final case class Refused(message: String) extends AppendOutcome
}

/** What one batch adds to the counters of `source_row_state`. */
private[sources] final case class RowCounts(leftOut: Long = 0, replaced: Long = 0, withoutKey: Long = 0, repeated: Long = 0,
                                            withoutId: Long = 0, unchangedAt: Option[Instant] = None) {
  def isEmpty: Boolean = this == RowCounts()
}

/** HEL-606, HEL-609: the append. Every call is made inside the caller's transaction WITH THE SOURCE ROW LOCKED. */
private[sources] trait DataSourceRowAppendOps { self: DataSourceRepository =>

  import DataSourceRepository._
  import DataSourceRowAppendOps._

  /** D5: claim the id, decide by key, merge the columns, insert, take replaced rows out, trim, count. `takeOutNewest` (HEL-2279 D6,
   *  only without a row key) takes that many of the newest stored rows out, after the columns were merged with theirs. */
  private[sources] def appendRows(id: DataSourceId, batch: AppendBatch, policy: AppendPolicy, takeOutNewest: Int = 0): DBIO[AppendOutcome] = {
    val unchanged = Some(batch.receivedAt)
    val claimed: DBIO[Option[RowCounts]] = policy.identity match { // None: a repeat
      case BatchIdentity.Unchecked   => DBIO.successful(Some(RowCounts()))
      case BatchIdentity.Missing     => DBIO.successful(Some(RowCounts(withoutId = 1)))
      case BatchIdentity.Known(hash) => claimId(id, hash).map(fresh => Option.when(fresh)(RowCounts()))
    }
    claimed.flatMap {
      case None => addCounts(id, RowCounts(repeated = 1, unchangedAt = unchanged)).map(_ => AppendOutcome.NothingNew)
      // The state is read once, under the lock, so what is decided follows every earlier write.
      case Some(counts) => shapeOf(id).flatMap { read =>
        val held = read.copy(keyColumnsWithValue = read.keyColumnsWithValue ++ batch.facts.keyColumnsWithValue)
        policy.key match {
          case None if takeOutNewest <= 0 => store(id, batch, held, Vector.empty, None, counts)
          case None =>
            storedKeys(id).flatMap { stored =>
              val leaving = RowKeyDecision.Decision(BitSet.fromSpecific(0 until batch.rowCount), newestRows(stored, takeOutNewest), 0, 0, 0)
              store(id, batch, held, stored, Some(leaving), counts)
            }
          case Some(key) =>
            val keys = batch.facts.rowKeys.getOrElse(throw new IllegalStateException("a keyed batch carries its key hashes"))
            // HEL-2320: nothing is replaced or left out until every key column has had a value, whichever row the key keeps.
            val unseen = !key.columns.forall(held.keyColumnsWithValue.contains)
            val found  = if (unseen) DBIO.successful(Vector.empty[StoredPayloadKeys]) else storedKeys(id)
            found.flatMap { stored =>
              val decision =
                if (unseen) RowKeyDecision.keepAll(keys)
                else RowKeyDecision(stored.map(p => RowKeyDecision.Stored(p.seq, p.rowCount, p.skippedRows, p.keys)), keys, key.keep)
              val decided = counts.copy(leftOut = decision.leftOut.toLong, replaced = decision.replaced.toLong,
                withoutKey = decision.withoutKey.toLong)
              if (decision.incoming.isEmpty) addCounts(id, decided.copy(unchangedAt = unchanged)).map(_ => AppendOutcome.NothingNew)
              else store(id, batch, held, stored, Some(decision), decided)
            }
        }
      }
    }
  }

  /** Records the id's hash unless it is held already (`false`), keeping the newest [[RememberedIds]] of the source. */
  private def claimId(id: DataSourceId, hash: Array[Byte]): DBIO[Boolean] =
    sqlu"""INSERT INTO source_delivery_ids (data_source_id, id_hash, n)
           SELECT ${id.value}, $hash, COALESCE(MAX(n), 0) + 1 FROM source_delivery_ids WHERE data_source_id = ${id.value}
           ON CONFLICT (data_source_id, id_hash) DO NOTHING""".flatMap {
      case 0 => DBIO.successful(false)
      case _ =>
        sqlu"""DELETE FROM source_delivery_ids WHERE data_source_id = ${id.value}
               AND n <= (SELECT MAX(n) FROM source_delivery_ids WHERE data_source_id = ${id.value}) - $RememberedIds""".map(_ => true)
    }

  /** The stored key hashes of every payload, by ONE statement. */
  private def storedKeys(id: DataSourceId): DBIO[Vector[StoredPayloadKeys]] = {
    implicit val read: GetResult[StoredPayloadKeys] =
      GetResult(r => StoredPayloadKeys(r.nextLong(), r.nextInt(), r.nextInt(), r.nextInt(), r.nextBytesOption()))
    sql"""SELECT seq, row_count, skipped_rows, byte_count, row_keys FROM webhook_payloads
          WHERE data_source_id = ${id.value} ORDER BY seq""".as[StoredPayloadKeys]
  }

  /** Merge the columns, insert after the stored batches, take replaced rows out, drop the oldest past the cap. All the batch's columns are
   *  merged, left-out rows included: the list only grows, and it was inferred before the lock. */
  private def store(id: DataSourceId, batch: AppendBatch, held: StoredShape, stored: Vector[StoredPayloadKeys],
                    decision: Option[RowKeyDecision.Decision], counts: RowCounts): DBIO[AppendOutcome] = {
    val facts    = batch.facts
    val incoming = ColumnMerge.Columns(batch.schema.getOrElse(Vector.empty), facts.untyped)
    for {
      holds   <- sql"SELECT EXISTS (SELECT 1 FROM webhook_payloads WHERE data_source_id = ${id.value})".as[Boolean].head
      columns <- table.filter(_.id === id.value).map(_.inferredSchema).result.head
      // With nothing stored there is nothing to merge with: this batch's columns and paths replace the old ones.
      merged   = if (holds) ColumnMerge.merge(ColumnMerge.Columns(columns, held.untyped), incoming) else incoming
      before   = if (holds) held else StoredShape()
      // The key columns that have had a value stay so, also with nothing stored.
      shape    = StoredShape(before.structPaths ++ facts.structPaths, before.mapPaths ++ facts.mapPaths, merged.untyped,
                   held.keyColumnsWithValue)
      outcome <- ColumnMerge.violation(merged.fields, shape).fold[DBIO[AppendOutcome]](
                   for {
                     seq     <- nextSeq(id)
                     _       <- insertPayload(id, seq, keptOf(batch, decision))
                     _       <- takeOut(id, stored, decision.fold(Vector.empty[(Long, BitSet)])(_.removed))
                     dropped <- trim(id)
                     _       <- writeState(id, shape, dropped, batch.receivedAt)
                     _       <- if (counts.isEmpty) DBIO.successful(0) else addCounts(id, counts)
                     _       <- writeColumns(id, Some(merged.fields), batch.receivedAt)
                   } yield AppendOutcome.Stored
                 )(reason => DBIO.successful(AppendOutcome.Refused(reason)))
    } yield outcome
  }

  /** The row of the payload to insert: the batch, its left-out rows cut from the text and the hashes. */
  private def keptOf(batch: AppendBatch, decision: Option[RowKeyDecision.Decision]): NewPayload = {
    val whole = NewPayload(batch.id, batch.receivedAt, batch.rows, batch.rowCount, batch.byteCount, Some(batch.facts.heapBytes),
      decision.flatMap(_ => batch.facts.rowKeys), batch.runArmed)
    decision.filter(_.incoming.size < batch.rowCount).fold(whole) { d =>
      val text = StoredRowsCut(batch.rows, d.incoming.contains)
      whole.copy(rows = text, rowCount = d.incoming.size, byteCount = utf8Length(text),
        heapBytes = StoredRowsCut.price(batch.rows, whole.heapBytes, text),
        keys = whole.keys.map(StoredRowsCut.keys(_, batch.rowCount, d.incoming.contains)))
    }
  }

  private[sources] def nextSeq(id: DataSourceId): DBIO[Long] =
    sql"SELECT COALESCE(MAX(seq), 0) + 1 FROM webhook_payloads WHERE data_source_id = ${id.value}".as[Long].head

  private[sources] def insertPayload(id: DataSourceId, seq: Long, p: NewPayload): DBIO[Int] = {
    val at = Timestamp.from(p.receivedAt)
    sqlu"""INSERT INTO webhook_payloads (id, data_source_id, seq, received_at, row_count, byte_count, rows, heap_bytes, row_keys, run_armed)
           VALUES (${p.id.toString}::uuid, ${id.value}, $seq, $at, ${p.rowCount}, ${p.byteCount}, ${p.rows}, ${p.heapBytes}, ${p.keys}, ${p.runArmed})"""
  }

  private[sources] def writeColumns(id: DataSourceId, fields: Option[Vector[SchemaField]], receivedAt: Instant): DBIO[Int] = {
    val source = table.filter(_.id === id.value)
    fields.fold(source.map(_.updatedAt).update(receivedAt))(f => source.map(r => (r.inferredSchema, r.updatedAt)).update((f, receivedAt)))
  }

  /** D6: the replaced rows go from their payloads. An emptied payload is deleted; another is rewritten without them and without the rows the
   *  cap had skipped, in batches of at most [[RewriteBatchBytes]] of text, each batch ONE statement. */
  private def takeOut(id: DataSourceId, stored: Vector[StoredPayloadKeys], removed: Vector[(Long, BitSet)]): DBIO[Unit] = {
    val bySeq              = stored.iterator.map(p => p.seq -> p).toMap
    val (emptied, partial) = removed.partition { case (seq, gone) => bySeq(seq).rowCount - bySeq(seq).skippedRows == gone.size }
    val deleted: DBIO[Unit] =
      if (emptied.isEmpty) DBIO.successful(())
      else
        sqlu"""DELETE FROM webhook_payloads WHERE data_source_id = ${id.value} AND seq IN (#${emptied.map(_._1).mkString(",")})""".map(_ => ())
    val gone = partial.toMap
    batchesOf(partial.map { case (seq, _) => bySeq(seq) }).foldLeft(deleted)((done, batch) => done.andThen(rewrite(id, batch, gone)))
  }

  private def rewrite(id: DataSourceId, batch: Vector[StoredPayloadKeys], gone: Map[Long, BitSet]): DBIO[Unit] = {
    implicit val read: GetResult[(Long, String, Option[Long])] = GetResult(r => (r.nextLong(), r.nextString(), r.nextLongOption()))
    val meta = batch.iterator.map(p => p.seq -> p).toMap
    sql"""SELECT seq, rows, heap_bytes FROM webhook_payloads
          WHERE data_source_id = ${id.value} AND seq IN (#${batch.map(_.seq).mkString(",")})""".as[(Long, String, Option[Long])]
      .flatMap { texts =>
        val rewritten = texts.map { case (seq, text, heap) =>
          val payload                   = meta(seq)
          def stays(row: Int): Boolean  = row >= payload.skippedRows && !gone(seq).contains(row)
          val kept                      = StoredRowsCut(text, stays)
          val keys                      = payload.keys.map(StoredRowsCut.keys(_, payload.rowCount, stays))
          Rewritten(seq, kept, keys, (payload.skippedRows until payload.rowCount).count(stays), utf8Length(kept),
            StoredRowsCut.price(text, heap, kept))
        }
        writeRewritten(id, rewritten)
      }
  }

  private def writeRewritten(id: DataSourceId, payloads: Vector[Rewritten]): DBIO[Unit] =
    SimpleDBIO[Unit] { context =>
      val values = Vector.fill(payloads.size)("(?::bigint, ?::text, ?::bytea, ?::int, ?::int, ?::bigint)").mkString(",")
      val statement = context.connection.prepareStatement(
        s"""UPDATE webhook_payloads p SET rows = v.rows, row_keys = v.row_keys, row_count = v.row_count, byte_count = v.byte_count,
              heap_bytes = v.heap_bytes, skipped_rows = 0
            FROM (VALUES $values) AS v(seq, rows, row_keys, row_count, byte_count, heap_bytes)
            WHERE p.data_source_id = ? AND p.seq = v.seq""")
      try {
        var at = 1
        def next(): Int = { at += 1; at - 1 }
        payloads.foreach { p =>
          statement.setLong(next(), p.seq)
          statement.setString(next(), p.rows)
          statement.setBytes(next(), p.keys.orNull)
          statement.setInt(next(), p.rowCount)
          statement.setInt(next(), p.byteCount)
          p.heapBytes match {
            case Some(h) => statement.setLong(next(), h)
            case None    => statement.setNull(next(), Types.BIGINT)
          }
        }
        statement.setString(at, id.value)
        statement.executeUpdate()
        ()
      } finally statement.close()
    }

  private[sources] def shapeOf(id: DataSourceId): DBIO[StoredShape] =
    sql"SELECT shape::text FROM source_row_state WHERE data_source_id = ${id.value}".as[String].headOption
      .map(_.map(WebhookShapeCodec.decode).getOrElse(StoredShape()))

  private def writeState(id: DataSourceId, shape: StoredShape, dropped: Long, receivedAt: Instant): DBIO[Int] = {
    val json = WebhookShapeCodec.encode(shape)
    val at   = Option.when(dropped > 0)(Timestamp.from(receivedAt))
    sqlu"""INSERT INTO source_row_state (data_source_id, shape, dropped_rows, last_dropped_at) VALUES (${id.value}, $json::jsonb, $dropped, $at)
           ON CONFLICT (data_source_id) DO UPDATE SET shape = EXCLUDED.shape, dropped_rows = source_row_state.dropped_rows + EXCLUDED.dropped_rows,
             last_dropped_at = COALESCE(EXCLUDED.last_dropped_at, source_row_state.last_dropped_at)"""
  }

  private def addCounts(id: DataSourceId, c: RowCounts): DBIO[Int] = {
    val shape = WebhookShapeCodec.encode(StoredShape())
    val at    = c.unchangedAt.map(Timestamp.from)
    sqlu"""INSERT INTO source_row_state (data_source_id, shape, left_out_rows, replaced_rows, rows_without_key, repeated_deliveries,
             deliveries_without_id, last_unchanged_at)
           VALUES (${id.value}, $shape::jsonb, ${c.leftOut}, ${c.replaced}, ${c.withoutKey}, ${c.repeated}, ${c.withoutId}, $at)
           ON CONFLICT (data_source_id) DO UPDATE SET
             left_out_rows = source_row_state.left_out_rows + EXCLUDED.left_out_rows,
             replaced_rows = source_row_state.replaced_rows + EXCLUDED.replaced_rows,
             rows_without_key = source_row_state.rows_without_key + EXCLUDED.rows_without_key,
             repeated_deliveries = source_row_state.repeated_deliveries + EXCLUDED.repeated_deliveries,
             deliveries_without_id = source_row_state.deliveries_without_id + EXCLUDED.deliveries_without_id,
             last_unchanged_at = COALESCE(EXCLUDED.last_unchanged_at, source_row_state.last_unchanged_at)"""
  }

  /** HEL-606 design D5: the newest batch stays whole; an older one stays while bytes and heap fit; the one that crosses the row cap keeps its
   *  newest rows by raising `skipped_rows`; everything older goes. Reads no stored text. Answers how many rows went. */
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
        val room = cap.maxRows - (rowsIncl - live) // rows the boundary batch may keep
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
}

private[sources] object DataSourceRowAppendOps {

  /** D8: how many delivery ids a source remembers. */
  val RememberedIds: Long = 10000L

  /** D6: the most text one rewriting statement reads or writes, unless one payload alone is larger. */
  val RewriteBatchBytes: Long = 2L * 1024 * 1024

  private val RewriteBatchPayloads = 1000

  implicit val setBytes: SetParameter[Array[Byte]]                 = SetParameter((v, pp) => pp.setBytes(v))
  // Slick's own null for bytes is typed as a large object (`oid`), which a `bytea` column refuses.
  implicit val setBytesOption: SetParameter[Option[Array[Byte]]] =
    SetParameter((v, pp) => v.fold(pp.setNull(Types.BINARY))(pp.setBytes))

  final case class NewPayload(id: UUID, receivedAt: Instant, rows: String, rowCount: Int, byteCount: Int, heapBytes: Option[Long],
                              keys: Option[Array[Byte]] = None, runArmed: Boolean = false)

  final case class StoredPayloadKeys(seq: Long, rowCount: Int, skippedRows: Int, byteCount: Int, keys: Option[Array[Byte]])

  private final case class Rewritten(seq: Long, rows: String, keys: Option[Array[Byte]], rowCount: Int, byteCount: Int, heapBytes: Option[Long])

  def utf8Length(text: String): Int = text.getBytes(UTF_8).length

  /** The indexes, per payload, of the `count` newest rows that are still stored. `payloads` in `seq` order. */
  def newestRows(payloads: Vector[StoredPayloadKeys], count: Int): Vector[(Long, BitSet)] =
    payloads.reverseIterator.foldLeft((Vector.empty[(Long, BitSet)], count)) { case ((taken, left), p) =>
      val here = math.min(left, p.rowCount - p.skippedRows)
      if (here <= 0) (taken, left)
      else (taken :+ (p.seq -> BitSet.fromSpecific(p.rowCount - here until p.rowCount)), left - here)
    }._1

  /** Payloads in `seq` order, grouped by their stored size. */
  def batchesOf(payloads: Vector[StoredPayloadKeys]): Vector[Vector[StoredPayloadKeys]] = {
    val (done, open, _) = payloads.foldLeft((Vector.empty[Vector[StoredPayloadKeys]], Vector.empty[StoredPayloadKeys], 0L)) {
      case ((done, open, bytes), p) =>
        if (open.nonEmpty && (bytes + p.byteCount > RewriteBatchBytes || open.size >= RewriteBatchPayloads))
          (done :+ open, Vector(p), p.byteCount.toLong)
        else (done, open :+ p, bytes + p.byteCount)
    }
    if (open.isEmpty) done else done :+ open
  }
}
