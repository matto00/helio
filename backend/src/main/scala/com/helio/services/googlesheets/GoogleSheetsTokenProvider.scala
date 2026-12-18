package com.helio.services.googlesheets

import com.helio.domain.model.UserId
import com.helio.domain.util.Clock
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.googlesheets.{GoogleSheetsGrant, GoogleSheetsGrantRepository}
import org.slf4j.LoggerFactory

import scala.concurrent.{ExecutionContext, Future}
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
