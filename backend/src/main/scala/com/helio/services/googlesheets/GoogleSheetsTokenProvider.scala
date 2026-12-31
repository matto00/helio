package com.helio.services.googlesheets

import com.helio.domain.model.UserId
import com.helio.domain.util.Clock
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.googlesheets.{GoogleSheetsGrant, GoogleSheetsGrantRepository}
import org.slf4j.LoggerFactory

import java.util.concurrent.ConcurrentHashMap
import scala.concurrent.{ExecutionContext, Future, Promise}
import scala.util.{Failure, Success}
import scala.util.control.NonFatal

sealed trait GoogleSheetsTokenError
object GoogleSheetsTokenError {
  /** The user has no Sheets grant. */
  case object NotConnected            extends GoogleSheetsTokenError
  /** Google revoked the grant (`invalid_grant`); it has been removed and the user must connect again. */
  case object ReauthorizationRequired extends GoogleSheetsTokenError
  /** Google, the database or the key store failed; the grant is untouched and a retry may work. */
  case object Unavailable             extends GoogleSheetsTokenError
}

/** HEL-492 D7: the seam the Sheets connector (HEL-504) reads through. Returns the stored access token while it is valid for
 *  more than [[SkewSeconds]]; otherwise refreshes it with the stored refresh token, stores the result and returns it. The
 *  refresh stores through the grant repository's row lock, so concurrent refreshes and re-grants never leave an orphan
 *  credential. Nothing here logs more than an exception class: a token must not reach a log line. */
class GoogleSheetsTokenProvider(
    grants: GoogleSheetsGrantRepository,
    credentials: ConnectorCredentialRepository,
    client: GoogleTokenClient,
    clock: Clock
)(implicit ec: ExecutionContext) {

  private val log = LoggerFactory.getLogger(getClass)

  def accessTokenFor(userId: UserId): Future[Either[GoogleSheetsTokenError, String]] =
    grants.find(userId).flatMap {
      case None => Future.successful(Left(GoogleSheetsTokenError.NotConnected))
      case Some(grant) =>
        storedIfFresh(userId, grant).flatMap {
          case Some(token) => Future.successful(Right(token))
          case None        => refresh(userId, grant)
        }
    }.recover { case NonFatal(e) =>
      log.warn("Google Sheets access token lookup failed ({})", e.getClass.getName)
      Left(GoogleSheetsTokenError.Unavailable)
    }

  /** The check of a refused token in flight for each user of this server. */
  private val checks = new ConcurrentHashMap[UserId, Future[Unit]]()

  /** HEL-2293: Google answered `401` to `accessToken`. If the grant still holds exactly that token, it is refreshed now rather than in up to an
   *  hour: `invalid_grant` removes the grant as on any refresh, so a revoked one stops reading as connected. A token that has been replaced
   *  (a reconnect, another refresh) leaves the grant alone. One check runs at a time per user in this server: a call made while one runs joins it
   *  and starts nothing. HEL-2331: it refreshes at most once in 10 minutes, on all instances together and whatever the refresh's outcome
   *  (`claimRefusalCheck`), so a grant stored or refreshed more recently is not checked yet. */
  def refused(userId: UserId, accessToken: String): Future[Unit] = {
    val check = Promise[Unit]()
    Option(checks.putIfAbsent(userId, check.future)).getOrElse {
      // `delegate`, so a throw ends the check too: whatever happens, this server does not keep a finished check.
      Future.delegate(refreshIfStillStored(userId, accessToken))
        .recover { case NonFatal(e) => log.warn("Google Sheets refused token check failed ({})", e.getClass.getName) }
        .onComplete { outcome =>
          checks.remove(userId, check.future)
          check.complete(outcome)
        }
      check.future
    }
  }

  private def refreshIfStillStored(userId: UserId, accessToken: String): Future[Unit] =
    grants.find(userId).flatMap {
      case Some(grant) =>
        grant.accessCredentialId.fold(Future.unit) { stored =>
          credentials.decryptForUse(stored, userId).flatMap {
            // Claimed before Google is asked, so a refresh that fails or dies with its instance counts too.
            case Some(`accessToken`) =>
              grants.claimRefusalCheck(userId, stored).flatMap {
                case true  => refresh(userId, grant).map(_ => ())
                case false => Future.unit
              }
            case _ => Future.unit
          }
        }
      case None => Future.unit
    }

  private def storedIfFresh(userId: UserId, grant: GoogleSheetsGrant): Future[Option[String]] = {
    val fresh = grant.accessExpiresAt.exists(_.isAfter(clock.now().plusSeconds(SkewSeconds)))
    (grant.accessCredentialId.filter(_ => fresh)) match {
      case Some(id) => credentials.decryptForUse(id, userId)
      case None     => Future.successful(None)
    }
  }

  private def refresh(userId: UserId, grant: GoogleSheetsGrant): Future[Either[GoogleSheetsTokenError, String]] =
    credentials.decryptForUse(grant.refreshCredentialId, userId).flatMap {
      case None => Future.successful(Left(GoogleSheetsTokenError.NotConnected))
      case Some(refreshToken) =>
        client.refresh(refreshToken).transformWith {
          case Success(fresh) =>
            grants
              .storeRefreshed(userId, grant.refreshCredentialId, fresh.accessToken, fresh.expiresAt(clock.now()), fresh.refreshToken)
              .map(_ => Right(fresh.accessToken))
          case Failure(e: GoogleTokenException) if e.isInvalidGrant =>
            grants.removeIfRefreshCredential(userId, grant.refreshCredentialId).map(_ => Left(GoogleSheetsTokenError.ReauthorizationRequired))
          case Failure(e) =>
            log.warn("Google Sheets token refresh failed ({})", e.getClass.getName)
            Future.successful(Left(GoogleSheetsTokenError.Unavailable))
        }
    }

  private val SkewSeconds = GoogleSheetsTokenProvider.SkewSeconds
}

object GoogleSheetsTokenProvider {
  /** A stored access token that expires within this many seconds is refreshed before it is handed out. */
  val SkewSeconds: Long = 60L
}
