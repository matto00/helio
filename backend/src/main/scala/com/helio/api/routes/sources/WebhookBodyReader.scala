package com.helio.api.routes.sources

import com.helio.services.sources.{WebhookPayloadReader, WebhookRefusal}
import com.helio.services.sources.signing.FlatBuffer
import org.apache.pekko.http.scaladsl.model.{EntityStreamException, EntityStreamSizeException, RequestEntity}
import org.apache.pekko.stream.{Materializer, StreamLimitReachedException}
import org.apache.pekko.util.ByteString

import java.util.concurrent.TimeoutException
import scala.concurrent.duration.FiniteDuration
import scala.concurrent.{ExecutionContext, Future}
import scala.util.control.NonFatal

/** HEL-604/HEL-2271: reads a delivery's body into one [[FlatBuffer]]. Bounded while it streams: bytes past the limit are never buffered,
 *  whether or not a length was declared, and one deadline covers the whole body. (`toStrict` reports an oversize stream and a broken one with
 *  the same exception, so the bound is applied here.) */
private[api] object WebhookBodyReader {

  /** How Pekko's parser begins the failure of one chunk over `max-chunk-size`; `WebhookIngestChunkSpec` fails if a new version words it
   *  otherwise. */
  private val OversizeChunkSummary = "HTTP chunk of "

  def read(entity: RequestEntity, buffer: FlatBuffer, deadline: FiniteDuration, timedOut: WebhookRefusal)(implicit
      ec: ExecutionContext,
      mat: Materializer
  ): Future[Either[WebhookRefusal, ByteString]] =
    entity.dataBytes
      .limitWeighted(WebhookPayloadReader.MaxBodyBytes.toLong)(_.length.toLong)
      .completionTimeout(deadline)
      .runFold(buffer)(_ append _)
      .map(b => Right(b.result()): Either[WebhookRefusal, ByteString])
      .recover {
        case _: TimeoutException                                           => Left(timedOut)
        case FlatBuffer.NoCapacity                                         => Left(WebhookRefusal.Busy)
        case FlatBuffer.TooLarge                                           => Left(WebhookRefusal.TooLarge)
        case _: StreamLimitReachedException | _: EntityStreamSizeException => Left(WebhookRefusal.TooLarge)
        // One chunk over `max-chunk-size` (application.conf, just above the body limit) is a body over the limit, not a broken one.
        case e: EntityStreamException if e.info.summary.startsWith(OversizeChunkSummary) => Left(WebhookRefusal.TooLarge)
        case NonFatal(_)                                                                 => Left(WebhookRefusal.ReadFailed)
      }
}
