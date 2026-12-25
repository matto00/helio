package com.helio.infrastructure.persistence.sources

import com.helio.domain.engine.SchemaField
import com.helio.domain.model.{AuthenticatedUser, DataSourceId, DataSourceKind, UserId}
import slick.jdbc.GetResult
import slick.jdbc.PostgresProfile.api._

import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import scala.concurrent.Future

/** HEL-604: what a token hash resolves to. `config` is the source's stored config text. */
final case class WebhookAdmission(sourceId: DataSourceId, ownerId: UserId, tokenHash: String, config: String)

/** HEL-604: one accepted delivery. `rows` is the compact JSON array of the selected row objects; `schema` is `None` for an empty one, which
 *  keeps the columns the source already has. `id` becomes the stored payload's id, which marks its auto-run arming. */
final case class WebhookDelivery(rows: String, rowCount: Int, byteCount: Int, schema: Option[Vector[SchemaField]], receivedAt: Instant,
                                 id: UUID = UUID.randomUUID())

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
      GetResult(r => WebhookAdmission(DataSourceId(r.nextString()), UserId(r.nextString()), r.nextString(), r.nextString()))
    ctx.withSystemContext(
      sql"""SELECT t.data_source_id, ds.owner_id::text, t.token_hash, ds.config::text
            FROM webhook_ingest_tokens t JOIN data_sources ds ON ds.id = t.data_source_id
            WHERE t.token_hash = $hash AND ds.source_type = ${DataSourceKind.Webhook}""".as[WebhookAdmission].headOption
    )
  }

  /** Replaces the source's rows (and, unless the delivery is empty, its columns) in ONE transaction under the owner's RLS context. `false`, with
   *  nothing written, when `tokenHash` is no longer the source's token (rotated or revoked since admission). */
  def replaceWebhookDelivery(owner: UserId, id: DataSourceId, tokenHash: String, delivery: WebhookDelivery): Future[Boolean] = {
    val at     = Timestamp.from(delivery.receivedAt)
    val source = table.filter(_.id === id.value)
    val write = for {
      seq <- sql"SELECT COALESCE(MAX(seq), 0) + 1 FROM webhook_payloads WHERE data_source_id = ${id.value}".as[Long].head
      _   <- sqlu"DELETE FROM webhook_payloads WHERE data_source_id = ${id.value}"
      _   <- sqlu"""INSERT INTO webhook_payloads (id, data_source_id, seq, received_at, row_count, byte_count, rows)
                    VALUES (${delivery.id.toString}::uuid, ${id.value}, $seq, $at, ${delivery.rowCount}, ${delivery.byteCount}, ${delivery.rows})"""
      _   <- delivery.schema.fold(source.map(_.updatedAt).update(delivery.receivedAt))(fields =>
               source.map(r => (r.inferredSchema, r.updatedAt)).update((fields, delivery.receivedAt)))
    } yield true
    val action = lockSource(id)
      .andThen(sqlu"UPDATE webhook_ingest_tokens SET last_used_at = $at WHERE data_source_id = ${id.value} AND token_hash = $tokenHash")
      .flatMap(current => if (current == 1) write else DBIO.successful(false))
    ctx.withUserContext(owner.value)(action.transactionally)
  }

  /** Marks ONE delivery as armed, by its payload id: a later delivery that replaced it stays unarmed. Privileged callsite:
   *  the arming runs after the delivery's transaction, outside any request. */
  def markWebhookRunArmed(payloadId: UUID): Future[Unit] =
    ctx.withSystemContext(sqlu"UPDATE webhook_payloads SET run_armed = true WHERE id = ${payloadId.toString}::uuid").map(_ => ())

  /** Unarmed deliveries received in `(after, atOrBefore]`, oldest first. Privileged callsite: the scheduler tick has no user. */
  def unarmedWebhookDeliveries(after: Instant, atOrBefore: Instant): Future[Vector[UnarmedWebhookDelivery]] = {
    implicit val read: GetResult[UnarmedWebhookDelivery] =
      GetResult(r => UnarmedWebhookDelivery(UUID.fromString(r.nextString()), DataSourceId(r.nextString()), UserId(r.nextString())))
    val from = Timestamp.from(after)
    val to   = Timestamp.from(atOrBefore)
    ctx.withSystemContext(
      sql"""SELECT p.id::text, p.data_source_id, ds.owner_id::text
            FROM webhook_payloads p JOIN data_sources ds ON ds.id = p.data_source_id
            WHERE NOT p.run_armed AND p.received_at > $from AND p.received_at <= $to
            ORDER BY p.received_at""".as[UnarmedWebhookDelivery]
    )
  }

  /** The stored deliveries of a source, oldest first, read by ONE statement so a concurrent replace is seen whole or not at all. Privileged
   *  callsite: the engine reads rows for an already authorized preview or run, whose caller need not be the owner. */
  def readWebhookRows(id: DataSourceId): Future[Vector[String]] =
    ctx.withSystemContext(sql"SELECT rows FROM webhook_payloads WHERE data_source_id = ${id.value} ORDER BY seq".as[String])

  /** Stored row count per source (absent: no delivery yet). Privileged callsite: the run cost estimate, over already authorized roots. */
  def webhookRowCounts(ids: Set[String]): Future[Map[String, Long]] =
    if (ids.isEmpty) Future.successful(Map.empty)
    else {
      val counts = ids.toVector.map { id =>
        sql"SELECT COALESCE(SUM(row_count), -1) FROM webhook_payloads WHERE data_source_id = $id".as[Long].head.map(id -> _)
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

  def webhookTokenStatus(user: AuthenticatedUser, id: DataSourceId): Future[(Option[WebhookTokenInfo], Option[WebhookLastDelivery])] = {
    implicit val token: GetResult[WebhookTokenInfo] =
      GetResult(r => WebhookTokenInfo(r.nextTimestamp().toInstant, r.nextTimestampOption().map(_.toInstant)))
    implicit val delivery: GetResult[WebhookLastDelivery] = GetResult(r => WebhookLastDelivery(r.nextTimestamp().toInstant, r.nextInt()))
    ctx.withUserContext(user.id.value)(
      sql"SELECT created_at, last_used_at FROM webhook_ingest_tokens WHERE data_source_id = ${id.value}".as[WebhookTokenInfo].headOption.zip(
        sql"SELECT received_at, row_count FROM webhook_payloads WHERE data_source_id = ${id.value} ORDER BY seq DESC LIMIT 1".as[WebhookLastDelivery].headOption
      )
    )
  }
}
