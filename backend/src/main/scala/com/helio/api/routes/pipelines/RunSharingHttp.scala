package com.helio.api.routes.pipelines

import com.helio.api.{ErrorResponse, JsonProtocols}
import org.apache.pekko.NotUsed
import org.apache.pekko.http.scaladsl.model.{EntityStreamException, EntityStreamSizeException, StatusCodes}
import org.apache.pekko.http.scaladsl.model.headers.`Retry-After`
import org.apache.pekko.http.scaladsl.server.Directives._
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.stream.Materializer
import org.apache.pekko.stream.scaladsl.Source
import spray.json._

import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.ExecutionContext
import scala.concurrent.duration.{DurationInt, FiniteDuration}
import scala.util.{Failure, Success, Try}

/** HEL-2276: what `POST /api/run-events` and `POST /api/run-reads` share: a size-capped JSON body, the 429 with its
 *  `Retry-After`, and giving back what a streamed answer holds however that answer ends. */
private[pipelines] object RunSharingHttp extends JsonProtocols {

  private val BodyReadTimeout = 10.seconds

  private val Pending      = 0
  private val Materialized = 1
  private val Expired      = 2

  def jsonBody(maxBytes: Int)(inner: JsValue => Route): Route =
    extractRequestContext { ctx =>
      val entity   = ctx.request.entity
      val tooLarge = complete(StatusCodes.RequestEntityTooLarge, ErrorResponse(s"The request body exceeds $maxBytes bytes"))
      if (entity.contentLengthOption.exists(_ > maxBytes)) tooLarge
      else
        extractMaterializer { implicit mat =>
          onComplete(entity.withSizeLimit(maxBytes.toLong).toStrict(BodyReadTimeout, maxBytes.toLong)) {
            case Success(strict) =>
              Try(strict.data.utf8String.parseJson) match {
                case Success(json) => inner(json)
                case Failure(_)    => complete(StatusCodes.BadRequest, ErrorResponse("The request body is not valid JSON"))
              }
            case Failure(_: EntityStreamSizeException) | Failure(_: EntityStreamException) => tooLarge
            case Failure(_: TimeoutException) =>
              complete(StatusCodes.RequestTimeout, ErrorResponse("The request body was not received in time"))
            case Failure(_) => complete(StatusCodes.BadRequest, ErrorResponse("The request body could not be read"))
          }
        }
    }

  def tooMany(retryAfterSeconds: Long, message: String): Route =
    respondWithHeader(`Retry-After`(retryAfterSeconds)) {
      complete(StatusCodes.TooManyRequests, ErrorResponse(message))
    }

  /** `release` (safe to repeat) runs when the answer's stream ends, or after `unreadAfter` if pekko-http drops the response
   *  without ever reading it (the client reset the connection first); a stream that expired that way never starts. */
  def releasedWhenDone[A](source: Source[A, Any], unreadAfter: FiniteDuration)(release: () => Unit)(implicit
      mat: Materializer, ec: ExecutionContext): Source[A, NotUsed] = {
    val state = new AtomicInteger(Pending)
    val timer = mat.scheduleOnce(unreadAfter, () => if (state.compareAndSet(Pending, Expired)) release())
    Source
      .lazySource { () =>
        if (state.compareAndSet(Pending, Materialized)) { timer.cancel(); source }
        else Source.empty[A]
      }
      .mapMaterializedValue(_ => NotUsed)
      .watchTermination() { (notUsed, done) =>
        done.onComplete(_ => release())
        notUsed
      }
  }
}
