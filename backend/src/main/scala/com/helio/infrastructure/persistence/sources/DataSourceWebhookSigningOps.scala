package com.helio.infrastructure.persistence.sources

import com.helio.domain.model.{AuthenticatedUser, DataSourceId, DataSourceKind, UserId}
import com.helio.services.auth.EncryptedPayload
import slick.jdbc.GetResult
import slick.jdbc.PostgresProfile.api._

import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import scala.concurrent.Future

/** HEL-2271: what a signed delivery's path id resolves to, the secret still encrypted. */
final case class WebhookSigningRecord(sourceId: DataSourceId, ownerId: UserId, config: String, credentialId: UUID, secret: EncryptedPayload)

/** The status of a stored signing secret and of the last verified deliveries. Never the secret. */
final case class WebhookSigningInfo(
    createdAt: Instant,
    lastUsedAt: Option[Instant],
    lastResult: Option[String],
    lastResultAt: Option[Instant],
    lastRefusal: Option[String],
    lastLimitedAt: Option[Instant]
)

/** HEL-2271 (design D5): removes signing secrets. The secret is a `connector_credentials` row and the link goes with it (cascade), so every
 *  path that removes a source runs this BEFORE the source row goes, in its own transaction. */
object WebhookSigningSecretDeletion {

  def ofSource(sourceId: String): DBIO[Int] =
    sqlu"""DELETE FROM connector_credentials WHERE id IN
             (SELECT credential_id FROM webhook_signing_secrets WHERE data_source_id = $sourceId)"""

  /** The password reset's deletion, an action of ITS privileged transaction. Answers how many secrets went. */
  def allOfOwner(owner: UserId): DBIO[Int] = {
    val uid = owner.value
    sqlu"""DELETE FROM connector_credentials c USING webhook_signing_secrets s, data_sources ds
           WHERE c.id = s.credential_id AND ds.id = s.data_source_id AND ds.owner_id = $uid::uuid"""
  }
}

/** HEL-2271: the signing-secret link and the results of verified deliveries. Lock order: `users`, then the source row, then the link. */
private[sources] trait DataSourceWebhookSigningOps { self: DataSourceRepository =>

  /** The one lookup of a signed delivery, made before anything is verified. Privileged callsite: a signature names no user, and the answer is
   *  only ever used to check the signature. The caller passes an id in Helio's own form. */
  def findWebhookSigningBySourceId(sourceId: String): Future[Option[WebhookSigningRecord]] = {
    implicit val read: GetResult[WebhookSigningRecord] = GetResult { r =>
      WebhookSigningRecord(DataSourceId(r.nextString()), UserId(r.nextString()), r.nextString(), UUID.fromString(r.nextString()),
        EncryptedPayload(r.nextString(), r.nextBytes(), r.nextBytes(), r.nextBytes(), r.nextBytes()))
    }
    ctx.withSystemContext(
      sql"""SELECT s.data_source_id, ds.owner_id::text, ds.config::text, s.credential_id::text,
                   c.key_id, c.wrapped_data_key, c.nonce_dek, c.ciphertext, c.nonce_value
            FROM webhook_signing_secrets s
            JOIN data_sources ds ON ds.id = s.data_source_id
            JOIN connector_credentials c ON c.id = s.credential_id
            WHERE s.data_source_id = $sourceId AND ds.source_type = ${DataSourceKind.Webhook}""".as[WebhookSigningRecord].headOption
    )
  }

  /** Stores or replaces the source's secret, guarded as `upsertWebhookTokenIfSessionAlive` is. `insertCredential` inserts the encrypted row
   *  `credentialId`. A replaced secret's link is repointed BEFORE its credential is deleted (the delete cascades to the link), and the earlier
   *  results are cleared. `Some(false)`: the session is gone; `None`: the source is. */
  def setWebhookSigningSecretIfSessionAlive(
      user: AuthenticatedUser,
      id: DataSourceId,
      sessionTokenHash: String,
      insertCredential: DBIO[Int],
      credentialId: UUID,
      now: Instant
  ): Future[Option[Boolean]] = {
    val uid = user.id.value
    val at  = Timestamp.from(now)
    val cid = credentialId.toString
    val store = lockSource(id).flatMap {
      case false => DBIO.successful(Option.empty[Boolean])
      case true =>
        for {
          prior <- sql"SELECT credential_id::text FROM webhook_signing_secrets WHERE data_source_id = ${id.value} FOR UPDATE".as[String].headOption
          _     <- insertCredential
          _     <- sqlu"""INSERT INTO webhook_signing_secrets (data_source_id, credential_id, created_at) VALUES (${id.value}, $cid::uuid, $at)
                          ON CONFLICT (data_source_id) DO UPDATE SET credential_id = EXCLUDED.credential_id, created_at = EXCLUDED.created_at,
                            last_used_at = NULL, last_result = NULL, last_result_at = NULL, last_refusal = NULL, last_limited_at = NULL"""
          _     <- prior.fold(DBIO.successful(0): DBIO[Int])(old => sqlu"DELETE FROM connector_credentials WHERE id = $old::uuid")
        } yield Some(true)
    }
    ctx.withUserContext(uid)((for {
      _     <- sql"SELECT 1 FROM users WHERE id = $uid::uuid FOR SHARE".as[Int].headOption
      alive <- sql"""SELECT 1 FROM user_sessions WHERE user_id = $uid::uuid AND token_hash = $sessionTokenHash AND expires_at > now()
                     FOR KEY SHARE""".as[Int].headOption
      made  <- if (alive.isDefined) store else DBIO.successful(Some(false))
    } yield made).transactionally)
  }

  def revokeWebhookSigningSecret(user: AuthenticatedUser, id: DataSourceId): Future[Unit] =
    ctx.withUserContext(user.id.value)(
      lockSource(id).andThen(WebhookSigningSecretDeletion.ofSource(id.value)).transactionally
    ).map(_ => ())

  def webhookSigningStatus(user: AuthenticatedUser, id: DataSourceId): Future[Option[WebhookSigningInfo]] = {
    implicit val read: GetResult[WebhookSigningInfo] = GetResult { r =>
      def time() = r.nextTimestampOption().map(_.toInstant)
      WebhookSigningInfo(r.nextTimestamp().toInstant, time(), r.nextStringOption(), time(), r.nextStringOption(), time())
    }
    ctx.withUserContext(user.id.value)(
      sql"""SELECT created_at, last_used_at, last_result, last_result_at, last_refusal, last_limited_at
            FROM webhook_signing_secrets WHERE data_source_id = ${id.value}""".as[WebhookSigningInfo].headOption
    )
  }

  // The three notes of a VERIFIED delivery. Each is keyed on the credential that verified it, so a delivery verified with a replaced secret
  // sets nothing on the new one.

  def noteWebhookRefusal(owner: UserId, id: DataSourceId, credentialId: UUID, reason: String, at: Instant): Future[Unit] = {
    val when = Timestamp.from(at)
    ctx.withUserContext(owner.value)(
      sqlu"""UPDATE webhook_signing_secrets SET last_result = 'refused', last_result_at = $when, last_refusal = $reason
             WHERE data_source_id = ${id.value} AND credential_id = ${credentialId.toString}::uuid"""
    ).map(_ => ())
  }

  /** `false` when the secret was replaced or removed since the check. */
  def noteWebhookSetupCheck(owner: UserId, id: DataSourceId, credentialId: UUID, at: Instant): Future[Boolean] = {
    val when = Timestamp.from(at)
    ctx.withUserContext(owner.value)(
      sqlu"""UPDATE webhook_signing_secrets SET last_used_at = $when, last_result = 'setup_check', last_result_at = $when, last_refusal = NULL
             WHERE data_source_id = ${id.value} AND credential_id = ${credentialId.toString}::uuid"""
    ).map(_ == 1)
  }

  /** At most once a minute, however many deliveries the limit refuses. */
  def noteWebhookLimited(owner: UserId, id: DataSourceId, credentialId: UUID, at: Instant): Future[Unit] = {
    val when   = Timestamp.from(at)
    val before = Timestamp.from(at.minusSeconds(60))
    ctx.withUserContext(owner.value)(
      sqlu"""UPDATE webhook_signing_secrets SET last_limited_at = $when
             WHERE data_source_id = ${id.value} AND credential_id = ${credentialId.toString}::uuid
               AND (last_limited_at IS NULL OR last_limited_at <= $before)"""
    ).map(_ => ())
  }
}
