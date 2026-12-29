package com.helio.services.oauth

import com.helio.domain.connectors.OAuthTokenMessages
import spray.json._

import scala.concurrent.duration._
import scala.util.Try

/** The tokens of one authorization-code exchange or refresh. `lifetime` is `None` when the provider names none. */
final case class SignInTokens(accessToken: String, refreshToken: Option[String], lifetime: Option[FiniteDuration]) {
  override def toString: String = s"SignInTokens(<redacted>,$lifetime)"
}

/** HEL-2275 D5: why there are no tokens. Every message is fixed. */
sealed trait SignInTokenFailure
object SignInTokenFailure {
  /** The provider says the refresh token (or the code) is no good: the sign-in is gone. */
  case object Ended extends SignInTokenFailure
  final case class Failed(message: String) extends SignInTokenFailure
}

/** HEL-2275 D5: what a token URL's reply to an `authorization_code` or `refresh_token` grant means. Unlike the client credentials grant, a
 *  missing lifetime is not guessed (several providers issue tokens that do not expire and say nothing). Only the `error` code is compared;
 *  no text of a reply is kept. */
private[oauth] object SignInTokenReplies {

  private val MaxTokenChars = 16384
  /** Ten years: far past any real token, and small enough that the arithmetic and the database's interval cannot overflow. */
  private val MaxLifetime   = 3650.days

  private def parsed(body: String): Option[JsObject] = Try(body.parseJson).toOption.collect { case o: JsObject => o }

  private def errorOf(o: JsObject): Option[String] = o.fields.get("error").collect { case JsString(s) => s }

  private def usable(t: String): Boolean = t.nonEmpty && t.length <= MaxTokenChars && t.forall(c => c > ' ' && c <= '~')

  /** `code` is below 500 and not 429; `body` is `None` when the reply was too large to read. */
  def read(code: Int, body: Option[String]): Either[SignInTokenFailure, SignInTokens] = {
    val json  = body.flatMap(parsed)
    val error = json.flatMap(errorOf)
    if (error.exists(e => e == "invalid_grant" || e == "bad_refresh_token")) Left(SignInTokenFailure.Ended)
    else if (code >= 300) Left(SignInTokenFailure.Failed(refusal(code, error)))
    else json.flatMap(tokens).toRight(SignInTokenFailure.Failed(OAuthTokenMessages.Unusable))
  }

  private def refusal(code: Int, error: Option[String]): String = error match {
    case Some("invalid_client")                                 => OAuthTokenMessages.Refused
    case Some("invalid_scope")                                  => OAuthTokenMessages.ScopeRefused
    case Some("unauthorized_client" | "unsupported_grant_type") => OAuthTokenMessages.ClientNotAllowed
    case _ if code == 401                                       => OAuthTokenMessages.Refused
    case _                                                      => OAuthTokenMessages.status(code)
  }

  private def tokens(o: JsObject): Option[SignInTokens] = {
    val bearer = o.fields.get("token_type") match {
      case None | Some(JsNull) => true
      case Some(JsString(t))   => t.equalsIgnoreCase("bearer")
      case Some(_)             => false
    }
    val refresh: Option[Option[String]] = o.fields.get("refresh_token") match {
      case None | Some(JsNull) => Some(None)
      case Some(JsString(t))   => Some(Some(t)).filter(_ => usable(t))
      case Some(_)             => None
    }
    for {
      access <- o.fields.get("access_token").collect { case JsString(t) if bearer && usable(t) => t }
      next   <- refresh
    } yield SignInTokens(access, next, lifetime(o.fields.get("expires_in")))
  }

  /** `expires_in` as a number or a numeric string; missing, unreadable or not positive is no known lifetime. */
  private def lifetime(raw: Option[JsValue]): Option[FiniteDuration] = {
    val seconds: Option[BigDecimal] = raw match {
      case Some(JsNumber(n))                   => Some(n)
      case Some(JsString(s)) if s.length <= 32 => Try(BigDecimal(s.trim)).toOption
      case _                                   => None
    }
    seconds.filter(_ > 0).map(n => if (n >= BigDecimal(MaxLifetime.toSeconds)) MaxLifetime else n.toLong.max(1L).seconds)
  }
}
