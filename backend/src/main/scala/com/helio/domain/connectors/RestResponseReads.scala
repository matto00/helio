package com.helio.domain.connectors

import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model.{EntityStreamException, EntityStreamSizeException, HttpResponse, ResponseEntity}
import org.apache.pekko.stream.Materializer
import org.apache.pekko.stream.scaladsl.Sink

import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future}

/** Response-body read helpers shared by the REST driver's request issuers, moved out of `RestApiConnectorDriver`
 *  unchanged (HEL-1013 D1) so the driver stays within its size budget. */
object RestResponseReads {

  /** HEL-1877: the limit `HttpEntity.toStrict(timeout)` applies when given no byte argument -- the same key, config and
   *  logic as Pekko HTTP 1.1.0's own (`private[http]`) `getPossiblyInfiniteBytes`, reproduced here so the 2xx limit is
   *  passed explicitly yet stays identical to today's, including under a config change (8 MiB by default). */
  def maxStrictBytes(system: ActorSystem[_]): Long = {
    val config = system.classicSystem.settings.config
    val key    = "pekko.http.parsing.max-to-strict-bytes"
    if (config.getString(key) == "infinite") Long.MaxValue else config.getBytes(key).longValue
  }

  /** HEL-1877: the capped `HTTP <code>: <body>` text of a non-2xx response on a fetch (a connection test no longer uses it, HEL-1025), reading at most
   *  `RemoteErrorText.MaxBodyBytes` of the body, within the same 30 s ceiling as before. */
  def errorText(response: HttpResponse, code: Int, redact: String => String = identity)(implicit mat: Materializer, ec: ExecutionContext): Future[String] =
    RemoteErrorText
      .readBodyPrefix(response.entity.dataBytes, RemoteErrorText.MaxBodyBytes, 30.seconds)
      // HEL-504 D9: `redact` runs BEFORE the cap, so a token the cap would cut in half is never left behind as a readable prefix.
      .map(prefix => RemoteErrorText.cap(redact(s"HTTP $code: ${prefix.utf8String}")))

  /** True only for a 2xx body that went past its size limit (HEL-1964): pekko's `toStrict(timeout, maxBytes)` fails both a declared Content-Length over the
   *  limit and streamed bytes past it with `EntityStreamException("Request too large")`; [[countWithinLimit]] raises [[ResponseBodyTooLargeException]].
   *  Any other failure (a truncated entity, a timeout) is not a size failure and keeps its generic message. */
  def isBodyTooLarge(e: Throwable): Boolean = e match {
    case _: ResponseBodyTooLargeException => true
    case _: EntityStreamSizeException     => true
    case x: EntityStreamException         => x.info.summary == "Request too large"
    case _                                => false
  }

  /** HEL-1877: a connection test needs only the status of a 2xx, but a body over the 2xx limit, the source's own `maxResponseBytes` or the server default (or slower than 30 s)
   *  still fails the test. The body is counted, never held; a declared Content-Length over the limit fails at once and the entity is cancelled (releasing
   *  the connection) without being read. HEL-1964: a body over the limit fails with [[ResponseBodyTooLargeException]], which the issuer maps to the
   *  curated body-limit message; a slow body keeps `Request failed`. */
  def countWithinLimit(entity: ResponseEntity, limit: Long)(implicit mat: Materializer, ec: ExecutionContext): Future[Unit] = {
    entity.contentLengthOption match {
      case Some(length) if length > limit =>
        entity.dataBytes.runWith(Sink.cancelled)
        Future.failed(new ResponseBodyTooLargeException(s"response body of $length bytes exceeds $limit"))
      case _ =>
        entity.dataBytes
          .scan(0L)(_ + _.length)
          .map { total => if (total > limit) throw new ResponseBodyTooLargeException(s"response body exceeds $limit bytes") else total }
          .completionTimeout(30.seconds)
          .runWith(Sink.ignore)
          .map(_ => ())
    }
  }
}

/** [[RestResponseReads.countWithinLimit]]'s size failure (HEL-1964), told apart from every other failure of the body stream. */
final class ResponseBodyTooLargeException(message: String) extends RuntimeException(message)
