package com.helio.domain.connectors

import com.helio.domain.model.SnowflakeSourceConfig
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers._
import org.apache.pekko.pattern
import org.slf4j.LoggerFactory
import spray.json._

import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Success

/** HEL-542 D1, D3, D4: the statements of ONE read on the SQL API: submit (`async=true`, never retried), poll, fetch the further partitions, and
 *  cancel a statement the read stops waiting for. Every request takes one of the owner's slots and a body reservation; every statement carries
 *  the read's time left as its server-side timeout. `end()` is called once, when the read has its answer. */
private[connectors] final class SnowflakeStatements(
    base: String,
    config: SnowflakeSourceConfig,
    http: SnowflakeHttp,
    reads: ReadReservations,
    meter: SnowflakeMeter,
    deadline: Deadline,
    timeoutMessage: String
)(implicit system: ActorSystem[_]) {

  import SnowflakeStatements._

  private implicit val ec: ExecutionContext = system.executionContext
  private val log                           = LoggerFactory.getLogger(classOf[SnowflakeConnectorDriver])

  @volatile private var token: String = ""
  private val lock                    = new Object
  private var ended                   = false
  private var unfinished              = Option.empty[String]

  /** The signed token every request of this read carries. */
  def authorize(jwt: String): Unit = token = jwt

  /** Runs `statement` and feeds its result to `sink`, fetching further partitions until the sink is full. */
  def execute(statement: String, rowsPerResult: Int, sink: SnowflakeReplySink): Future[Either[String, Unit]] =
    exchange(submit(statement, rowsPerResult), sink, _ => ()).flatMap {
      case Left(err) => Future.successful(Left(err))
      case Right(answer) =>
        accept(answer) match {
          case Left(err) => Future.successful(Left(err))
          case Right((handle, reply)) =>
            val finished = if (answer.status == 200) Future.successful(Right(reply)) else poll(handle, sink, FirstPoll)
            finished.flatMap {
              case Left(err)     => Future.successful(Left(err))
              // A result that is not kept (`EXPLAIN`) has nothing wanted beyond its first reply.
              case Right(result) => partitions(handle, sink, 1, if (sink eq SnowflakeReplySink.Discard) 1 else result.partitions.getOrElse(1))
            }
        }
    }

  /** The read has its answer: no further request is sent, and a statement still running is cancelled. */
  def end(): Unit = {
    val open = lock.synchronized { ended = true; val o = unfinished; unfinished = None; o }
    open.foreach(cancel)
  }

  /** A submit's answer: `200` is a finished statement; a `202`'s handle is remembered as running. */
  private def accept(answer: SnowflakeAnswer): Either[String, (String, SnowflakeReply)] =
    if (answer.status != 200 && answer.status != 202) Left(refusalText(answer))
    else
      answer.reply.flatMap { reply =>
        reply.handle.filter(Handle.pattern.matcher(_).matches()).toRight(SnowflakeMessages.MalformedReply).map { handle =>
          if (answer.status == 202) register(handle)
          (handle, reply)
        }
      }

  private def register(handle: String): Unit = {
    val late = lock.synchronized { if (!ended) unfinished = Some(handle); ended }
    if (late) cancel(handle)
  }

  /** `200`, `422` and `408` all say the statement is over. */
  private def statusOfPoll(status: Int): Unit =
    if (status == 200 || status == 422 || status == 408) lock.synchronized { unfinished = None }

  private def poll(handle: String, sink: SnowflakeReplySink, wait: FiniteDuration): Future[Either[String, SnowflakeReply]] =
    pattern.after(wait.min(deadline.timeLeft.max(Duration.Zero)))(exchange(get(handle, None), sink, statusOfPoll))(system).flatMap {
      case Left(err) => Future.successful(Left(err))
      case Right(answer) =>
        answer.status match {
          case 200             => Future.successful(answer.reply)
          case 202 | 429 | 503 => poll(handle, sink, (wait * 2).min(MaxPollWait))
          case _               => Future.successful(Left(refusalText(answer)))
        }
    }

  private def partitions(handle: String, sink: SnowflakeReplySink, next: Int, count: Int): Future[Either[String, Unit]] =
    if (next >= count || sink.full) Future.successful(Right(()))
    else
      exchange(get(handle, Some(next)), sink, _ => ()).flatMap {
        case Left(err)                             => Future.successful(Left(err))
        case Right(answer) if answer.status == 200 => answer.reply.fold(e => Future.successful(Left(e)), _ => partitions(handle, sink, next + 1, count))
        case Right(answer)                         => Future.successful(Left(refusalText(answer)))
      }

  private def refusalText(answer: SnowflakeAnswer): String = {
    val code = answer.errorCode.fold("")(c => s", code $c")
    val said = if (answer.errorText.isEmpty) "" else s": ${answer.errorText}"
    answer.status match {
      case 401 | 403 => s"${SnowflakeConnectorDriver.AuthMessage} (HTTP ${answer.status}$code)$said"
      case status    => s"Snowflake refused the request (HTTP $status$code)$said"
    }
  }

  /** One request holding a slot and a body reservation from before it is sent until it has ended. */
  private def exchange(
      request: => HttpRequest,
      sink: SnowflakeReplySink,
      onStatus: Int => Unit
  ): Future[Either[String, SnowflakeAnswer]] = {
    def over = lock.synchronized(ended) || !deadline.hasTimeLeft()
    if (over) Future.successful(Left(timeoutMessage))
    else
      reads.begin(BodyReservation, () => Some(deadline.timeLeft)).flatMap {
        case Left(err) => Future.successful(Left(err))
        case Right(hold) =>
          if (over) { hold.releaseAll(); Future.successful(Left(timeoutMessage)) }
          else {
            val running = http.send(request, sink, meter, deadline.timeLeft.max(1.milli), onStatus)
            running.ended.onComplete(_ => hold.releaseAll())(ExecutionContext.parasitic)
            running.answer
          }
      }
  }

  /** Every request names `Content-Type: application/json`, a poll, a partition read and a cancel included, which carry no body. */
  private def request(method: HttpMethod, path: String, entity: RequestEntity = HttpEntity.empty(ContentTypes.`application/json`)): HttpRequest = {
    val built = HttpRequest(
      method,
      Uri(base + path),
      headers = List(
        Authorization(OAuth2BearerToken(token)),
        RawHeader("X-Snowflake-Authorization-Token-Type", "KEYPAIR_JWT"),
        Accept(MediaTypes.`application/json`),
        `Accept-Encoding`(HttpEncodings.gzip),
        `User-Agent`(UserAgent)
      ),
      entity = entity
    )
    RestTokenRedaction.attach(built, token)
  }

  private def submit(statement: String, rowsPerResult: Int): HttpRequest = {
    val parameters = JsObject(
      Map[String, JsValue](
        "multi_statement_count"          -> JsString("1"),
        // The reference types these two as integers and every other one here as a string.
        "rows_per_resultset"             -> JsNumber(rowsPerResult),
        "client_result_chunk_size"       -> JsNumber(16),
        "query_tag"                      -> JsString("helio"),
        "date_output_format"             -> JsString("YYYY-MM-DD"),
        "time_output_format"             -> JsString("HH24:MI:SS.FF9"),
        "timestamp_output_format"        -> JsString(ZonedFormat),
        "timestamp_ltz_output_format"    -> JsString(ZonedFormat),
        "timestamp_tz_output_format"     -> JsString(ZonedFormat),
        "timestamp_ntz_output_format"    -> JsString(ZonelessFormat)
      )
    )
    val seconds = timeoutSeconds(deadline.timeLeft)
    val body = Map[String, JsValue](
      "statement"  -> JsString(statement),
      "timeout"    -> JsNumber(seconds),
      "warehouse"  -> JsString(config.warehouse),
      "role"       -> JsString(config.role),
      "parameters" -> parameters
    ) ++ config.database.map("database" -> JsString(_)) ++ config.schema.map("schema" -> JsString(_))
    request(HttpMethods.POST, "/api/v2/statements?async=true", HttpEntity(ContentTypes.`application/json`, JsObject(body).compactPrint))
  }

  private def get(handle: String, partition: Option[Int]): HttpRequest =
    request(HttpMethods.GET, s"/api/v2/statements/$handle${partition.fold("")(n => s"?partition=$n")}")

  /** Sent once, with its own limit and not awaited. A cancel that fails is logged by its class only: the statement's own `timeout` still ends it. */
  private def cancel(handle: String): Unit = {
    val running = http.send(request(HttpMethods.POST, s"/api/v2/statements/$handle/cancel"), SnowflakeReplySink.Discard, new SnowflakeMeter(BodyReservation), CancelLimit, _ => ())
    running.answer.onComplete {
      case Success(Right(answer)) if answer.status == 200 => ()
      case Success(Right(answer))                         => log.warn(s"Snowflake cancel was refused: HTTP ${answer.status}")
      case _                                              => log.warn("Snowflake cancel did not complete")
    }
  }
}

private[connectors] object SnowflakeStatements {
  val FirstPoll: FiniteDuration   = 250.millis
  val MaxPollWait: FiniteDuration = 1.second
  val CancelLimit: FiniteDuration = 5.seconds
  val BodyReservation: Long       = 8L * 1024 * 1024
  val UserAgent: String           = "helio/1.0"

  private val Handle         = "[0-9a-fA-F-]{8,64}".r
  private val ZonelessFormat = "YYYY-MM-DD\"T\"HH24:MI:SS.FF9"
  private val ZonedFormat    = ZonelessFormat + "TZH:TZM"

  /** A statement's server-side `timeout`: the time left in whole seconds, rounded up, and at least 1 (0 would mean no limit to Snowflake). */
  def timeoutSeconds(left: FiniteDuration): Long = math.max(1L, math.ceil(left.toMillis / 1000.0).toLong)

  def explain(query: String): String = s"EXPLAIN USING TEXT SELECT * FROM (\n$query\n)"
  def schemaOf(query: String): String = s"SELECT * FROM (\n$query\n) LIMIT 0"
}
