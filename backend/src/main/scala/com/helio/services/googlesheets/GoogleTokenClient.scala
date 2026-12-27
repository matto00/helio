package com.helio.services.googlesheets

import com.helio.infrastructure.http.OutboundClientSettings
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model.{FormData, HttpMethods, HttpRequest}
import org.apache.pekko.http.scaladsl.unmarshalling.Unmarshal
import spray.json._

import java.time.Instant
import scala.concurrent.{ExecutionContextExecutor, Future}
import scala.util.Try

/** Google's answer to a code exchange or a refresh. Holds tokens, so `toString` never prints them (HEL-492 D6/D8). */
final case class GoogleTokenGrant(accessToken: String, refreshToken: Option[String], expiresIn: Long, scope: String) {

  /** When the access token stops being valid, from `now`; a negative or absurd `expires_in` is clamped to 0 .. 1 day. */
  def expiresAt(now: Instant): Instant = now.plusSeconds(math.max(0L, math.min(expiresIn, 86400L)))

  override def toString: String = "GoogleTokenGrant(<redacted>)"
}

/** A failed Google token request: the HTTP status and Google's `error` code only. The message is built from those two
 *  values (the code only when it is a plain `[a-z_]` token), never from the response body, so no exception and no log line
 *  can carry response text (HEL-492 C4). */
final class GoogleTokenException private (val status: Int, val errorCode: Option[String], message: String) extends RuntimeException(message) {

  /** Google revoked or expired the refresh token: the grant is gone for good. */
  def isInvalidGrant: Boolean = errorCode.contains("invalid_grant")
}

object GoogleTokenException {

  private val PlainCode = "^[a-z_]{1,64}$".r

  def apply(status: Int, errorCode: Option[String]): GoogleTokenException = {
    val safe = errorCode.filter(c => PlainCode.matches(c))
    new GoogleTokenException(status, safe, s"Google token request failed: status $status" + safe.fold("")(c => s", error $c"))
  }

  /** The response could not be understood (not JSON, or no `access_token`). Fixed text, no cause. */
  def unparseable(status: Int): GoogleTokenException =
    new GoogleTokenException(status, None, s"Google token response was not understood: status $status")
}

/** The two legs of the Sheets grant that talk to Google's token endpoint: the code exchange and the refresh. Mirrors
 *  `OAuthRoutes`' override-hook pattern (HEL-492 D6): a spec overrides `exchangeCodeImpl` / `refreshImpl`, or points
 *  `tokenEndpoint` at a local server to run the real HTTP code. */
class GoogleTokenClient(clientId: String, clientSecret: String, redirectUri: String)(implicit system: ActorSystem[_]) {

  private implicit val ec: ExecutionContextExecutor = system.executionContext

  protected def tokenEndpoint: String = "https://oauth2.googleapis.com/token"

  final def exchangeCode(code: String, codeVerifier: String): Future[GoogleTokenGrant] = exchangeCodeImpl(code, codeVerifier)

  final def refresh(refreshToken: String): Future[GoogleTokenGrant] = refreshImpl(refreshToken)

  protected def exchangeCodeImpl(code: String, codeVerifier: String): Future[GoogleTokenGrant] =
    post(
      "grant_type"    -> "authorization_code",
      "code"          -> code,
      "code_verifier" -> codeVerifier,
      "client_id"     -> clientId,
      "client_secret" -> clientSecret,
      "redirect_uri"  -> redirectUri
    )

  protected def refreshImpl(refreshToken: String): Future[GoogleTokenGrant] =
    post(
      "grant_type"    -> "refresh_token",
      "refresh_token" -> refreshToken,
      "client_id"     -> clientId,
      "client_secret" -> clientSecret
    )

  private def post(fields: (String, String)*): Future[GoogleTokenGrant] = {
    val request = HttpRequest(method = HttpMethods.POST, uri = tokenEndpoint, entity = FormData(fields: _*).toEntity)
    Http()(system.classicSystem).singleRequest(request, settings = OutboundClientSettings.pool(system.classicSystem)).flatMap { response =>
      Unmarshal(response.entity).to[String].flatMap { body =>
        val status = response.status.intValue
        if (response.status.isSuccess()) parseGrant(body).fold[Future[GoogleTokenGrant]](Future.failed(GoogleTokenException.unparseable(status)))(Future.successful)
        else Future.failed(GoogleTokenException(status, errorCodeOf(body)))
      }
    }
  }

  private def errorCodeOf(body: String): Option[String] =
    Try(body.parseJson.asJsObject.fields.get("error")).toOption.flatten.collect { case JsString(code) => code }

  /** `None` for anything but a JSON object with a string `access_token`; the parse errors (which can quote the body) are dropped. */
  private def parseGrant(body: String): Option[GoogleTokenGrant] =
    Try(body.parseJson.asJsObject.fields).toOption.flatMap { f =>
      f.get("access_token").collect { case JsString(access) =>
        GoogleTokenGrant(
          accessToken  = access,
          refreshToken = f.get("refresh_token").collect { case JsString(r) if r.nonEmpty => r },
          expiresIn    = f.get("expires_in").collect { case JsNumber(n) => n.toLong }.getOrElse(3600L),
          scope        = f.get("scope").collect { case JsString(s) => s }.getOrElse("")
        )
      }
    }
}
