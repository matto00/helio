package com.helio.infrastructure.persistence.sources

import com.helio.api.protocols.sources.WebhookConfigCodec
import com.helio.domain.engine.SchemaField
import com.helio.domain.model.{AuthenticatedUser, DataSourceId, DataSourceKind, UserId}
import slick.jdbc.GetResult
import slick.jdbc.PostgresProfile.api._

import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import scala.collection.immutable.TreeSet
import scala.concurrent.Future

/** HEL-604: an admitted delivery's source, owner and credential. `config` is the source's stored config text. */
final case class WebhookAdmission(sourceId: DataSourceId, ownerId: UserId, credential: WebhookCredential, config: String)

/** HEL-604: one accepted delivery. `rows` is the compact JSON array of the selected row objects; `schema` is `None` for an empty one, which
 *  keeps the columns the source already has. `id` becomes the stored payload's id, which marks its auto-run arming. `deliveryIdHash`
 *  (HEL-609) is the hash of the id its sender gave it, when it gave a usable one. */
final case class WebhookDelivery(rows: String, rowCount: Int, byteCount: Int, schema: Option[Vector[SchemaField]], receivedAt: Instant,
                                 id: UUID = UUID.randomUUID(), incremental: Option[IncrementalFacts] = None,
                                 deliveryIdHash: Option[Array[Byte]] = None)

/** HEL-606: what parsing a delivery for an `incremental` source leaves besides the text and columns: the names that were only null, the paths
 *  it decides if they are new, and what a read of it claims. `rowKeys` (HEL-609) holds 16 bytes per row when the source has a row key, and
 *  `keyColumnsWithValue` (HEL-2320) the key columns a row held a value in. */
final case class IncrementalFacts(untyped: TreeSet[String], structPaths: TreeSet[String], mapPaths: TreeSet[String], heapBytes: Long,
                                  rowKeys: Option[Array[Byte]] = None, keyColumnsWithValue: TreeSet[String] = TreeSet.empty[String])

/** HEL-606: what a source holds now; `droppedRows` is since the last replacing delivery. `keyColumnsWithoutValue` (HEL-2320): the row
 *  key's columns that have never had a value, in the key's order; empty while the source holds no rows. */
final case class WebhookStoredSummary(rowCount: Long, byteCount: Long, droppedRows: Long, lastDroppedAt: Option[Instant],
                                      dedupe: WebhookDedupeCounts = WebhookDedupeCounts(),
                                      keyColumnsWithoutValue: Vector[String] = Vector.empty)

/** HEL-609 D11: what a row key and the skip setting left out, replaced or could not compare. */
final case class WebhookDedupeCounts(leftOutRows: Long = 0, replacedRows: Long = 0, rowsWithoutKey: Long = 0, repeatedDeliveries: Long = 0,
                                     deliveriesWithoutId: Long = 0, repeatsKnownSince: Option[Instant] = None,
                                     lastUnchangedAt: Option[Instant] = None)

/** HEL-604: a stored delivery whose auto-run arming never completed. */
final case class UnarmedWebhookDelivery(payloadId: UUID, sourceId: DataSourceId, ownerId: UserId)

final case class WebhookTokenInfo(createdAt: Instant, lastUsedAt: Option[Instant])

final case class WebhookLastDelivery(receivedAt: Instant, rowCount: Int)

/** HEL-604: the password reset's revocation, an action of ITS privileged transaction: the ingest token of every webhook source the account
 *  owns. Stored deliveries are kept. Answers how many tokens went. */
object WebhookTokenRevocation {
  def deleteAllOfOwner(owner: UserId): DBIO[Int] = {
    val uid = owner.value
    sqlu"""DELETE FROM webhook_ingest_tokens t USING data_sources ds
           WHERE ds.id = t.data_source_id AND ds.owner_id = $uid::uuid"""
  }
}

/** HEL-604: the webhook tables. Lock order everywhere: `users`, then the source row, then the token row. */
private[sources] trait DataSourceWebhookOps { self: DataSourceRepository =>

  import DataSourceRepository._

  /** The authentication step of a delivery, BY HASH ONLY. Privileged callsite: no user exists yet; the row's own owner is the identity being
   *  established (as `ApiTokenRepository.findUserByTokenHash`). The caller's source id is never part of the query. */
  def findWebhookByTokenHash(hash: String): Future[Option[WebhookAdmission]] = {
    implicit val read: GetResult[WebhookAdmission] =
      GetResult(r => WebhookAdmission(DataSourceId(r.nextString()), UserId(r.nextString()), WebhookCredential.IngestToken(r.nextString()), r.nextString()))
    ctx.withSystemContext(
      sql"""SELECT t.data_source_id, ds.owner_id::text, t.token_hash, ds.config::text
            FROM webhook_ingest_tokens t JOIN data_sources ds ON ds.id = t.data_source_id
            WHERE t.token_hash = $hash AND ds.source_type = ${DataSourceKind.Webhook}""".as[WebhookAdmission].headOption
    )
  }

  /** Marks a delivery as armed, by its payload id, with every earlier one of its source (the run it arms reads them all); a later delivery
   *  stays unarmed. Privileged callsite: the arming runs after the delivery's transaction, outside any request. HEL-609 D10: the source row
   *  is locked first, as an append does, which may rewrite any of these rows; a delivery replaced meanwhile marks nothing. */
  def markWebhookRunArmed(payloadId: UUID): Future[Unit] = {
    val mark = sqlu"""UPDATE webhook_payloads p SET run_armed = true FROM webhook_payloads armed
                      WHERE armed.id = ${payloadId.toString}::uuid AND p.data_source_id = armed.data_source_id AND p.seq <= armed.seq
                        AND NOT p.run_armed"""
    ctx.withSystemContext(
      sql"SELECT data_source_id FROM webhook_payloads WHERE id = ${payloadId.toString}::uuid".as[String].headOption.flatMap {
        case Some(source) => lockSource(DataSourceId(source)).andThen(mark)
        case None         => DBIO.successful(0)
      }
    ).map(_ => ())
  }

  /** For each source, its newest unarmed delivery received in `(after, atOrBefore]`, oldest first. Privileged callsite: the scheduler tick
   *  has no user. */
  def unarmedWebhookDeliveries(after: Instant, atOrBefore: Instant): Future[Vector[UnarmedWebhookDelivery]] = {
    implicit val read: GetResult[UnarmedWebhookDelivery] =
      GetResult(r => UnarmedWebhookDelivery(UUID.fromString(r.nextString()), DataSourceId(r.nextString()), UserId(r.nextString())))
    val from = Timestamp.from(after)
    val to   = Timestamp.from(atOrBefore)
    ctx.withSystemContext(
      sql"""SELECT id, data_source_id, owner FROM (
              SELECT DISTINCT ON (p.data_source_id) p.id::text AS id, p.data_source_id, ds.owner_id::text AS owner, p.received_at
              FROM webhook_payloads p JOIN data_sources ds ON ds.id = p.data_source_id
              WHERE NOT p.run_armed AND p.received_at > $from AND p.received_at <= $to
              ORDER BY p.data_source_id, p.seq DESC) newest
            ORDER BY received_at""".as[UnarmedWebhookDelivery]
    )
  }

  /** Stored row count per source (absent: no delivery yet). Privileged callsite: the run cost estimate, over already authorized roots. */
  def webhookRowCounts(ids: Set[String]): Future[Map[String, Long]] =
    if (ids.isEmpty) Future.successful(Map.empty)
    else {
      val counts = ids.toVector.map { id =>
        sql"SELECT COALESCE(SUM(row_count - skipped_rows), -1) FROM webhook_payloads WHERE data_source_id = $id".as[Long].head.map(id -> _)
      }
      ctx.withSystemContext(DBIO.sequence(counts)).map(_.filter(_._2 >= 0).toMap)
    }

  /** Creates or replaces the source's token, guarded as `ApiTokenRepository.createIfSessionAlive` is: the `users` row `FOR SHARE` (a password
   *  reset holds it `FOR UPDATE`), then the calling session still alive, then the source lock. Nothing is written unless it answers
   *  `Some(true)`: `Some(false)` is a session that is gone, `None` a source deleted since the caller looked it up. */
  def upsertWebhookTokenIfSessionAlive(user: AuthenticatedUser, id: DataSourceId, tokenHash: String, sessionTokenHash: String, now: Instant): Future[Option[Boolean]] = {
    val uid = user.id.value
    val at  = Timestamp.from(now)
    val upsert = lockSource(id).flatMap {
      case false => DBIO.successful(None)
      case true =>
        sqlu"""INSERT INTO webhook_ingest_tokens (data_source_id, token_hash, created_at) VALUES (${id.value}, $tokenHash, $at)
               ON CONFLICT (data_source_id) DO UPDATE SET token_hash = EXCLUDED.token_hash, created_at = EXCLUDED.created_at, last_used_at = NULL"""
          .map(_ => Some(true))
    }
    ctx.withUserContext(uid)((for {
      _     <- sql"SELECT 1 FROM users WHERE id = $uid::uuid FOR SHARE".as[Int].headOption
      alive <- sql"""SELECT 1 FROM user_sessions WHERE user_id = $uid::uuid AND token_hash = $sessionTokenHash AND expires_at > now()
                     FOR KEY SHARE""".as[Int].headOption
      made  <- if (alive.isDefined) upsert else DBIO.successful(Some(false))
    } yield made).transactionally)
  }

  def revokeWebhookToken(user: AuthenticatedUser, id: DataSourceId): Future[Unit] =
    ctx.withUserContext(user.id.value)(
      lockSource(id).andThen(sqlu"DELETE FROM webhook_ingest_tokens WHERE data_source_id = ${id.value}").transactionally
    ).map(_ => ())

  def webhookTokenStatus(user: AuthenticatedUser, id: DataSourceId)
      : Future[(Option[WebhookTokenInfo], Option[WebhookLastDelivery], WebhookStoredSummary)] = {
    implicit val token: GetResult[WebhookTokenInfo] =
      GetResult(r => WebhookTokenInfo(r.nextTimestamp().toInstant, r.nextTimestampOption().map(_.toInstant)))
    implicit val delivery: GetResult[WebhookLastDelivery] = GetResult(r => WebhookLastDelivery(r.nextTimestamp().toInstant, r.nextInt()))
    implicit val summary: GetResult[WebhookStoredSummary] = GetResult { r =>
      def at() = r.nextTimestampOption().map(_.toInstant)
      val held = WebhookStoredSummary(r.nextLong(), r.nextLong(), r.nextLong(), at(),
        WebhookDedupeCounts(r.nextLong(), r.nextLong(), r.nextLong(), r.nextLong(), r.nextLong(), at(), at()))
      // HEL-2320: the key and the names come with the row count, so no column of an earlier key is listed.
      val columns = r.nextStringOption().flatMap(WebhookConfigCodec.decode(_).rowKey).fold(Vector.empty[String])(_.columns)
      val seen    = WebhookShapeCodec.decodeNames(r.nextStringOption())
      held.copy(keyColumnsWithoutValue = if (held.rowCount == 0) Vector.empty else columns.filterNot(seen.contains))
    }
    ctx.withUserContext(user.id.value)(for {
      t <- sql"SELECT created_at, last_used_at FROM webhook_ingest_tokens WHERE data_source_id = ${id.value}".as[WebhookTokenInfo].headOption
      d <- sql"SELECT received_at, row_count FROM webhook_payloads WHERE data_source_id = ${id.value} ORDER BY seq DESC LIMIT 1"
             .as[WebhookLastDelivery].headOption
      s <- sql"""SELECT p.live, p.bytes, COALESCE(s.dropped_rows, 0), s.last_dropped_at, COALESCE(s.left_out_rows, 0),
                        COALESCE(s.replaced_rows, 0), COALESCE(s.rows_without_key, 0), COALESCE(s.repeated_deliveries, 0),
                        COALESCE(s.deliveries_without_id, 0), s.repeats_known_since, s.last_unchanged_at,
                        ds.config::text, (s.shape -> ${WebhookShapeCodec.KeyColumnsWithValue}::text)::text
                 FROM (SELECT COALESCE(SUM(row_count - skipped_rows), 0)::bigint AS live, COALESCE(SUM(byte_count), 0)::bigint AS bytes
                       FROM webhook_payloads WHERE data_source_id = ${id.value}) p
                 LEFT JOIN source_row_state s ON s.data_source_id = ${id.value}
                 LEFT JOIN data_sources ds ON ds.id = ${id.value}""".as[WebhookStoredSummary].head
    } yield (t, d, s))
  }
}
