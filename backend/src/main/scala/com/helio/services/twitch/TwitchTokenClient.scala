package com.helio.services.twitch

import org.apache.pekko.http.scaladsl.model.HttpRequest
import org.apache.pekko.http.scaladsl.model.headers.RawHeader
import spray.json._

import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try
import scala.util.control.NonFatal

/** Tokens from a code exchange or a refresh. `toString` never prints them. */
final case class TwitchTokens(accessToken: String, refreshToken: Option[String], expiresIn: Long) {
  override def toString: String = "TwitchTokens(<redacted>)"
}

/** What `/oauth2/validate` says about a good token. */
final case class TwitchValidation(clientId: String, userId: String, login: String, scopes: Vector[String])

sealed trait RefreshOutcome
object RefreshOutcome {
  final case class Refreshed(tokens: TwitchTokens) extends RefreshOutcome
  /** Twitch's documented invalid-refresh-token answer. */
  case object Revoked extends RefreshOutcome
  /** Anything else: the grant is kept. */
  case object Unavailable extends RefreshOutcome
}

sealed trait ValidateOutcome
object ValidateOutcome {
  final case class Valid(validation: TwitchValidation) extends ValidateOutcome
  /** Twitch's documented invalid-token `401`. */
  case object Invalid     extends ValidateOutcome
  case object Unavailable extends ValidateOutcome
}

/** HEL-2257 D4-D6: the four calls to `id.twitch.tv`. No method logs, throws or returns a reply's text. */
class TwitchTokenClient(http: TwitchHttp, clientId: String, clientSecret: String, redirectUri: String)(implicit ec: ExecutionContext) {

  import TwitchTokenClient._

  /** `None` for any failure. */
  def exchange(code: String, codeVerifier: String): Future[Option[TwitchTokens]] =
    send("exchange", token(
      "client_id" -> clientId, "client_secret" -> clientSecret, "code" -> code, "grant_type" -> "authorization_code",
      "redirect_uri" -> redirectUri, "code_verifier" -> codeVerifier
    ), TokenTimeout)
      .map(reply => if (reply.status == 200) parseTokens(reply.body).filter(_.refreshToken.isDefined) else None)
      .recover { case NonFatal(_) => None }

  def refresh(refreshToken: String): Future[RefreshOutcome] =
    send("refresh", token("client_id" -> clientId, "client_secret" -> clientSecret, "grant_type" -> "refresh_token", "refresh_token" -> refreshToken), TokenTimeout)
      .map { reply =>
        if (reply.status == 200) parseTokens(reply.body).fold[RefreshOutcome](RefreshOutcome.Unavailable)(RefreshOutcome.Refreshed(_))
        else if ((reply.status == 400 || reply.status == 401) && message(reply.body).contains(InvalidRefreshToken)) RefreshOutcome.Revoked
        else RefreshOutcome.Unavailable
      }
      .recover { case NonFatal(_) => RefreshOutcome.Unavailable }

  def validate(accessToken: String): Future[ValidateOutcome] =
    send("validate", HttpRequest(uri = http.authUri("/oauth2/validate")).addHeader(RawHeader("Authorization", "OAuth " + accessToken)), CheckTimeout)
      .map { reply =>
        if (reply.status == 200) parseValidation(reply.body).fold[ValidateOutcome](ValidateOutcome.Unavailable)(ValidateOutcome.Valid(_))
        else if (reply.status == 401 && message(reply.body).contains(InvalidAccessToken)) ValidateOutcome.Invalid
        else ValidateOutcome.Unavailable
      }
      .recover { case NonFatal(_) => ValidateOutcome.Unavailable }

  /** Best effort: the answer is not read. */
  def revoke(accessToken: String): Future[Unit] =
    send("revoke", TwitchHttp.formRequest(http.authUri("/oauth2/revoke"), "client_id" -> clientId, "token" -> accessToken), CheckTimeout)
      .map(_ => ())
      .recover { case NonFatal(_) => () }

  private def token(fields: (String, String)*): HttpRequest = TwitchHttp.formRequest(http.authUri("/oauth2/token"), fields: _*)

  private def send(label: String, request: HttpRequest, timeout: FiniteDuration): Future[TwitchReply] = http.send(label, request, timeout)
}

object TwitchTokenClient {

  /** Lookup and request of an exchange or refresh; with the teardown bound a refresh ends inside 15 s of its 30 s lease. */
  val TokenTimeout: FiniteDuration = 10.seconds
  val CheckTimeout: FiniteDuration = 5.seconds

  private val InvalidRefreshToken = "Invalid refresh token"
  private val InvalidAccessToken  = "invalid access token"

  private def fields(body: String): Map[String, JsValue] = Try(body.parseJson.asJsObject.fields).getOrElse(Map.empty)

  private def string(f: Map[String, JsValue], name: String): Option[String] = f.get(name).collect { case JsString(s) if s.nonEmpty => s }

  private def message(body: String): Option[String] = string(fields(body), "message")

  private def parseTokens(body: String): Option[TwitchTokens] = {
    val f = fields(body)
    for {
      access    <- string(f, "access_token")
      expiresIn <- f.get("expires_in").collect { case JsNumber(n) => math.max(0L, math.min(n.toLong, 86400L)) }
    } yield TwitchTokens(access, string(f, "refresh_token"), expiresIn)
  }

  private def parseValidation(body: String): Option[TwitchValidation] = {
    val f = fields(body)
    for {
      clientId <- string(f, "client_id")
      userId   <- string(f, "user_id")
      login    <- string(f, "login")
    } yield {
      // Twitch's examples give the scopes as an array in one place and a string in another.
      val scopes = f.get("scopes") match {
        case Some(JsArray(values)) => values.collect { case JsString(s) => s }
        case Some(JsString(text))  => text.split(' ').toVector.filter(_.nonEmpty)
        case _                     => Vector.empty
      }
      TwitchValidation(clientId, userId, login, scopes)
    }
  }
}
