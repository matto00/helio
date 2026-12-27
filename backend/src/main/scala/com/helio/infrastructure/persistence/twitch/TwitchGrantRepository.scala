package com.helio.infrastructure.persistence.twitch

import com.helio.domain.model.{ConnectorCredentialId, UserId}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.{ConnectorCredentialEncryptionFailed, ConnectorCredentialRepository}
import slick.jdbc.GetResult
import slick.jdbc.PostgresProfile.api._

import java.time.Instant
import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

/** A user's Twitch grant as one read saw it. Every time rule is judged by the DATABASE clock, in the query, so two instances never disagree:
 *  an access token counts as expired 60 s before it does, a validation is fresh for 55 minutes. No token is here, only pointers. */
final case class TwitchGrant(
    twitchUserId: String,
    login: String,
    scopes: String,
    // `None`: reconnect needed. It also names the token generation: every stored refresh writes a new row.
    refreshCredentialId: Option[UUID],
    accessCredentialId: Option[UUID],
    accessExpired: Boolean,
    validationFresh: Boolean,
    claimId: Option[UUID],
    claimLive: Boolean,
    leaseId: Option[UUID],
    leaseLive: Boolean,
    createdAt: Instant
)

/** What a new consent stores. */
final case class NewTwitchGrant(twitchUserId: String, login: String, scopes: String, refreshToken: String, accessToken: String, expiresIn: Long) {
  override def toString: String = "NewTwitchGrant(<redacted>)"
}

/** A refresh's two new credential rows, ready to insert. Holds only ids and the encrypted inserts. */
final class PreparedTwitchTokens(val refreshId: UUID, val accessId: UUID, val insert: DBIO[Int]) {
  override def toString: String = "PreparedTwitchTokens(<redacted>)"
}

/** How a validation ended: what is written when its claim is released. */
sealed trait ValidationResult
object ValidationResult {
  final case class Valid(login: String) extends ValidationResult
  case object Invalid                   extends ValidationResult
  case object Unanswered                extends ValidationResult
}

/** HEL-2257 D3, D5, D6: `twitch_grants` (V171) and the two `connector_credentials` rows it points at. Everything runs in the owner's RLS
 *  context except [[claimDueValidation]]. No method holds a transaction across a call to Twitch. */
class TwitchGrantRepository(ctx: DbContext, credentials: ConnectorCredentialRepository)(implicit ec: ExecutionContext) {

  import TwitchGrantRepository._

  private implicit val grantResult: GetResult[TwitchGrant] = GetResult { r =>
    TwitchGrant(
      r.nextString(), r.nextString(), r.nextString(),
      r.nextStringOption().map(UUID.fromString), r.nextStringOption().map(UUID.fromString),
      r.nextBoolean(), r.nextBoolean(),
      r.nextStringOption().map(UUID.fromString), r.nextBoolean(),
      r.nextStringOption().map(UUID.fromString), r.nextBoolean(),
      r.nextTimestamp().toInstant
    )
  }

  def find(userId: UserId): Future[Option[TwitchGrant]] = {
    val uid = userId.value
    ctx.withUserContext(uid)(
      sql"""SELECT twitch_user_id, login, scopes, refresh_credential_id::text, access_credential_id::text,
                   (access_credential_id IS NULL OR access_expires_at IS NULL OR access_expires_at - interval '60 seconds' <= now()),
                   (last_validated_at IS NOT NULL AND last_validated_at > now() - interval '55 minutes'),
                   validation_claim_id::text, (validation_claimed_until IS NOT NULL AND validation_claimed_until > now()),
                   refresh_lease_id::text, (refresh_lease_until IS NOT NULL AND refresh_lease_until > now()),
                   created_at
            FROM twitch_grants WHERE user_id = $uid::uuid""".as[TwitchGrant]
    ).map(_.headOption)
  }

  /** The decrypted token of one credential row, read as its owner; `None` when the grant changed and the row is gone. */
  def readToken(userId: UserId, credentialId: UUID): Future[Option[String]] =
    credentials.decryptForUse(ConnectorCredentialId(credentialId.toString), userId)

  private final case class Inserted(action: DBIO[Int], id: UUID)

  /** Encrypts before any transaction opens: with no master key nothing is written. */
  private def encrypted(userId: UserId, name: String, token: String): Either[Throwable, Inserted] =
    credentials.insertAction(userId, name, token).left.map(ConnectorCredentialEncryptionFailed(_)).map { case (action, meta) =>
      Inserted(action, UUID.fromString(meta.id.value))
    }

  private def pair(userId: UserId, refresh: String, access: String): Either[Throwable, (Inserted, Inserted)] =
    for { r <- encrypted(userId, RefreshName, refresh); a <- encrypted(userId, AccessName, access) } yield (r, a)

  private def locked(uid: String): DBIO[Option[(Option[String], Option[String])]] =
    sql"SELECT refresh_credential_id::text, access_credential_id::text FROM twitch_grants WHERE user_id = $uid::uuid FOR UPDATE"
      .as[(Option[String], Option[String])].headOption

  private def delete(id: Option[String]): DBIO[Int] = id.fold[DBIO[Int]](DBIO.successful(0))(v => credentials.deleteAction(ConnectorCredentialId(v)))

  /** Stores a new consent, replacing any previous one. Two simultaneous first grants: the second insert does nothing, then both lock the row in
   *  turn, so the last one wins and no credential is orphaned. Clears the old grant's claim and lease; a new grant counts as validated. */
  def store(userId: UserId, grant: NewTwitchGrant): Future[Unit] =
    pair(userId, grant.refreshToken, grant.accessToken) match {
      case Left(err) => Future.failed(err)
      case Right((refresh, access)) =>
        val uid       = userId.value
        val refreshId = refresh.id.toString
        val accessId  = access.id.toString
        val action = for {
          _   <- sqlu"""INSERT INTO twitch_grants (user_id, twitch_user_id, login, scopes)
                        VALUES ($uid::uuid, ${grant.twitchUserId}, ${grant.login}, ${grant.scopes}) ON CONFLICT (user_id) DO NOTHING"""
          old <- locked(uid)
          _   <- refresh.action
          _   <- access.action
          _   <- sqlu"""UPDATE twitch_grants SET twitch_user_id = ${grant.twitchUserId}, login = ${grant.login}, scopes = ${grant.scopes},
                          refresh_credential_id = $refreshId::uuid, access_credential_id = $accessId::uuid,
                          access_expires_at = now() + interval '1 second' * ${grant.expiresIn}, last_validated_at = now(),
                          validation_attempted_at = NULL, validation_claim_id = NULL, validation_claimed_until = NULL,
                          refresh_lease_id = NULL, refresh_lease_until = NULL, created_at = now(), updated_at = now()
                        WHERE user_id = $uid::uuid"""
          _   <- delete(old.flatMap(_._1))
          _   <- delete(old.flatMap(_._2))
        } yield ()
        ctx.withUserContext(uid)(action)
    }

  /** Takes the refresh lease for 30 s, only while the grant still holds `generation` and no unexpired lease exists. */
  def claimRefresh(userId: UserId, generation: UUID, leaseId: UUID): Future[Boolean] = {
    val uid = userId.value
    ctx.withUserContext(uid)(
      sqlu"""UPDATE twitch_grants SET refresh_lease_id = ${leaseId.toString}::uuid, refresh_lease_until = now() + interval '30 seconds'
             WHERE user_id = $uid::uuid AND refresh_credential_id = ${generation.toString}::uuid
               AND (refresh_lease_until IS NULL OR refresh_lease_until <= now())"""
    ).map(_ == 1)
  }

  def releaseRefresh(userId: UserId, leaseId: UUID): Future[Unit] = {
    val uid = userId.value
    ctx.withUserContext(uid)(
      sqlu"""UPDATE twitch_grants SET refresh_lease_id = NULL, refresh_lease_until = NULL
             WHERE user_id = $uid::uuid AND refresh_lease_id = ${leaseId.toString}::uuid"""
    ).map(_ => ())
  }

  /** The new rows of one refresh, encrypted ONCE: every attempt to store them writes the same credential ids, so an attempt can tell that an
   *  earlier one committed although its reply was lost. */
  def prepareRefreshed(userId: UserId, accessToken: String, refreshToken: String): Either[Throwable, PreparedTwitchTokens] =
    pair(userId, refreshToken, accessToken).map { case (refresh, access) =>
      new PreparedTwitchTokens(refresh.id, access.id, refresh.action.andThen(access.action))
    }

  /** Stores both tokens of a successful refresh as new rows, deletes the two they replace and clears the lease, in one transaction, only where
   *  the grant still holds `startedFrom`. `true` also when the grant already points at `tokens` (an earlier attempt of this store). `false`: it
   *  was removed or replaced, and nothing was written. A refresh counts as a validation. */
  def storeRefreshed(userId: UserId, startedFrom: UUID, tokens: PreparedTwitchTokens, expiresIn: Long): Future[Boolean] = {
    val uid       = userId.value
    val refreshId = tokens.refreshId.toString
    val accessId  = tokens.accessId.toString
    val action: DBIO[Boolean] = locked(uid).flatMap {
      case Some((Some(current), _)) if current == refreshId => DBIO.successful(true)
      case Some((Some(current), oldAccess)) if current == startedFrom.toString =>
        for {
          _ <- tokens.insert
          _ <- sqlu"""UPDATE twitch_grants SET refresh_credential_id = $refreshId::uuid, access_credential_id = $accessId::uuid,
                        access_expires_at = now() + interval '1 second' * $expiresIn, last_validated_at = now(),
                        refresh_lease_id = NULL, refresh_lease_until = NULL, updated_at = now()
                      WHERE user_id = $uid::uuid"""
          _ <- delete(Some(current))
          _ <- delete(oldAccess)
        } yield true
      case _ => DBIO.successful(false)
    }
    ctx.withUserContext(uid)(action)
  }

  /** Twitch refused the refresh token: both credentials are deleted and the row is kept as "reconnect needed", only if it still holds the refused
   *  generation. */
  def markReconnect(userId: UserId, generation: UUID): Future[Boolean] = {
    val uid = userId.value
    val action: DBIO[Boolean] = locked(uid).flatMap {
      case Some((Some(current), access)) if current == generation.toString =>
        for {
          _ <- sqlu"""UPDATE twitch_grants SET refresh_credential_id = NULL, access_credential_id = NULL, access_expires_at = NULL,
                        refresh_lease_id = NULL, refresh_lease_until = NULL, validation_claim_id = NULL, validation_claimed_until = NULL,
                        updated_at = now() WHERE user_id = $uid::uuid"""
          _ <- delete(Some(current))
          _ <- delete(access)
        } yield true
      case _ => DBIO.successful(false)
    }
    ctx.withUserContext(uid)(action)
  }

  /** Twitch refused this generation's access token: it is expired for everyone at once. */
  def expireAccess(userId: UserId, generation: UUID): Future[Unit] = {
    val uid = userId.value
    ctx.withUserContext(uid)(
      sqlu"""UPDATE twitch_grants SET access_expires_at = now()
             WHERE user_id = $uid::uuid AND refresh_credential_id = ${generation.toString}::uuid"""
    ).map(_ => ())
  }

  /** Deletes the grant and both credential rows in one transaction. */
  def remove(userId: UserId): Future[Unit] = {
    val uid = userId.value
    val action: DBIO[Unit] = locked(uid).flatMap {
      case Some((refresh, access)) =>
        for {
          _ <- sqlu"DELETE FROM twitch_grants WHERE user_id = $uid::uuid"
          _ <- delete(refresh)
          _ <- delete(access)
        } yield ()
      case None => DBIO.successful(())
    }
    ctx.withUserContext(uid)(action)
  }

  /** The on-read validation claim: 60 s, only when the last validation is over 55 minutes old and no unexpired claim exists. */
  def claimValidation(userId: UserId, generation: UUID, claimId: UUID): Future[Boolean] = {
    val uid = userId.value
    ctx.withUserContext(uid)(
      sqlu"""UPDATE twitch_grants SET validation_claim_id = ${claimId.toString}::uuid,
               validation_claimed_until = now() + interval '60 seconds', validation_attempted_at = now()
             WHERE user_id = $uid::uuid AND refresh_credential_id = ${generation.toString}::uuid
               AND (last_validated_at IS NULL OR last_validated_at <= now() - interval '55 minutes')
               AND (validation_claimed_until IS NULL OR validation_claimed_until <= now())"""
    ).map(_ == 1)
  }

  /** Releases the claim by its id alone; the result is written by the same statement, and only where the grant still holds `generation`, so a late
   *  answer for a replaced grant changes nothing. */
  def finishValidation(userId: UserId, claimId: UUID, generation: UUID, result: ValidationResult): Future[Unit] = {
    val uid   = userId.value
    val claim = claimId.toString
    val gen   = generation.toString
    val update: DBIO[Int] = result match {
      case ValidationResult.Valid(login) =>
        sqlu"""UPDATE twitch_grants SET validation_claim_id = NULL, validation_claimed_until = NULL,
                 last_validated_at = CASE WHEN refresh_credential_id = $gen::uuid THEN now() ELSE last_validated_at END,
                 login = CASE WHEN refresh_credential_id = $gen::uuid THEN $login ELSE login END
               WHERE user_id = $uid::uuid AND validation_claim_id = $claim::uuid"""
      case ValidationResult.Invalid =>
        sqlu"""UPDATE twitch_grants SET validation_claim_id = NULL, validation_claimed_until = NULL,
                 access_expires_at = CASE WHEN refresh_credential_id = $gen::uuid THEN now() ELSE access_expires_at END
               WHERE user_id = $uid::uuid AND validation_claim_id = $claim::uuid"""
      case ValidationResult.Unanswered =>
        sqlu"""UPDATE twitch_grants SET validation_claim_id = NULL, validation_claimed_until = NULL
               WHERE user_id = $uid::uuid AND validation_claim_id = $claim::uuid"""
    }
    ctx.withUserContext(uid)(update).map(_ => ())
  }

  /** The background claim of ONE due grant, on the privileged pool; answers only whose it is. Due: an unexpired access token, an owner whose tier
   *  is in `tiers`, validated over 55 minutes ago, not attempted in the last 5 minutes and not claimed; oldest attempt first. */
  def claimDueValidation(tiers: Set[String], claimId: UUID): Future[Option[UserId]] = {
    val tierList = tiers.filter(_.matches("[a-z]+")).map(t => s"'$t'").mkString(",")
    if (tierList.isEmpty) Future.successful(None)
    else
      ctx.withSystemContext(
        sql"""UPDATE twitch_grants g SET validation_claim_id = ${claimId.toString}::uuid,
                validation_claimed_until = now() + interval '60 seconds', validation_attempted_at = now()
              WHERE g.user_id = (
                SELECT tg.user_id FROM twitch_grants tg JOIN users u ON u.id = tg.user_id
                WHERE u.tier IN (#$tierList)
                  AND tg.refresh_credential_id IS NOT NULL AND tg.access_credential_id IS NOT NULL
                  AND tg.access_expires_at - interval '60 seconds' > now()
                  AND (tg.last_validated_at IS NULL OR tg.last_validated_at <= now() - interval '55 minutes')
                  AND (tg.validation_attempted_at IS NULL OR tg.validation_attempted_at <= now() - interval '5 minutes')
                  AND (tg.validation_claimed_until IS NULL OR tg.validation_claimed_until <= now())
                ORDER BY tg.validation_attempted_at NULLS FIRST
                FOR UPDATE OF tg SKIP LOCKED LIMIT 1)
              RETURNING g.user_id::text""".as[String]
      ).map(_.headOption.map(UserId(_)))
  }
}

object TwitchGrantRepository {

  /** `connector_credentials.name` of the two token rows. */
  val RefreshName: String = "twitch:refresh"
  val AccessName: String  = "twitch:access"
}
