package com.helio.domain.connectors

import com.helio.services.sources.ContentSourceSupport
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model.{HttpHeader, HttpRequest}
import org.apache.pekko.stream.Materializer
import org.slf4j.LoggerFactory

import java.net.InetAddress
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try
import scala.util.control.NonFatal

/** HEL-564 D3: a guarded GET of raw bytes, for the object-storage clients. The same egress guard the REST and URL fetches use runs first
 *  (`validateAndResolve`: scheme, host charset, every resolved address checked) and the connection is pinned to the validated address. Then:
 *
 *  - only a 2xx is a body: a 3xx is a failure and is never followed (Pekko's client does not follow it, and `isSuccess` is true for 3xx, so the
 *    code is checked explicitly);
 *  - a non-2xx body is drained and discarded (it is never used or returned, and could quote a credential);
 *  - the body is read with `toStrict(timeout, maxBytes)`, so a declared Content-Length over the cap and a streamed body that passes it both fail
 *    WHILE reading, never after buffering the whole body.
 *
 *  Every failure is a typed value: no exception text, URL or header ever reaches a caller's message. */
final class GuardedObjectFetch(
    resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
    isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr)
)(implicit system: ActorSystem[_]) {

  import GuardedObjectFetch.Failure

  private implicit val ec: ExecutionContext = system.executionContext
  private implicit val mat: Materializer    = Materializer(system)
  private val log                           = LoggerFactory.getLogger(classOf[GuardedObjectFetch])

  def get(url: String, headers: List[HttpHeader], maxBytes: Long, timeout: FiniteDuration): Future[Either[Failure, Array[Byte]]] =
    ContentSourceSupport.validateAndResolve(url, resolveHost, isBlocked) match {
      case Left(_) => Future.successful(Left(Failure.Blocked))
      case Right(pinned) =>
        Http(system.classicSystem)
          .singleRequest(HttpRequest(uri = url, headers = headers), settings = ContentSourceSupport.pinnedPoolSettings(pinned))
          .flatMap { response =>
            val code = response.status.intValue()
            if (code >= 200 && code < 300)
              response.entity.toStrict(timeout, maxBytes).map(e => Right(e.data.toArray): Either[Failure, Array[Byte]])
            else {
              response.discardEntityBytes()
              Future.successful(Left(Failure.Status(code)))
            }
          }
          .recover {
            case e if RestResponseReads.isBodyTooLarge(e) => Left(Failure.TooLarge)
            case NonFatal(e) =>
              log.warn(s"object fetch failed: ${e.getClass.getName}")
              Left(Failure.Unreachable)
          }
    }
}

object GuardedObjectFetch {

  sealed trait Failure
  object Failure {
    /** The egress guard refused the host. */
    case object Blocked extends Failure
    /** The body went past the cap (declared or streamed). */
    case object TooLarge extends Failure
    /** A non-2xx answer (a redirect included), its body discarded. */
    final case class Status(code: Int) extends Failure
    /** Any other failure (connect, TLS, a slow or truncated body). */
    case object Unreachable extends Failure
  }
}
