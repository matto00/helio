package com.helio.api.routes

import com.helio.domain.connectors.{SchemaUnit, SchemaUnits}
import org.apache.pekko.NotUsed
import org.apache.pekko.http.scaladsl.model.{AttributeKey, ContentTypes, HttpEntity, HttpResponse, StatusCode}
import org.apache.pekko.http.scaladsl.server.{Directive, Directive1, RouteResult}
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString

import scala.concurrent.{ExecutionContext, Future}
import scala.concurrent.duration._
import scala.util.{Failure, Success, Try}
import scala.util.control.NonFatal

/** HEL-2215 D4: how a route hands the `schemaHold` directive a response that carries a column list. */
object SchemaResponse {

  /** The streamed body rides on the response as an attribute until the directive turns it into the real entity (an empty strict entity carries it). */
  private[routes] val Key: AttributeKey[SchemaJsonStream] = AttributeKey[SchemaJsonStream]("helio-schema-stream")

  /** A strict-shaped response (infer, refresh, create, config edit): `status`, `application/json`, the shell's lists streamed with a `Content-Length`. */
  def apply(status: StatusCode, shell: SchemaShell): HttpResponse =
    HttpResponse(status = status, entity = HttpEntity.Strict(ContentTypes.`application/json`, ByteString.empty))
      .addAttribute(Key, new SchemaJsonStream(shell.checked))

  /** The two apply routes' response: stays `Chunked` (HEL-1693) with each column list spliced in from its vector (D4c). */
  def chunked(status: StatusCode, shell: SchemaShell): HttpResponse =
    RunResponseMarshalling.chunkedSpliced(status, shell.checked.json, shell.splices)
}

/** HEL-2215 D4, D4a: the route directive that owns a request's schema unit. */
object SchemaHold {

  /** The send deadline (owner ruling `deadline-60s`): a response's bytes must be taken within this long of it starting, and within the unit's own backstop. */
  val SendDeadline: FiniteDuration = 60.seconds

  /** Provides the request's lazily opened [[SchemaUnit]] (opened by its first REST inference) and owns its lifetime:
   *  - a response carrying a column list (a [[SchemaResponse]], or any `Chunked` response) keeps the unit until its bytes are written: the body streams
   *    from a source that fails after `min(sendDeadline, time left of the backstop)` and closes the unit when it terminates, however it ends;
   *  - any other response, a rejection, an exception or a failed future closes the unit at once.
   *  The unit's own backstop (`SchemaUnit.MaxOpen`) closes it regardless, for a response Pekko never renders. Use inside the path and method match. */
  def schemaHold(units: SchemaUnits, principal: String, sendDeadline: FiniteDuration = SendDeadline): Directive1[SchemaUnit] =
    Directive[Tuple1[SchemaUnit]] { inner => ctx =>
      implicit val ec: ExecutionContext = ctx.executionContext
      val unit   = units.open(principal)
      val routed = try inner(Tuple1(unit))(ctx) catch { case NonFatal(e) => Future.failed(e) }
      routed.transform {
        case Success(RouteResult.Complete(response)) =>
          Try(RouteResult.Complete(held(unit, response, sendDeadline))).recoverWith { case NonFatal(e) => unit.close(); Failure(e) }
        case other =>
          unit.close()
          other
      }
    }

  private def held(unit: SchemaUnit, response: HttpResponse, sendDeadline: FiniteDuration): HttpResponse =
    response.attribute(SchemaResponse.Key) match {
      case Some(stream) =>
        val length = stream.contentLength
        response.removeAttribute(SchemaResponse.Key).withEntity(HttpEntity.Default(response.entity.contentType, length, guarded(unit, Source.fromIterator(() => stream.chunks), sendDeadline)))
      case None =>
        response.entity match {
          case chunked: HttpEntity.Chunked => response.withEntity(HttpEntity.Chunked(chunked.contentType, guarded(unit, chunked.chunks, sendDeadline)))
          case _                           => unit.close(); response
        }
    }

  /** `source` with the send deadline and the termination watch: the unit closes when the stream ends, fails or is cancelled. */
  private def guarded[A](unit: SchemaUnit, source: Source[A, Any], sendDeadline: FiniteDuration): Source[A, NotUsed] = {
    val deadline = sendDeadline.min(unit.remainingOpen).max(1.millisecond)
    source
      .completionTimeout(deadline)
      .watchTermination() { (_, done) => done.onComplete(_ => unit.close())(ExecutionContext.parasitic); NotUsed }
  }
}
