package com.helio.infrastructure.persistence.auth

import com.helio.domain.model.UserId
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.account.LiveAccountGuard
import com.helio.infrastructure.persistence.sources.{WebhookSigningSecretDeletion, WebhookTokenRevocation}
import com.helio.services.auth.{EmailLinkPurpose, LoginThrottle}
import slick.jdbc.PostgresProfile.api._

import scala.concurrent.{ExecutionContext, Future}

/** HEL-1715: the generic store of single-use, purpose-scoped emailed-link tokens (`email_link_tokens`, V160). HEL-1716's password
 *  reset reuses it unchanged, passing its own purpose and its own `onConsumed` action.
 *
 *  Every access goes through `ctx.withSystemContext` (the privileged pool): the rows are written before or without a user
 *  identity and the table's deny-all policy makes that the only path. Only the sha256 hash of a token is ever stored or passed
 *  here; the raw token never reaches this class. All times are the database clock.
 *
 *  Lock order everywhere: the `users` row first, then token rows, so two confirms of one user's links cannot deadlock. */
class EmailLinkTokenRepository(ctx: DbContext)(implicit ec: ExecutionContext) {
  import EmailLinkTokenRepository._

  private def lockUser(userId: String): DBIO[Option[String]] =
    sql"SELECT email FROM users WHERE id = $userId::uuid FOR UPDATE".as[String].headOption

  /** Applies the limits, then stores a token for the user's CURRENT address. A reset-purpose link counts only UNCONSUMED rows (a
   *  completed reset must not eat the budget of the account's next one), so an account at its limit always still holds a live link
   *  sent within the window. `carriesLink = false` stores the row already superseded (the "sign in with Google" notice): it counts
   *  toward the limit, can never be used, and needs no raw token. */
  def issue(userId: UserId, purpose: EmailLinkPurpose, tokenHash: String, limits: IssueLimits, carriesLink: Boolean = true): Future[IssueResult] = {
    val uid           = userId.value
    val kind          = purpose.dbValue
    val secs          = purpose.lifetime.getSeconds.toDouble
    val window        = limits.windowSeconds.toDouble
    val countConsumed = purpose == EmailLinkPurpose.VerifyEmail
    // HEL-562 D4: after the lock, a fresh statement: no link and no mail to an account that has asked to be deleted.
    val openUser = lockUser(uid).flatMap(email => LiveAccountGuard.open(Seq(uid)).map(open => email.filter(_ => open)))
    val action = openUser.flatMap {
      case None => DBIO.successful(NoSuchUser: IssueResult)
      case Some(email) =>
        for {
          _ <- sqlu"DELETE FROM email_link_tokens WHERE user_id = $uid::uuid AND created_at < now() - interval '30 days'"
          stats <- sql"""SELECT count(*) FILTER (WHERE created_at > now() - make_interval(secs => ${window}::float8)),
                                EXTRACT(EPOCH FROM (now() - max(created_at)))::float8,
                                EXTRACT(EPOCH FROM (min(created_at) FILTER (WHERE created_at > now() - make_interval(secs => ${window}::float8)) + make_interval(secs => ${window}::float8) - now()))::float8
                         FROM email_link_tokens
                         WHERE user_id = $uid::uuid AND purpose = $kind AND (${countConsumed}::boolean OR consumed_at IS NULL)""".as[(Int, Option[Double], Option[Double])].head
          out <- decide(stats, limits) match {
            case Some(wait) => DBIO.successful(TooSoon(wait): IssueResult)
            case None =>
              sqlu"""INSERT INTO email_link_tokens (token_hash, user_id, purpose, email, created_at, expires_at, superseded_at)
                     VALUES ($tokenHash, $uid::uuid, $kind, $email, now(), now() + make_interval(secs => ${secs}::float8),
                             CASE WHEN ${carriesLink}::boolean THEN NULL ELSE now() END)"""
                .map(_ => Issued(email): IssueResult)
          }
        } yield out
    }
    ctx.withSystemContext(action)
  }

  private def decide(stats: (Int, Option[Double], Option[Double]), limits: IssueLimits): Option[Long] = {
    val (inWindow, sinceLast, untilOldestExpires) = stats
    val gapWait = sinceLast.collect { case s if s < limits.minGapSeconds => math.ceil(limits.minGapSeconds - s).toLong }
    val capWait = if (inWindow >= limits.max) Some(math.max(1L, math.ceil(untilOldestExpires.getOrElse(1.0)).toLong)) else None
    gapWait.orElse(capWait).map(math.max(1L, _))
  }

  /** The provider accepted the email for this token: it replaces the user's older live links of the same purpose. */
  def confirmSent(tokenHash: String): Future[Unit] =
    ctx.withSystemContext(
      sql"SELECT user_id::text, purpose FROM email_link_tokens WHERE token_hash = $tokenHash".as[(String, String)].headOption.flatMap {
        case None => DBIO.successful(())
        case Some((uid, kind)) =>
          lockUser(uid).andThen(
            sqlu"""UPDATE email_link_tokens SET superseded_at = now()
                   WHERE user_id = $uid::uuid AND purpose = $kind AND token_hash <> $tokenHash
                     AND consumed_at IS NULL AND superseded_at IS NULL
                     AND created_at < (SELECT created_at FROM email_link_tokens WHERE token_hash = $tokenHash)"""
          ).map(_ => ())
      }
    )

  /** The provider rejected the email: the token never reached anyone, so it neither counts nor replaces an earlier link. */
  def discard(tokenHash: String): Future[Unit] =
    ctx.withSystemContext(sqlu"DELETE FROM email_link_tokens WHERE token_hash = $tokenHash").map(_ => ())

  def hasLiveToken(userId: UserId, purpose: EmailLinkPurpose): Future[Boolean] = {
    val uid  = userId.value
    val kind = purpose.dbValue
    ctx.withSystemContext(
      sql"""SELECT EXISTS (SELECT 1 FROM email_link_tokens WHERE user_id = $uid::uuid AND purpose = $kind
                           AND consumed_at IS NULL AND superseded_at IS NULL AND expires_at > now())""".as[Boolean].head
    )
  }

  /** One transaction: resolve the token by hash AND purpose, lock its user, re-read the token under lock, classify it, and run
   *  `onConsumed` in the same transaction. The token is marked consumed only when `onConsumed` answers `Right`; a `Left` leaves it
   *  unconsumed and is returned as is. Two concurrent consumes of one token: the lock lets one win, the other reads `Used`. */
  def consume[A](tokenHash: String, purpose: EmailLinkPurpose)(onConsumed: ConsumedToken => DBIO[Either[ConsumeFailure, A]]): Future[Either[ConsumeFailure, A]] = {
    val kind = purpose.dbValue
    val action: DBIO[Either[ConsumeFailure, A]] =
      sql"SELECT user_id::text FROM email_link_tokens WHERE token_hash = $tokenHash AND purpose = $kind".as[String].headOption.flatMap {
        case None => DBIO.successful(Left(ConsumeFailure.Unknown))
        case Some(uid) =>
          lockUser(uid).andThen(
            sql"""SELECT email, consumed_at IS NOT NULL, superseded_at IS NOT NULL OR expires_at <= now()
                  FROM email_link_tokens WHERE token_hash = $tokenHash AND purpose = $kind FOR UPDATE""".as[(String, Boolean, Boolean)].headOption
          ).flatMap {
            case None                       => DBIO.successful(Left(ConsumeFailure.Unknown))
            case Some((_, true, _))         => DBIO.successful(Left(ConsumeFailure.Used))
            case Some((_, _, true))         => DBIO.successful(Left(ConsumeFailure.Expired))
            case Some((email, false, false)) =>
              onConsumed(ConsumedToken(UserId(uid), email, purpose)).flatMap {
                case Left(failure) => DBIO.successful(Left(failure))
                case Right(value)  =>
                  sqlu"UPDATE email_link_tokens SET consumed_at = now() WHERE token_hash = $tokenHash".map(_ => Right(value))
              }
          }
      }
    ctx.withSystemContext(action)
  }

  /** Read-only: what [[consume]] would answer for this token right now, without locking or changing anything. `None` = live. A
   *  password reset runs bcrypt only for a live token, so an unknown, spent or expired one costs a single read. */
  def classify(tokenHash: String, purpose: EmailLinkPurpose): Future[Option[ConsumeFailure]] = {
    val kind = purpose.dbValue
    ctx.withSystemContext(
      sql"""SELECT consumed_at IS NOT NULL, superseded_at IS NOT NULL OR expires_at <= now()
            FROM email_link_tokens WHERE token_hash = $tokenHash AND purpose = $kind""".as[(Boolean, Boolean)].headOption
    ).map {
      case None               => Some(ConsumeFailure.Unknown)
      case Some((true, _))    => Some(ConsumeFailure.Used)
      case Some((_, true))    => Some(ConsumeFailure.Expired)
      case Some((false, false)) => None
    }
  }

  /** HEL-1716 D5: uses a reset link, in the consume transaction: sets the password (only while the stored address still equals the
   *  token's and the account still has a password), spends every other unconsumed reset link of the user (superseded rows too, or the
   *  per-account count breaks), deletes every session and pending MFA challenge, and clears the login lockout of an account without
   *  enabled MFA, and (D6) deletes every access token with the refresh families behind them and (HEL-604) the ingest token of every
   *  webhook source of the account, and (HEL-2271) every signing secret. Any failing statement rolls all of it back, the token included. Answers the address the link was issued to and the numbers revoked. */
  def consumeResetPassword(tokenHash: String, newPasswordHash: String): Future[Either[ConsumeFailure, ResetConsumed]] =
    consume(tokenHash, EmailLinkPurpose.ResetPassword) { t =>
      val uid   = t.userId.value
      val email = t.email
      sqlu"""UPDATE users SET password_hash = $newPasswordHash
             WHERE id = $uid::uuid AND lower(email) = lower($email) AND password_hash IS NOT NULL""".flatMap {
        case 1 =>
          for {
            _ <- sqlu"""UPDATE email_link_tokens SET consumed_at = now()
                        WHERE user_id = $uid::uuid AND purpose = 'reset_password' AND consumed_at IS NULL AND token_hash <> $tokenHash"""
            sessions <- UserRepository.deleteSessionsOf(t.userId)
            _        <- MfaRepository.deleteChallengesOf(t.userId)
            _        <- LoginAttemptRepository.clearUnlessMfa(LoginThrottle.emailKey(email), t.userId)
            // D6: count the refresh families, then ONE delete on api_tokens, whose cascade removes them. Deleting the families first
            // would take family then token while DELETE /api/tokens/:id takes token then family: a deadlock.
            families <- McpRefreshFamilyRepository.countOf(t.userId)
            tokens   <- ApiTokenRepository.deleteAllOf(t.userId)
            webhooks <- WebhookTokenRevocation.deleteAllOfOwner(t.userId)
            // HEL-2271: whoever was signed in saw GitHub's secret or could have pasted their own, so signing secrets go too.
            signing  <- WebhookSigningSecretDeletion.allOfOwner(t.userId)
          } yield Right(ResetConsumed(t, Revoked(sessions, tokens, families, webhooks, signing))): Either[ConsumeFailure, ResetConsumed]
        case _ => DBIO.successful(Left(ConsumeFailure.Unknown): Either[ConsumeFailure, ResetConsumed])
      }
    }

  /** Verifies the account the link was issued to, in the consume transaction. The token names its account, so no other account
   *  can be touched. Answers the verified address. A stored email that no longer matches the account is `Unknown`; an account
   *  that is already verified is `Used`. */
  def consumeVerifyEmail(tokenHash: String): Future[Either[ConsumeFailure, String]] =
    consume(tokenHash, EmailLinkPurpose.VerifyEmail) { t =>
      val uid   = t.userId.value
      val email = t.email
      sqlu"""UPDATE users SET email_verified_at = now()
             WHERE id = $uid::uuid AND lower(email) = lower($email) AND email_verified_at IS NULL""".flatMap {
        case 1 =>
          sqlu"""UPDATE email_link_tokens SET consumed_at = now()
                 WHERE user_id = $uid::uuid AND purpose = 'verify_email' AND consumed_at IS NULL AND token_hash <> $tokenHash"""
            .map(_ => Right(email): Either[ConsumeFailure, String])
        case _ =>
          sql"SELECT email_verified_at IS NOT NULL FROM users WHERE id = $uid::uuid".as[Boolean].headOption.map {
            case Some(true) => Left(ConsumeFailure.Used)
            case _          => Left(ConsumeFailure.Unknown)
          }
      }
    }
}

object EmailLinkTokenRepository {
  /** At least `minGapSeconds` between two links and at most `max` per rolling `windowSeconds`, per user and purpose. */
  final case class IssueLimits(minGapSeconds: Int, max: Int, windowSeconds: Int)

  sealed trait IssueResult
  final case class Issued(email: String)       extends IssueResult
  final case class TooSoon(retryAfterSeconds: Long) extends IssueResult
  case object NoSuchUser                       extends IssueResult

  /** What a consumed token names: its account, the address it was issued for, and its purpose. Never the token itself. */
  final case class ConsumedToken(userId: UserId, email: String, purpose: EmailLinkPurpose)

  /** What a reset ended or deleted, as numbers only (the audit row carries exactly these). An MCP client without the refresh grant
   *  has no family and counts only as an access token. */
  final case class Revoked(sessions: Int, accessTokens: Int, refreshFamilies: Int, webhookTokens: Int, webhookSigningSecrets: Int = 0)

  final case class ResetConsumed(token: ConsumedToken, revoked: Revoked)

  sealed trait ConsumeFailure
  object ConsumeFailure {
    case object Unknown extends ConsumeFailure
    case object Used    extends ConsumeFailure
    case object Expired extends ConsumeFailure
  }
}
