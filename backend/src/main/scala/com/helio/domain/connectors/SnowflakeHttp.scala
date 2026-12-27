package com.helio.domain.connectors

import com.helio.services.sources.PinnedExchange
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.stream.Materializer
import org.apache.pekko.stream.scaladsl.{Compression, Sink, Source}
import org.apache.pekko.util.ByteString
import org.slf4j.LoggerFactory
import spray.json._

import java.net.InetAddress
import java.util.concurrent.atomic.AtomicLong
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try

/** HEL-542 D3: the reply bytes of one read, counted after expansion over every part and status reply, and the largest piece held. */
private[connectors] final class SnowflakeMeter(limit: Long) {
  private val total        = new AtomicLong()
  @volatile private var largest = 0

  def replyBytes: Long  = total.get()
  def largestPiece: Int = largest

  /** Counts `piece` BEFORE it is parsed. `false`: the read has received more than it may. */
  def add(piece: Int): Boolean = {
    if (piece > largest) largest = piece
    total.addAndGet(piece.toLong) <= limit
  }
}

/** One answer: the status, and for `200` and `202` what the body said; otherwise `errorCode` and `errorText` of the refusal, the token scrubbed
 *  and the text capped. */
private[connectors] final case class SnowflakeAnswer(
    status: Int,
    reply: Either[String, SnowflakeReply],
    errorCode: Option[String] = None,
    errorText: String = ""
)

/** HEL-542 D2: one request to the SQL API over the guarded sender (`PinnedExchange`: the egress guard, a pinned address and one deadline over
 *  lookup, connect, headers and body; redirects are not followed). The body of a `200` or `202` is read as a stream, through a bounded gunzip
 *  when it is compressed, into [[SnowflakeReplyReader]]; no whole body is ever held. */
private[connectors] final class SnowflakeHttp(
    resolveHost: String => Try[Array[InetAddress]],
    isBlocked: (String, InetAddress) => Boolean,
    limits: SnowflakeLimits
)(implicit system: ActorSystem[_]) {

  import SnowflakeHttp._

  private implicit val ec: ExecutionContext = system.executionContext
  private implicit val mat: Materializer    = Materializer(system)
  private val log                           = LoggerFactory.getLogger(classOf[SnowflakeConnectorDriver])

  /** Sends `request`, taking at most `within`. `onStatus` is told the status as soon as the headers arrive (a `200` means the statement ended,
   *  whatever becomes of the body). `ended` completes once nothing of the request can still be receiving. */
  def send(
      request: HttpRequest,
      sink: SnowflakeReplySink,
      meter: SnowflakeMeter,
      within: FiniteDuration,
      onStatus: Int => Unit
  ): PinnedExchange.Running[Either[String, SnowflakeAnswer]] = {
    val started  = System.nanoTime()
    val resolved = PinnedExchange.resolve(request.uri.toString, resolveHost, isBlocked, within)
    val running = resolved.map {
      case Left(blocked) => PinnedExchange.Running(Future.successful(Left(blocked): Either[String, SnowflakeAnswer]), Future.unit)
      case Right(address) =>
        val left = (within - (System.nanoTime() - started).nanos).max(1.millis)
        val exchange = PinnedExchange(request, address, left)(response => read(request, response, sink, meter, left, onStatus))
        PinnedExchange.Running(exchange.answer.map(Right(_): Either[String, SnowflakeAnswer]), exchange.ended)
    }
    def failed: PartialFunction[Throwable, Either[String, SnowflakeAnswer]] = { case e =>
      log.warn(s"Snowflake request failed: ${e.getClass.getName}")
      Left(SnowflakeConnectorDriver.UnreachableMessage)
    }
    PinnedExchange.Running(running.flatMap(_.answer).recover(failed), running.flatMap(_.ended).recover { case _ => () })
  }

  private def read(
      request: HttpRequest,
      response: HttpResponse,
      sink: SnowflakeReplySink,
      meter: SnowflakeMeter,
      within: FiniteDuration,
      onStatus: Int => Unit
  ): Future[SnowflakeAnswer] = {
    val status = response.status.intValue()
    onStatus(status)
    val outcome = decoded(response) match {
      case Left(encoding) =>
        response.entity.dataBytes.runWith(Sink.cancelled)
        Future.successful(SnowflakeAnswer(status, Left(encoding), errorText = encoding))
      case Right(pieces) if status == 200 || status == 202 => stream(pieces, sink, meter).map(SnowflakeAnswer(status, _))
      case Right(pieces) => RemoteErrorText.readBodyPrefix(pieces, RemoteErrorText.MaxBodyBytes, within).map(body => refusal(request, status, body))
    }
    outcome.recover { case e =>
      log.warn(s"Snowflake reply could not be read: ${e.getClass.getName}")
      SnowflakeAnswer(status, Left(SnowflakeMessages.MalformedReply))
    }
  }

  /** The body in pieces of at most [[PieceBytes]], gunzipped as they are pulled. `Left`: an encoding Helio does not read. */
  private def decoded(response: HttpResponse): Either[String, Source[ByteString, Any]] = {
    def raw: Source[ByteString, Any] = response.entity.withoutSizeLimit().dataBytes
    response.headers.find(_.lowercaseName == "content-encoding").map(_.value.trim.toLowerCase) match {
      case None | Some("identity") => Right(raw.mapConcat(_.grouped(PieceBytes).toVector))
      case Some("gzip")            => Right(raw.via(Compression.gunzip(PieceBytes)))
      case Some(_)                 => Left(SnowflakeMessages.MalformedReply)
    }
  }

  private def stream(pieces: Source[ByteString, Any], sink: SnowflakeReplySink, meter: SnowflakeMeter): Future[Either[String, SnowflakeReply]] = {
    val reader = new SnowflakeReplyReader(sink, limits)
    pieces
      .map(piece => if (meter.add(piece.length)) reader.feed(piece.toArrayUnsafe()) else Left(SnowflakeMessages.ReplyMessage))
      .takeWhile(fed => fed.isRight && !reader.done, inclusive = true)
      .runWith(Sink.lastOption)
      .map(_.getOrElse(Right(())).flatMap(_ => reader.finish()))
  }

  private def refusal(request: HttpRequest, status: Int, body: ByteString): SnowflakeAnswer = {
    val raw = body.utf8String
    val obj = Try(raw.parseJson.asJsObject).toOption
    def field(name: String): Option[String] = obj.flatMap(_.fields.get(name)).collect { case JsString(s) => s }
    val text = RemoteErrorText.cap(RestTokenRedaction.scrub(request, field("message").getOrElse(raw)))
    SnowflakeAnswer(status, Left(text), field("code").map(c => RemoteErrorText.cap(RestTokenRedaction.scrub(request, c))), text)
  }
}

private[connectors] object SnowflakeHttp {
  val PieceBytes: Int = 64 * 1024
}
