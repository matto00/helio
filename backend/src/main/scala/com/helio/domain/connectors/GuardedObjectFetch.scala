package com.helio.domain.connectors

import com.helio.services.sources.ContentSourceSupport
import org.apache.pekko.actor.{ActorSystem => ClassicSystem}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.{ClientTransport, Http}
import org.apache.pekko.http.scaladsl.model.{HttpEntity, HttpHeader, HttpMethods, HttpRequest, HttpResponse, Uri}
import org.apache.pekko.http.scaladsl.model.headers.`Raw-Request-URI`
import org.apache.pekko.http.scaladsl.settings.ClientConnectionSettings
import org.apache.pekko.stream.{KillSwitches, Materializer, SharedKillSwitch}
import org.apache.pekko.stream.scaladsl.{Flow, Keep, Sink, Source}
import org.apache.pekko.util.ByteString
import org.slf4j.LoggerFactory

import java.net.InetAddress
import java.util.concurrent.TimeoutException
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future, Promise}
import scala.util.Try
import scala.util.control.NonFatal

/** HEL-564 D3: a guarded GET of raw bytes, for the object-storage clients. The same egress guard the REST and URL fetches use runs first
 *  (`validateAndResolve`: scheme, host charset, every resolved address checked) and the connection is pinned to the validated address. Then:
 *
 *  - only a 2xx is a body: a 3xx is a failure and is never followed (Pekko's client does not follow it, and `isSuccess` is true for 3xx, so the
 *    code is checked explicitly);
 *  - a non-2xx body is never read (it could quote a credential): it is cancelled and the connection closed, so an endless one costs nothing;
 *  - the body is read with `toStrict(timeout, maxBytes)`, so a declared Content-Length over the cap and a streamed body that passes it both fail
 *    WHILE reading, never after buffering the whole body.
 *
 *  HEL-568 D3a: the host can be user-controlled (an S3 `endpoint`), so ONE deadline covers connect, TLS, response headers and body of each
 *  request. When it passes, the connection is torn down by a kill switch on its transport, and the caller gets
 *  [[GuardedObjectFetch.Failure.Unreachable]] once the request has ended. Each request has its own connection (no shared pool, so nothing retries it and a caller can abort it), closed when the request ends.
 *  The connect and idle timeouts of the pinned pool settings still apply inside the deadline.
 *
 *  Every failure is a typed value: no exception text, URL or header ever reaches a caller's message. */
final class GuardedObjectFetch(
    resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
    isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr)
)(implicit system: ActorSystem[_]) {

  import GuardedObjectFetch.{Failure, HeadResult}

  private implicit val ec: ExecutionContext = system.executionContext
  private implicit val mat: Materializer    = Materializer(system)
  private val log                           = LoggerFactory.getLogger(classOf[GuardedObjectFetch])

  /** `rawTarget` (HEL-568 D5): when set, the request line carries exactly this target (sent through the `Raw-Request-URI` header the request renderer
   *  honours) instead of Pekko's own re-rendering of `url`, which collapses dot segments and re-encodes `%2B`. A signed request needs the bytes it signed.
   *  `timeout` is the deadline of the whole request. */
  def get(
      url: String,
      headers: List[HttpHeader],
      maxBytes: Long,
      timeout: FiniteDuration,
      rawTarget: Option[String] = None
  ): Future[Either[Failure, Array[Byte]]] =
    exchange(url, HttpRequest(headers = withRawTarget(headers, rawTarget)), timeout, "fetch") { response =>
      val code = response.status.intValue()
      if (code >= 200 && code < 300)
        response.entity.toStrict(timeout, maxBytes).map(e => Right(e.data.toArray))
      else {
        response.entity.dataBytes.runWith(Sink.cancelled)
        Future.successful(Left(Failure.Status(code)))
      }
    }

  /** HEL-568 D3: a guarded `HEAD`, for the stores that report an object's size and version only in response headers. Same guard, pin, 2xx rule,
   *  deadline and failure values as [[get]]. `declaredSize` is `Some(n)` ONLY for an entity that declared a positive `Content-Length`
   *  (`HttpEntity.Default`): Pekko folds a HEAD answer with `Content-Length: 0`, with none, and with a non-numeric one into an empty entity, so
   *  "absent" and "zero" cannot be told apart and both are `None`. */
  def head(url: String, rawTarget: Option[String], headers: List[HttpHeader], timeout: FiniteDuration): Future[Either[Failure, HeadResult]] =
    exchange(url, HttpRequest(method = HttpMethods.HEAD, headers = withRawTarget(headers, rawTarget)), timeout, "head") { response =>
      val code = response.status.intValue()
      val result: Either[Failure, HeadResult] =
        if (code >= 200 && code < 300) {
          val size = response.entity match {
            case HttpEntity.Default(_, n, _) if n > 0 && !response.headers.exists(_.is("content-length")) => Some(n)
            case _                                                                                      => None
          }
          Right(HeadResult(size, response.headers.find(_.is("etag")).map(_.value)))
        } else Left(Failure.Status(code))
      response.discardEntityBytes()
      Future.successful(result)
    }

  /** Sends `request` to `url` over a new connection pinned to the validated address and answers with `handle`'s result, or with `Unreachable` once
   *  `timeout` has passed. The connection is closed when the result is in, and aborted at the deadline. */
  private def exchange[A](url: String, request: HttpRequest, timeout: FiniteDuration, what: String)(
      handle: HttpResponse => Future[Either[Failure, A]]
  ): Future[Either[Failure, A]] =
    ContentSourceSupport.validateAndResolve(url, resolveHost, isBlocked) match {
      case Left(_) => Future.successful(Left(Failure.Blocked))
      case Right(pinned) =>
        val result = Promise[Either[Failure, A]]()
        val kill   = KillSwitches.shared("guarded-object-fetch")
        // The deadline only aborts: the result comes from the stream ENDING, so a caller (and the permit it holds) goes on only once the request is
        // over and what it had buffered is dropped. The last resort bounds a stream that fails to end after its abort, which is not expected.
        val deadline = system.classicSystem.scheduler.scheduleOnce(timeout) {
          log.warn(s"object $what passed its deadline")
          kill.abort(new TimeoutException("guarded object request deadline"))
        }
        val lastResort = system.classicSystem.scheduler.scheduleOnce(timeout + GuardedObjectFetch.TeardownBound) {
          if (result.trySuccess(Left(Failure.Unreachable))) log.error(s"object $what did not end after its connection was aborted")
        }
        val sent =
          try send(Uri(url), pinned, request, kill).flatMap(handle)
          catch { case NonFatal(e) => Future.failed(e) }
        sent
          .recover {
            case e if RestResponseReads.isBodyTooLarge(e) => Left(Failure.TooLarge)
            case NonFatal(e) =>
              log.warn(s"object $what failed: ${e.getClass.getName}")
              Left(Failure.Unreachable)
          }
          .onComplete { outcome =>
            deadline.cancel()
            lastResort.cancel()
            kill.shutdown()
            result.tryComplete(outcome)
          }
        result.future
    }

  /** The connection Pekko's pool would have made, minus the pool: the same pinned transport and timeouts, the URL's host name for `Host`, TLS server
   *  name and certificate verification (the default client TLS context), and the request target from `request`. */
  private def send(uri: Uri, pinned: InetAddress, request: HttpRequest, kill: SharedKillSwitch): Future[HttpResponse] = {
    val settings = ContentSourceSupport.pinnedPoolSettings(pinned).connectionSettings
      .withTransport(abortable(ContentSourceSupport.pinnedTransport(pinned), kill))
    val address = uri.authority.host.address
    val host    = if (uri.authority.host.isIPv6) s"[$address]" else address
    val target  = Http(system.classicSystem).connectionTo(host).toPort(uri.effectivePort).withClientConnectionSettings(settings)
    val connection = if (uri.scheme == "https") target.https() else target.http()
    Source.single(request.withUri(uri.toRelative)).via(connection).runWith(Sink.head)
  }

  /** `inner` with `kill` on both directions of the byte stream, so that aborting it drops the socket whatever stage the request is in. */
  private def abortable(inner: ClientTransport, kill: SharedKillSwitch): ClientTransport =
    new ClientTransport {
      override def connectTo(host: String, port: Int, settings: ClientConnectionSettings)(implicit
          classic: ClassicSystem
      ): Flow[ByteString, ByteString, Future[Http.OutgoingConnection]] =
        Flow[ByteString].via(kill.flow[ByteString]).viaMat(inner.connectTo(host, port, settings))(Keep.right).via(kill.flow[ByteString])
    }

  private def withRawTarget(headers: List[HttpHeader], rawTarget: Option[String]): List[HttpHeader] =
    rawTarget.fold(headers)(t => `Raw-Request-URI`(t) :: headers)
}

object GuardedObjectFetch {

  /** How long past its deadline a request is waited for after the abort, before the caller is answered anyway. */
  private val TeardownBound: FiniteDuration = 5.seconds

  /** What a HEAD reports: the declared size (see [[GuardedObjectFetch.head]]) and the `ETag` header exactly as sent, quotes included. */
  final case class HeadResult(declaredSize: Option[Long], etag: Option[String])

  sealed trait Failure
  object Failure {
    /** The egress guard refused the host. */
    case object Blocked extends Failure
    /** The body went past the cap (declared or streamed). */
    case object TooLarge extends Failure
    /** A non-2xx answer (a redirect included), its body discarded. */
    final case class Status(code: Int) extends Failure
    /** Any other failure (connect, TLS, the deadline, a truncated body). */
    case object Unreachable extends Failure
  }
}
