package com.helio.services.googlesheets

import com.helio.domain.model.UserId
import com.helio.domain.util.Clock
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.googlesheets.{GoogleSheetsGrant, GoogleSheetsGrantRepository, GoogleSheetsGrantStateRepository, GrantStoreOutcome}
import org.slf4j.LoggerFactory

import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import scala.concurrent.{ExecutionContext, Future}
import scala.util.{Failure, Success}
import scala.util.control.NonFatal

/** The consent flow is not configured (`GOOGLE_SHEETS_REDIRECT_URI` or the Google client id/secret is missing). */
case object GoogleSheetsUnavailable

/** What the consent URL needs: the Google client and the API callback URL registered with it. */
final case class GoogleSheetsOAuthConfig(clientId: String, clientSecret: String, redirectUri: String)

/** HEL-492: the Sheets grant's consent flow, apart from HTTP. `complete` answers one of the status codes the callback
 *  redirects with (`connected`, `invalid_state`, `access_denied`, `scope_not_granted`, `no_refresh_token`, `exchange_failed`,
 *  `storage_unavailable`, `unavailable`); the callback adds `signed_out` itself, before this is reached. */
class GoogleSheetsGrantService(
    config: Option[GoogleSheetsOAuthConfig],
    states: GoogleSheetsGrantStateRepository,
    grants: GoogleSheetsGrantRepository,
    credentials: ConnectorCredentialRepository,
    tokenClient: GoogleTokenClient,
    clock: Clock
)(implicit ec: ExecutionContext) {

  private val log = LoggerFactory.getLogger(getClass)

  def available: Boolean = config.isDefined

  /** Issues a user-bound state and answers the Google consent URL: read-only scope only, offline access, forced consent
   *  (so a refresh token is returned), PKCE S256, and no `include_granted_scopes` (the token holds Sheets read and nothing else). */
  def start(userId: UserId): Future[Either[GoogleSheetsUnavailable.type, String]] =
    config match {
      case None => Future.successful(Left(GoogleSheetsUnavailable))
      case Some(c) =>
        states.issue(userId).map { issued =>
          val params = Seq(
            "client_id"             -> c.clientId,
            "redirect_uri"          -> c.redirectUri,
            "response_type"         -> "code",
            "scope"                 -> GoogleSheetsScopes.Readonly,
            "access_type"           -> "offline",
            // The user chooses the account every time: a reconnect is how they swap to one that can open a sheet.
            "prompt"                -> "select_account consent",
            "state"                 -> issued.state,
            "code_challenge"        -> issued.codeChallenge,
            "code_challenge_method" -> "S256"
          )
          Right(GoogleSheetsGrantService.AuthorizationEndpoint + "?" + params.map { case (k, v) => enc(k) + "=" + enc(v) }.mkString("&"))
        }
    }

  /** Finishes the flow for the signed-in `userId`. The state is spent first and only for that user; Google is called only
   *  after a valid state, and only when the user did not decline. */
  def complete(userId: UserId, code: Option[String], state: Option[String], error: Option[String]): Future[String] = {
    val outcome: Future[String] = state match {
      case None => Future.successful("invalid_state")
      case Some(s) =>
        states.consume(userId, s).flatMap {
          case None => Future.successful("invalid_state")
          case Some(verifier) =>
            (error, code) match {
              case (Some("access_denied"), _) => Future.successful("access_denied")
              case (Some(_), _)               => Future.successful("exchange_failed")
              case (None, None)               => Future.successful("exchange_failed")
              case (None, Some(c))            => exchangeAndStore(userId, c, verifier)
            }
        }
    }
    outcome.recover { case NonFatal(e) =>
      log.warn("Google Sheets callback failed ({})", e.getClass.getName)
      "unavailable"
    }
  }

  private def exchangeAndStore(userId: UserId, code: String, verifier: String): Future[String] =
    tokenClient.exchangeCode(code, verifier).transformWith {
      case Failure(e) =>
        log.warn("Google Sheets code exchange failed ({})", describe(e))
        Future.successful("exchange_failed")
      case Success(granted) if !GoogleSheetsScopes.acceptable(granted.scope) => Future.successful("scope_not_granted")
      case Success(granted) =>
        granted.refreshToken match {
          case None => Future.successful("no_refresh_token")
          case Some(refresh) =>
            grants
              .storeGrant(userId, refresh, granted.accessToken, granted.expiresAt(clock.now()), granted.scope.trim)
              .flatMap {
                case GrantStoreOutcome.Stored => Future.successful("connected")
                // A simultaneous first grant won; it is connected either way.
                case GrantStoreOutcome.LostRace => grants.find(userId).map(g => if (g.isDefined) "connected" else "storage_unavailable")
              }
              .recover { case e =>
                log.warn("Google Sheets grant could not be stored ({})", e.getClass.getName)
                "storage_unavailable"
              }
        }
    }

  def status(userId: UserId): Future[Option[GoogleSheetsGrant]] = grants.find(userId)

  /** HEL-2331: removes Helio's copy, then asks Google to end the access. `true` when nothing is left to end at Google. Helio's copy goes
   *  first, so a slow or failing Google can neither keep it nor fail the call; a database failure is an error and Google is not asked. */
  def disconnect(userId: UserId): Future[Boolean] = disconnect(userId, attemptsLeft = 3)

  private def disconnect(userId: UserId, attemptsLeft: Int): Future[Boolean] =
    grants.find(userId).flatMap {
      case None => Future.successful(true)
      case Some(grant) =>
        refreshTokenOf(userId, grant).flatMap { token =>
          // Only the grant whose token was read is removed, so the token sent to Google is the one of the removed grant.
          grants.removeIfRefreshCredential(userId, grant.refreshCredentialId).flatMap {
            case true                      => token.fold(Future.successful(false))(tokenClient.revoke)
            case false if attemptsLeft > 1 => disconnect(userId, attemptsLeft - 1)
            case false                     => grants.remove(userId).map(_ => false)
          }
        }
    }

  private def refreshTokenOf(userId: UserId, grant: GoogleSheetsGrant): Future[Option[String]] =
    credentials.decryptForUse(grant.refreshCredentialId, userId).recover { case NonFatal(e) =>
      log.warn("Google Sheets refresh token could not be read at disconnect ({})", e.getClass.getName)
      None
    }

  private def describe(e: Throwable): String = e match {
    case g: GoogleTokenException => s"status ${g.status}${g.errorCode.fold("")(c => s", error $c")}"
    case other                   => other.getClass.getName
  }

  private def enc(s: String): String = URLEncoder.encode(s, StandardCharsets.UTF_8)
}

object GoogleSheetsGrantService {
  val AuthorizationEndpoint: String = "https://accounts.google.com/o/oauth2/v2/auth"
}
