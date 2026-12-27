package com.helio.services.twitch

import com.helio.domain.model.UserId
import com.helio.infrastructure.persistence.twitch.{PreparedTwitchTokens, TwitchGrant, TwitchGrantRepository, ValidationResult}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.pattern
import org.slf4j.LoggerFactory

import java.util.UUID
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future}
import scala.util.control.NonFatal

/** Why there is no token to read with. */
sealed trait TwitchFailure
object TwitchFailure {
  case object NotConnected extends TwitchFailure
  case object Reconnect    extends TwitchFailure
  case object Unavailable  extends TwitchFailure
}

/** A usable access token, the generation it belongs to and the account it is for. */
final case class TwitchAccess(token: String, generation: UUID, twitchUserId: String) {
  override def toString: String = "TwitchAccess(<redacted>)"
}

/** HEL-2257 D5 and D6: the one way to a user's access token. Refresh is single flight across instances (a database lease held from before the call
 *  to Twitch until the new tokens are written); a token last validated over 55 minutes ago is validated before use, one check at a time (a
 *  database claim). Nothing holds a database connection during a Twitch call. A read whose deadline passes stops waiting, but a refresh that was
 *  sent always runs on to its store. */
class TwitchTokenProvider(
    grants: TwitchGrantRepository,
    client: TwitchTokenClient,
    pollEvery: FiniteDuration = 250.millis
)(implicit system: ActorSystem[_]) {

  private implicit val ec: ExecutionContext = system.executionContext
  private val log                           = LoggerFactory.getLogger(classOf[TwitchTokenProvider])
  private val StoreAttempts                 = 3

  /** What this read has seen others doing: the lease it waits on (and the generation then), and the validation claim it waits on. */
  private final case class Waiting(lease: Option[(UUID, UUID)] = None, claim: Option[UUID] = None)

  def access(userId: UserId, deadline: Deadline): Future[Either[TwitchFailure, TwitchAccess]] =
    by(deadline)(obtain(userId, deadline, Waiting()))

  /** Twitch refused `access`: it is expired for everyone at once, then the read asks again. */
  def refused(userId: UserId, access: TwitchAccess, deadline: Deadline): Future[Either[TwitchFailure, TwitchAccess]] =
    by(deadline)(grants.expireAccess(userId, access.generation).flatMap(_ => obtain(userId, deadline, Waiting())))

  /** The caller stops waiting at its deadline; `work` (a sent refresh and its store) runs on. */
  private def by(deadline: Deadline)(work: Future[Either[TwitchFailure, TwitchAccess]]): Future[Either[TwitchFailure, TwitchAccess]] = {
    val left = deadline.timeLeft.max(Duration.Zero)
    Future.firstCompletedOf(Seq(work, pattern.after(left)(fail(TwitchFailure.Unavailable))(system)))
  }

  private def fail(failure: TwitchFailure): Future[Either[TwitchFailure, TwitchAccess]] = Future.successful(Left(failure))

  private def later(userId: UserId, deadline: Deadline, waiting: Waiting): Future[Either[TwitchFailure, TwitchAccess]] =
    pattern.after(pollEvery)(obtain(userId, deadline, waiting))(system)

  private def obtain(userId: UserId, deadline: Deadline, waiting: Waiting): Future[Either[TwitchFailure, TwitchAccess]] =
    if (deadline.isOverdue()) fail(TwitchFailure.Unavailable)
    else
      grants.find(userId).flatMap {
        case None => fail(TwitchFailure.NotConnected)
        case Some(grant) =>
          grant.refreshCredentialId match {
            case None => fail(TwitchFailure.Reconnect)
            case Some(generation) =>
              waiting.lease match {
                // The refresh waited on succeeded (or the grant was replaced): its token is used as it is.
                case Some((_, before)) if before != generation => use(userId, deadline, grant, generation, waiting)
                // The lease waited on was cleared with no new token: that refresh failed, and this read does not send another. A different lease
                // in its place (a dead holder's expired one claimed by another read) is waited on like the first.
                case Some(_) if grant.leaseId.isEmpty => fail(TwitchFailure.Unavailable)
                case _ if grant.accessExpired => refresh(userId, deadline, grant, generation, waiting)
                case _ if grant.validationFresh => use(userId, deadline, grant, generation, waiting)
                case _ => validate(userId, deadline, grant, generation, waiting)
              }
          }
      }

  private def use(userId: UserId, deadline: Deadline, grant: TwitchGrant, generation: UUID, waiting: Waiting) =
    grant.accessCredentialId
      .fold(Future.successful(Option.empty[String]))(grants.readToken(userId, _))
      .flatMap {
        case Some(token) => Future.successful(Right(TwitchAccess(token, generation, grant.twitchUserId)): Either[TwitchFailure, TwitchAccess])
        // The row vanished between reading the grant and decrypting it: the grant changed.
        case None => later(userId, deadline, waiting)
      }

  private def refresh(userId: UserId, deadline: Deadline, grant: TwitchGrant, generation: UUID, waiting: Waiting) =
    if (grant.leaseLive) later(userId, deadline, waiting.copy(lease = grant.leaseId.map(_ -> generation)))
    else {
      val lease = UUID.randomUUID()
      grants.claimRefresh(userId, generation, lease).flatMap {
        case false => later(userId, deadline, waiting)
        case true  => hold(userId, deadline, generation, lease)
      }
    }

  /** The lease holder. Its Future is not tied to the read's deadline: what was sent is stored. */
  private def hold(userId: UserId, deadline: Deadline, generation: UUID, lease: UUID): Future[Either[TwitchFailure, TwitchAccess]] = {
    def release(result: Either[TwitchFailure, TwitchAccess]) = grants.releaseRefresh(userId, lease).map(_ => result)
    val held = grants.find(userId).flatMap {
      case Some(grant) if grant.refreshCredentialId.contains(generation) =>
        grants.readToken(userId, generation).flatMap {
          // The row vanished between reading the grant and decrypting it: the grant changed, so read it again.
          case None => release(Left(TwitchFailure.Unavailable)).flatMap(_ => later(userId, deadline, Waiting()))
          case Some(refreshToken) =>
            client.refresh(refreshToken).flatMap {
              case RefreshOutcome.Unavailable => release(Left(TwitchFailure.Unavailable))
              case RefreshOutcome.Revoked =>
                grants.markReconnect(userId, generation).flatMap {
                  case true  => fail(TwitchFailure.Reconnect)
                  case false => obtain(userId, deadline, Waiting())
                }
              case RefreshOutcome.Refreshed(tokens) =>
                // A reply with no refresh token keeps the old one, stored again as a new row.
                val next = tokens.refreshToken.getOrElse(refreshToken)
                grants.prepareRefreshed(userId, tokens.accessToken, next).fold(Future.failed, store(userId, generation, _, tokens.expiresIn, StoreAttempts)).flatMap {
                  case true =>
                    grants.find(userId).map {
                      case Some(g) if g.refreshCredentialId.isDefined =>
                        Right(TwitchAccess(tokens.accessToken, g.refreshCredentialId.get, g.twitchUserId))
                      case _ => Left(TwitchFailure.NotConnected)
                    }
                  // Removed or replaced meanwhile: the new token is revoked and not used.
                  case false => client.revoke(tokens.accessToken).flatMap(_ => obtain(userId, deadline, Waiting()))
                }
            }
        }
      case _ => release(Left(TwitchFailure.Unavailable)).flatMap(_ => obtain(userId, deadline, Waiting()))
    }
    held.recoverWith { case NonFatal(e) =>
      log.warn("Twitch token refresh failed ({})", e.getClass.getName)
      release(Left(TwitchFailure.Unavailable)).recover { case NonFatal(_) => Left(TwitchFailure.Unavailable) }
    }
  }

  private def store(userId: UserId, generation: UUID, tokens: PreparedTwitchTokens, expiresIn: Long, attempts: Int): Future[Boolean] =
    grants
      .storeRefreshed(userId, generation, tokens, expiresIn)
      .recoverWith { case NonFatal(e) if attempts > 1 =>
        log.warn("Refreshed Twitch tokens could not be stored ({}); trying again", e.getClass.getName)
        store(userId, generation, tokens, expiresIn, attempts - 1)
      }

  private def validate(
      userId: UserId,
      deadline: Deadline,
      grant: TwitchGrant,
      generation: UUID,
      waiting: Waiting
  ): Future[Either[TwitchFailure, TwitchAccess]] =
    // The check this read waited on ended (or was replaced) with nothing written: Twitch did not answer it.
    if (waiting.claim.exists(c => !grant.claimId.contains(c))) fail(TwitchFailure.Unavailable)
    else if (grant.claimLive) later(userId, deadline, waiting.copy(claim = grant.claimId))
    else {
      val claim = UUID.randomUUID()
      grants.claimValidation(userId, generation, claim).flatMap {
        case false => later(userId, deadline, waiting.copy(claim = None))
        case true =>
          check(userId, claim, grant, generation).flatMap {
            case Some(ValidationResult.Unanswered) => fail(TwitchFailure.Unavailable)
            case Some(_)                           => obtain(userId, deadline, Waiting())
            // The token row vanished: the grant changed, so read it again.
            case None => later(userId, deadline, Waiting())
          }
      }
    }

  /** Makes the claimed check and releases the claim whatever its outcome. `None`: there was no token row to check. */
  private def check(userId: UserId, claim: UUID, grant: TwitchGrant, generation: UUID): Future[Option[ValidationResult]] = {
    val outcome: Future[Option[ValidationResult]] = grant.accessCredentialId
      .fold(Future.successful(Option.empty[String]))(grants.readToken(userId, _))
      .flatMap {
        case None => Future.successful(None)
        case Some(token) =>
          client.validate(token).map {
            case ValidateOutcome.Valid(v)    => Some(ValidationResult.Valid(v.login))
            case ValidateOutcome.Invalid     => Some(ValidationResult.Invalid)
            case ValidateOutcome.Unavailable => Some(ValidationResult.Unanswered)
          }
      }
    outcome
      .recover { case NonFatal(e) =>
        log.warn("Twitch token validation failed ({})", e.getClass.getName)
        Some(ValidationResult.Unanswered)
      }
      .flatMap(result => grants.finishValidation(userId, claim, generation, result.getOrElse(ValidationResult.Unanswered)).map(_ => result))
  }

  /** The background check of a grant already claimed with `claim`. A refused token leads to one refresh attempt, here. */
  def validateClaimed(userId: UserId, claim: UUID, within: FiniteDuration = 20.seconds): Future[Unit] =
    grants.find(userId).flatMap {
      case Some(grant) if grant.refreshCredentialId.isDefined && grant.claimId.contains(claim) =>
        check(userId, claim, grant, grant.refreshCredentialId.get).flatMap {
          case Some(ValidationResult.Invalid) => obtain(userId, within.fromNow, Waiting()).map(_ => ())
          case _                              => Future.successful(())
        }
      case _ => Future.successful(())
    }
}
