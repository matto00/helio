package com.helio.services.googlesheets

import com.helio.infrastructure.http.OutboundClientSettings
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model.{FormData, HttpMethods, HttpRequest, StatusCodes}
import org.apache.pekko.http.scaladsl.settings.ConnectionPoolSettings
import org.apache.pekko.http.scaladsl.unmarshalling.Unmarshal
import org.slf4j.LoggerFactory
import spray.json._

import java.time.Instant
import scala.concurrent.duration.{Deadline, DurationInt, FiniteDuration}
import scala.concurrent.{ExecutionContextExecutor, Future, Promise}
import scala.util.Try
import scala.util.control.NonFatal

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

/** The calls of the Sheets grant to Google: the code exchange and the refresh at the token endpoint, and (HEL-2331) the revoke
 *  beside it. Mirrors `OAuthRoutes`' override-hook pattern (HEL-492 D6): a spec overrides `exchangeCodeImpl` / `refreshImpl` /
 *  `revokeImpl`, or points `tokenEndpoint` at a local server to run the real HTTP code. */
class GoogleTokenClient(clientId: String, clientSecret: String, redirectUri: String, revokeTimeout: FiniteDuration = 5.seconds)(implicit
    system: ActorSystem[_]
) {

  private implicit val ec: ExecutionContextExecutor = system.executionContext

  private val log = LoggerFactory.getLogger(classOf[GoogleTokenClient])

  private val MaxRevokeReplyBytes = 4096L

  protected def tokenEndpoint: String = "https://oauth2.googleapis.com/token"

  final def exchangeCode(code: String, codeVerifier: String): Future[GoogleTokenGrant] = exchangeCodeImpl(code, codeVerifier)

  final def refresh(refreshToken: String): Future[GoogleTokenGrant] = refreshImpl(refreshToken)

  /** HEL-2331: asks Google to end the access behind `refreshToken`, which ends it for every account of this Google account that uses this
   *  client. `true` when Google confirmed or says the token is not valid any more. Never fails, and answers within `revokeTimeout`. */
  final def revoke(refreshToken: String): Future[Boolean] = revokeImpl(refreshToken)

  /** Beside the token endpoint, so a spec that points that one at a local server can't reach Google through this one. */
  private def revokeEndpoint: Option[String] =
    Some(tokenEndpoint).filter(_.endsWith("/token")).map(_.stripSuffix("/token") + "/revoke")

  protected def revokeImpl(refreshToken: String): Future[Boolean] = {
    // `None` when the access has ended, else what to log. Whichever of the reply and the time limit comes first decides.
    val outcome  = Promise[Option[String]]()
    val timer    = system.classicSystem.scheduler.scheduleOnce(revokeTimeout) { outcome.trySuccess(Some("no answer in time")); () }
    val deadline = revokeTimeout.fromNow
    Future.delegate(sendRevoke(refreshToken, deadline)).recover { case NonFatal(e) => Some(e.getClass.getName) }.foreach { sent =>
      timer.cancel()
      outcome.trySuccess(sent)
    }
    outcome.future.map { problem =>
      problem.foreach(p => log.warn("Google Sheets access could not be ended at Google ({})", p))
      problem.isEmpty
    }
  }

  /** `None` when the access has ended, else what to log: the status and Google's plain error code, never the reply. */
  private def sendRevoke(refreshToken: String, deadline: Deadline): Future[Option[String]] =
    revokeEndpoint.fold(Future.successful(Option("no revoke address"))) { address =>
      val request = HttpRequest(method = HttpMethods.POST, uri = address, entity = FormData("token" -> refreshToken).toEntity)
      Http()(system.classicSystem).singleRequest(request, settings = revokeSettings).flatMap { response =>
        // Also when the reply came after the deadline: a reply not read in time is cancelled, so it holds no connection.
        response.entity.toStrict(deadline.timeLeft.max(1.millisecond), MaxRevokeReplyBytes).map { reply =>
          val failure = GoogleTokenException(response.status.intValue, errorCodeOf(reply.data.utf8String))
          if (response.status == StatusCodes.OK || (response.status == StatusCodes.BadRequest && failure.errorCode.contains("invalid_token"))) None
          else Some(s"status ${failure.status}${failure.errorCode.fold("")(c => s", error $c")}")
        }
      }
    }

  /** A pool of its own, so a revoke that hangs holds none of the connections token refreshes use. No retries. */
  private lazy val revokeSettings: ConnectionPoolSettings = {
    val settings = OutboundClientSettings.pool(system.classicSystem)
    settings
      .withMaxRetries(0)
      .withConnectionSettings(settings.connectionSettings.withConnectingTimeout(revokeTimeout).withIdleTimeout(revokeTimeout))
  }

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
