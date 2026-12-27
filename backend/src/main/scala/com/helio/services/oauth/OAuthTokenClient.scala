package com.helio.services.oauth

import com.helio.domain.connectors.{ClientCredentialsRules, ClientCredentialsSettings, OAuthTokenMessages, RestResponseReads}
import com.helio.services.sources.PinnedExchange
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers.{Accept, Authorization, BasicHttpCredentials}
import org.apache.pekko.stream.Materializer
import org.apache.pekko.stream.scaladsl.Sink
import org.slf4j.LoggerFactory
import spray.json._

import java.net.{InetAddress, URI, URLEncoder}
import java.nio.charset.StandardCharsets.UTF_8
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future, Promise}
import scala.util.{Failure, Success, Try}

/** A token a token URL issued, with how long it lives from when the request was sent. */
final case class FetchedToken(accessToken: String, lifetime: FiniteDuration) {
  override def toString: String = s"FetchedToken(<redacted>,$lifetime)"
}

/** HEL-595 D2: the one client-credentials token request. It goes through [[PinnedExchange]] (egress guard, pinned address, one deadline,
 *  redirects never followed), and the caller is answered within `timeout` whatever the exchange does. Every `Left` is a fixed
 *  [[OAuthTokenMessages]] text: nothing of the reply is returned or logged, since a token endpoint can echo the secret. */
final class OAuthTokenClient(
    resolveHost: String => Try[Array[InetAddress]],
    isBlocked: (String, InetAddress) => Boolean,
    allowedSchemes: Set[String] = ClientCredentialsRules.HttpsOnly,
    timeout: FiniteDuration = OAuthTokenClient.Timeout
)(implicit system: ActorSystem[_]) {

  import OAuthTokenClient._

  private val log = LoggerFactory.getLogger(classOf[OAuthTokenClient])

  private implicit val ec: ExecutionContext = system.executionContext
  private implicit val mat: Materializer    = Materializer(system)

  def fetch(connectorId: String, settings: ClientCredentialsSettings, secret: String): Future[Either[String, FetchedToken]] = {
    val host   = Try(new URI(settings.tokenUrl).getHost).toOption.flatMap(Option(_)).getOrElse("-")
    val result = Promise[Either[String, FetchedToken]]()
    def failed(message: String, cause: String): Either[String, FetchedToken] = {
      log.warn(s"OAuth token request failed: connector=$connectorId host=$host $cause")
      Left(message)
    }
    val timer = system.classicSystem.scheduler.scheduleOnce(timeout) {
      if (!result.isCompleted && result.trySuccess(Left(OAuthTokenMessages.Unavailable)))
        log.warn(s"OAuth token request failed: connector=$connectorId host=$host deadline")
    }
    send(settings, secret)
      .map {
        case Right(token)          => Right(token)
        case Left((message, why))  => if (result.isCompleted) Left(message) else failed(message, why)
      }
      .recover { case e => if (result.isCompleted) Left(OAuthTokenMessages.Unavailable) else failed(OAuthTokenMessages.Unavailable, s"exception=${e.getClass.getName}") }
      .foreach { outcome => timer.cancel(); result.trySuccess(outcome); () }
    result.future
  }

  /** `Left` is the message and what to log of the cause (a status or an exception class, never reply text). */
  private def send(settings: ClientCredentialsSettings, secret: String): Future[Either[(String, String), FetchedToken]] = {
    val url = settings.tokenUrl
    if (!Try(new URI(url).getScheme.toLowerCase).toOption.exists(allowedSchemes))
      Future.successful(Left(OAuthTokenMessages.EgressRefused -> "scheme"))
    else {
      // `PinnedExchange.resolve` answers one text for a refused and an unresolvable host; remembering a refusal keeps them apart.
      val refused = new AtomicBoolean(false)
      val blocked = (host: String, address: InetAddress) => {
        val no = isBlocked(host, address)
        if (no) refused.set(true)
        no
      }
      val started = System.nanoTime()
      PinnedExchange.resolve(url, resolveHost, blocked, timeout).flatMap {
        case Left(_) =>
          Future.successful(Left(if (refused.get) OAuthTokenMessages.EgressRefused -> "egress" else OAuthTokenMessages.Unavailable -> "no address"))
        case Right(address) =>
          val left = (timeout - (System.nanoTime() - started).nanos).max(1.millis)
          PinnedExchange(request(settings, secret), address, left)(read(_, left)).answer
      }
    }
  }

  private def request(settings: ClientCredentialsSettings, secret: String): HttpRequest = {
    val grant  = Vector("grant_type" -> "client_credentials") ++ settings.scope.map("scope" -> _)
    val inBody = settings.clientAuth == ClientCredentialsSettings.Body
    val fields = if (inBody) grant ++ Vector("client_id" -> settings.clientId, "client_secret" -> secret) else grant
    val auth   = if (inBody) Nil else List(Authorization(BasicHttpCredentials(basicToken(settings.clientId, secret))))
    HttpRequest(
      method = HttpMethods.POST,
      uri = Uri(settings.tokenUrl),
      headers = Accept(MediaTypes.`application/json`) :: auth,
      entity = FormData(fields: _*).toEntity(HttpCharsets.`UTF-8`)
    )
  }

  private def read(response: HttpResponse, within: FiniteDuration): Future[Either[(String, String), FetchedToken]] = {
    val code = response.status.intValue()
    val why  = s"status=$code"
    if (code == 429 || code >= 500 || code < 200) {
      response.entity.dataBytes.runWith(Sink.cancelled)
      Future.successful(Left(OAuthTokenMessages.Unavailable -> why))
    } else
      response.entity.toStrict(within, MaxReplyBytes)
        .map(e => Option(e.data.utf8String))
        .recover { case e if RestResponseReads.isBodyTooLarge(e) => None }
        .map {
          case body if code < 300 => body.flatMap(token).toRight(OAuthTokenMessages.Unusable -> why)
          case body               => Left(refusal(code, body) -> why)
        }
  }
}

object OAuthTokenClient {

  /** The whole call, lookup included. */
  val Timeout: FiniteDuration = 8.seconds

  private val MaxReplyBytes   = 64L * 1024L
  private val MaxTokenChars   = 16384
  private val DefaultLifetime = 5.minutes
  private val MaxLifetime     = 24.hours

  private def formEncode(s: String): String = URLEncoder.encode(s, "UTF-8")

  /** RFC 6749 section 2.3.1: id and secret are form-encoded before they are joined; the result is base64 for the `Basic` header. */
  def basicToken(clientId: String, secret: String): String = {
    val joined = s"${formEncode(clientId)}:${formEncode(secret)}"
    Base64.getEncoder.encodeToString(joined.getBytes(UTF_8))
  }

  private def parsed(body: String): Option[JsObject] = Try(body.parseJson).toOption.collect { case o: JsObject => o }

  private def token(body: String): Option[FetchedToken] =
    parsed(body).flatMap { o =>
      val bearer = o.fields.get("token_type") match {
        case None | Some(JsNull) => true
        case Some(JsString(t))   => t.equalsIgnoreCase("bearer")
        case Some(_)             => false
      }
      o.fields.get("access_token").collect {
        case JsString(t) if bearer && t.nonEmpty && t.length <= MaxTokenChars && t.forall(c => c > ' ' && c <= '~') =>
          FetchedToken(t, lifetime(o.fields.get("expires_in")))
      }
    }

  /** `expires_in` as a number or a numeric string; missing, not positive or unreadable reads as five minutes, and a day is the most. */
  private def lifetime(raw: Option[JsValue]): FiniteDuration = {
    val seconds: Option[BigDecimal] = raw match {
      case Some(JsNumber(n))                     => Some(n)
      case Some(JsString(s)) if s.length <= 32 => Try(BigDecimal(s.trim)).toOption
      case _                                     => None
    }
    seconds match {
      case Some(n) if n >= BigDecimal(MaxLifetime.toSeconds) => MaxLifetime
      case Some(n) if n > 0                                 => n.toLong.max(1L).seconds
      case _                                                => DefaultLifetime
    }
  }

  /** The `error` code is only compared with RFC 6749 section 5.2's; no text of the reply is kept. */
  private def refusal(code: Int, body: Option[String]): String = {
    val error = body.flatMap(parsed).flatMap(_.fields.get("error")).collect { case JsString(s) => s }
    error match {
      case Some("invalid_client")                                       => OAuthTokenMessages.Refused
      case Some("invalid_scope")                                        => OAuthTokenMessages.ScopeRefused
      case Some("unauthorized_client" | "unsupported_grant_type")       => OAuthTokenMessages.GrantNotAllowed
      case _ if code == 401                                             => OAuthTokenMessages.Refused
      case _                                                            => OAuthTokenMessages.status(code)
    }
  }
}
