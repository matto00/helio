package com.helio.services.twitch

import com.helio.domain.model.UserId
import com.helio.infrastructure.persistence.auth.OAuthGrantStateStore
import com.helio.infrastructure.persistence.twitch.{NewTwitchGrant, TwitchGrant, TwitchGrantRepository}
import org.slf4j.LoggerFactory

import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import scala.concurrent.{ExecutionContext, Future}
import scala.util.control.NonFatal

/** The consent flow is not configured. */
case object TwitchUnavailable

/** What the consent URL needs. */
final case class TwitchOAuthConfig(clientId: String, redirectUri: String)

/** HEL-2257 D4: connecting, reading and removing a user's Twitch grant, apart from HTTP. `complete` answers one of the status codes the callback
 *  redirects with (`connected`, `invalid_state`, `access_denied`, `scope_not_granted`, `exchange_failed`, `storage_unavailable`,
 *  `unavailable`); the callback adds `signed_out` itself. */
class TwitchGrantService(
    config: Option[TwitchOAuthConfig],
    states: OAuthGrantStateStore,
    grants: TwitchGrantRepository,
    client: TwitchTokenClient
)(implicit ec: ExecutionContext) {

  private val log = LoggerFactory.getLogger(getClass)

  def available: Boolean = config.isDefined

  /** A user-bound state and the Twitch consent URL: the one scope, PKCE S256, and `force_verify` so the user sees which account they connect. */
  def start(userId: UserId): Future[Either[TwitchUnavailable.type, String]] =
    config match {
      case None => Future.successful(Left(TwitchUnavailable))
      case Some(c) =>
        states.issue(userId).map { issued =>
          val params = Seq(
            "client_id"             -> c.clientId,
            "redirect_uri"          -> c.redirectUri,
            "response_type"         -> "code",
            "scope"                 -> TwitchGrantService.Scope,
            "state"                 -> issued.state,
            "code_challenge"        -> issued.codeChallenge,
            "code_challenge_method" -> "S256",
            "force_verify"          -> "true"
          )
          Right(TwitchGrantService.AuthorizationEndpoint + "?" + params.map { case (k, v) => enc(k) + "=" + enc(v) }.mkString("&"))
        }
    }

  /** The state is spent first and only for that user; Twitch is called only after a valid state, and only when the user did not decline. */
  def complete(userId: UserId, code: Option[String], state: Option[String], error: Option[String]): Future[String] = {
    val outcome: Future[String] = state match {
      case None => Future.successful("invalid_state")
      case Some(s) =>
        states.consume(userId, s).flatMap {
          case None => Future.successful("invalid_state")
          case Some(verifier) =>
            (error, code) match {
              case (Some("access_denied"), _) => Future.successful("access_denied")
              case (None, Some(c))            => exchangeAndStore(userId, c, verifier)
              case _                          => Future.successful("exchange_failed")
            }
        }
    }
    outcome.recover { case NonFatal(e) =>
      log.warn("Twitch callback failed ({})", e.getClass.getName)
      "unavailable"
    }
  }

  private def exchangeAndStore(userId: UserId, code: String, verifier: String): Future[String] =
    client.exchange(code, verifier).flatMap {
      case None => Future.successful("exchange_failed")
      case Some(tokens) =>
        client.validate(tokens.accessToken).flatMap {
          case ValidateOutcome.Valid(v) if !config.exists(_.clientId == v.clientId) => Future.successful("exchange_failed")
          case ValidateOutcome.Valid(v) if !v.scopes.contains(TwitchGrantService.Scope) => Future.successful("scope_not_granted")
          case ValidateOutcome.Valid(v) =>
            val grant = NewTwitchGrant(v.userId, v.login, v.scopes.sorted.mkString(" "), tokens.refreshToken.getOrElse(""), tokens.accessToken, tokens.expiresIn)
            grants.store(userId, grant).map(_ => "connected").recover { case NonFatal(e) =>
              log.warn("Twitch grant could not be stored ({})", e.getClass.getName)
              "storage_unavailable"
            }
          case _ => Future.successful("exchange_failed")
        }
    }

  def status(userId: UserId): Future[Option[TwitchGrant]] = grants.find(userId)

  /** Deletes the grant and both credentials, then asks Twitch to revoke the access token; succeeds whether or not Twitch can be reached. */
  def disconnect(userId: UserId): Future[Unit] =
    grants.find(userId).flatMap {
      case None => Future.successful(())
      case Some(grant) =>
        grant.accessCredentialId
          .fold(Future.successful(Option.empty[String]))(grants.readToken(userId, _))
          // A token that cannot be read cannot be revoked; the grant is still removed.
          .recover { case NonFatal(_) => None }
          .flatMap(token => grants.remove(userId).flatMap(_ => token.fold(Future.successful(()))(client.revoke)))
    }

  private def enc(s: String): String = URLEncoder.encode(s, StandardCharsets.UTF_8)
}

object TwitchGrantService {
  val AuthorizationEndpoint: String = "https://id.twitch.tv/oauth2/authorize"
  val Scope: String                 = "moderator:read:followers"
}
