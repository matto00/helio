package com.helio.services.twitch

import com.helio.services.sources.{ContentSourceSupport, PinnedExchange}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model.{FormData, HttpMethods, HttpRequest, HttpResponse, Uri}
import org.apache.pekko.stream.Materializer
import org.apache.pekko.util.ByteString
import org.slf4j.LoggerFactory

import java.net.InetAddress
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try
import scala.util.control.NonFatal

/** One reply from Twitch: status, the headers (lowercased names) and the body. The body can hold tokens, so `toString` prints neither. */
final case class TwitchReply(status: Int, headers: Map[String, String], body: String) {
  override def toString: String = s"TwitchReply($status, <redacted>)"
}

/** HEL-2257 D7: every request Helio sends to Twitch, to both hosts, goes through here: [[PinnedExchange]] (egress guard, pinned address, one
 *  deadline for lookup, connect, headers and body; redirects never followed) with the body capped at 256 KB. Logs carry a request label and a
 *  status or an exception class, never a URL, header or body.
 *
 *  `authBase` and `apiBase` are constants in production. A spec replaces them through these parameters; there is deliberately no environment
 *  variable, which could send the client secret elsewhere. */
class TwitchHttp(
    val authBase: String = TwitchHttp.AuthBase,
    val apiBase: String = TwitchHttp.ApiBase,
    resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
    isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr)
)(implicit system: ActorSystem[_]) {

  private implicit val ec: ExecutionContext = system.executionContext
  private implicit val mat: Materializer    = Materializer(system)
  private val log                           = LoggerFactory.getLogger(classOf[TwitchHttp])

  /** Sends `request` within `timeout` (up to [[PinnedExchange.TeardownBound]] more to tear it down). A failure of any kind is a failed Future. */
  def send(label: String, request: HttpRequest, timeout: FiniteDuration): Future[TwitchReply] = {
    val deadline = timeout.fromNow
    PinnedExchange
      .resolve(request.uri.toString, resolveHost, isBlocked, timeout)
      .flatMap {
        case Left(_) => Future.failed(new TwitchHttp.Refused)
        case Right(address) =>
          val left = deadline.timeLeft
          if (left <= Duration.Zero) Future.failed(new PinnedExchange.DeadlinePassed)
          else PinnedExchange.apply(request, address, left)(read).answer
      }
      .map { reply =>
        log.debug("Twitch {} answered {}", label: Any, reply.status: Any)
        reply
      }
      .recoverWith { case NonFatal(e) =>
        log.warn("Twitch {} failed ({})", label: Any, e.getClass.getName: Any)
        Future.failed(e)
      }
  }

  private def read(response: HttpResponse): Future[TwitchReply] = {
    val headers = response.headers.map(h => h.lowercaseName -> h.value).toMap
    response.entity
      .withSizeLimit(TwitchHttp.MaxBodyBytes)
      .dataBytes
      .runFold(ByteString.empty)(_ ++ _)
      .map(bytes => TwitchReply(response.status.intValue, headers, bytes.utf8String))
  }

  def authUri(path: String): Uri = Uri(authBase + path)
  def apiUri(path: String, query: (String, String)*): Uri = Uri(apiBase + path).withQuery(Uri.Query(query: _*))
}

object TwitchHttp {

  val AuthBase: String = "https://id.twitch.tv"
  val ApiBase: String  = "https://api.twitch.tv"
  val MaxBodyBytes: Long = 256L * 1024L

  /** The egress guard refused the address. */
  final class Refused extends RuntimeException("the Twitch address was refused")

  def formRequest(uri: Uri, fields: (String, String)*): HttpRequest =
    HttpRequest(method = HttpMethods.POST, uri = uri, entity = FormData(fields: _*).toEntity)
}
