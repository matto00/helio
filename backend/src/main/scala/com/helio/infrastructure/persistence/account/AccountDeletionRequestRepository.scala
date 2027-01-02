package com.helio.infrastructure.persistence.account

import com.helio.domain.model.{AuditSource, UserId}
import com.helio.domain.model.AuditEvent.NewAuditEvent
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.infrastructure.persistence.auth.{ApiTokenRepository, MfaRepository, UserRepository}
import com.helio.infrastructure.persistence.sources.{WebhookSigningSecretDeletion, WebhookTokenRevocation}
import com.helio.services.auth.LoginThrottle
import slick.jdbc.PostgresProfile.api._
import spray.json.JsObject

import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

/** HEL-562 D3: the deletion REQUEST, one privileged transaction that ends every kind of access, records the job and blanks the
 *  user row. Privileged because it reaches tables that are deny-all on the app pool and grants that other users hold. */
class AccountDeletionRequestRepository(ctx: DbContext, audit: AuditEventRepository)(implicit ec: ExecutionContext) {

  import AccountDeletionRequestRepository._

  /** Whether another owner account would remain if `userId` were deleted; `true` for any account that is not an owner. */
  def isLastOwner(userId: UserId): Future[Boolean] = {
    val uid = userId.value
    ctx.withSystemContext(lastOwner(uid))
  }

  private def lastOwner(uid: String): DBIO[Boolean] =
    sql"""SELECT EXISTS (SELECT 1 FROM users WHERE id = $uid::uuid AND tier = 'owner')
                 AND NOT EXISTS (SELECT 1 FROM users WHERE id <> $uid::uuid AND tier = 'owner' AND deletion_requested_at IS NULL)"""
      .as[Boolean].head

  def request(checked: Checked): Future[Outcome] = {
    val uid = checked.userId.value
    // An owner-tier request locks EVERY owner row, in id order, so two owners cannot both see the other one remaining.
    val lock = sql"""SELECT id FROM users
                     WHERE id = $uid::uuid
                        OR (tier = 'owner' AND EXISTS (SELECT 1 FROM users u WHERE u.id = $uid::uuid AND u.tier = 'owner'))
                     ORDER BY id FOR UPDATE""".as[String]
    val action: DBIO[Outcome] = lock.flatMap(_ => lastOwner(uid)).flatMap {
      case true => DBIO.successful(LastOwner: Outcome)
      case false =>
        unchanged(checked).flatMap {
          case None        => DBIO.successful(Changed: Outcome)
          case Some(email) => close(checked.userId, email).map(_ => Accepted: Outcome)
        }
    }
    ctx.withSystemContext(action)
  }

  /** The address, when nothing the confirmation relied on has changed and no request exists yet. */
  private def unchanged(checked: Checked): DBIO[Option[String]] = {
    val uid     = checked.userId.value
    val session = checked.sessionTokenHash
    sql"""SELECT email, password_hash,
                 EXISTS (SELECT 1 FROM user_sessions s WHERE s.token_hash = $session AND s.user_id = u.id),
                 EXISTS (SELECT 1 FROM user_mfa m WHERE m.user_id = u.id AND m.enabled)
          FROM users u WHERE id = $uid::uuid AND deletion_requested_at IS NULL"""
      .as[(String, Option[String], Boolean, Boolean)].headOption
      .map(_.collect {
        case (email, hash, true, mfa) if hash == checked.passwordHash && mfa == checked.mfaEnabled => email
      })
  }

  private def close(userId: UserId, email: String): DBIO[Unit] = {
    val uid      = userId.value
    val emailKey = LoginThrottle.emailKey(email)
    // Random, not made from the user id: `users.email` is unique and anyone who knows the id could register that address
    // first, which would make this request fail for good. `.invalid` can never receive mail.
    val closedAddress = s"deleted-${UUID.randomUUID()}@deleted.invalid"
    for {
      _ <- sqlu"INSERT INTO account_deletions (user_id, requested_at, not_before) VALUES ($uid::uuid, now(), now() + interval '10 minutes')"
      _ <- audit.appendAction(auditEvent(userId, "account.deletion.request"))
      _ <- UserRepository.deleteSessionsOf(userId)
      _ <- ApiTokenRepository.deleteAllOf(userId)
      _ <- MfaRepository.deleteChallengesOf(userId)
      _ <- sqlu"DELETE FROM email_link_tokens WHERE user_id = $uid::uuid"
      _ <- WebhookTokenRevocation.deleteAllOfOwner(userId)
      _ <- WebhookSigningSecretDeletion.allOfOwner(userId)
      _ <- sqlu"""DELETE FROM share_tokens WHERE user_id = $uid::uuid
                  OR dashboard_id IN (SELECT id FROM dashboards WHERE owner_id = $uid::uuid)"""
      _ <- sqlu"DELETE FROM connector_completion_tokens WHERE user_id = $uid::uuid"
      _ <- sqlu"DELETE FROM google_sheets_grant_states WHERE user_id = $uid::uuid"
      _ <- sqlu"DELETE FROM twitch_grant_states WHERE user_id = $uid::uuid"
      _ <- sqlu"DELETE FROM connector_oauth_states WHERE user_id = $uid::uuid"
      _ <- sqlu"DELETE FROM pipeline_schedules WHERE pipeline_id IN (SELECT id FROM pipelines WHERE owner_id = $uid::uuid)"
      _ <- sqlu"DELETE FROM pipeline_auto_run_debounce WHERE pipeline_id IN (SELECT id FROM pipelines WHERE owner_id = $uid::uuid)"
      // `resource_permissions` has no foreign key to its resource, so the grants ON the user's things go by id.
      _ <- sqlu"""DELETE FROM resource_permissions
                  WHERE grantee_id = $uid::uuid
                     OR (resource_type = 'dashboard' AND resource_id IN (SELECT id FROM dashboards WHERE owner_id = $uid::uuid))
                     OR (resource_type = 'pipeline' AND resource_id IN (SELECT id FROM pipelines WHERE owner_id = $uid::uuid))"""
      _ <- sqlu"DELETE FROM login_attempts WHERE email_key = $emailKey"
      // The old address is free for a new account at once.
      _ <- sqlu"""UPDATE users SET email = $closedAddress, password_hash = NULL, google_id = NULL,
                    display_name = NULL, avatar_url = NULL, preferences = NULL, email_verified_at = NULL, tier = 'free',
                    deletion_requested_at = now(), updated_at = now()
                  WHERE id = $uid::uuid"""
    } yield ()
  }
}

object AccountDeletionRequestRepository {

  /** What the confirmation verified, re-checked under the user row's lock. */
  final case class Checked(userId: UserId, sessionTokenHash: String, passwordHash: Option[String], mfaEnabled: Boolean)

  sealed trait Outcome
  case object Accepted  extends Outcome
  case object LastOwner extends Outcome
  case object Changed   extends Outcome

  /** Both audit entries of a deletion hold the user's id and nothing else. */
  def auditEvent(userId: UserId, action: String): NewAuditEvent =
    NewAuditEvent(Some(userId), None, AuditSource.Ui, action, "user", Some(userId.value), JsObject.empty)
}
