package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.BigQuerySourceConfig
import org.apache.pekko.actor.ClassicActorSystemProvider
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers.{Authorization, OAuth2BearerToken}
import org.apache.pekko.pattern
import spray.json._

import java.net.URLEncoder
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try

/** HEL-527: what one BigQuery read produced: the result schema, the rows held (already built, at most the `want` asked for) and BigQuery's own row total. */
private[connectors] final case class BqResult(schema: Vector[BqField], rows: Vector[JsValue], total: Option[Long])

/** HEL-2218: one reply as the reader sees it: its parsed body and its size on the wire (`-1` when unknown). */
private[connectors] final case class BqReply(json: JsValue, bodyBytes: Long)

/** HEL-527: the REST calls of one BigQuery read, from the v2 discovery document (revision 20261203):
 *  `jobs.query` (`POST projects/{p}/queries`), `jobs.getQueryResults` (`GET projects/{p}/queries/{jobId}`), `tables.get` and `tabledata.list`.
 *  One instance serves one read: `deadline` is the read's single 30 s budget, covering the token and every call and page.
 *  `issue` sends a request through the SSRF-guarded transport (with the time left as its body timeout) and parses the JSON body (a non-2xx status is its `Left`).
 *
 *  HEL-2211: every reply goes through `reads` (slot, body and parse reservations) and every page's rows go through `held`, inside `reads.extracting`, so
 *  a page's parse reservation is kept until its rows are counted and the read stops with the total-size message once they pass the limit.
 *
 *  HEL-2218: every request sizes its page (`maxResults`) with `BigQueryPageSize`, from the widest bytes-per-row of any reply so far; `pageLimit` is the
 *  issuer's body limit. */
private[connectors] final class BigQueryReader(
    apiBase: String,
    issue: (HttpRequest, () => Option[FiniteDuration]) => Future[Either[String, BqReply]],
    pageLimit: Long,
    reads: ReadReservations,
    held: BigQueryHeldRows,
    deadline: Deadline,
    totalTimeout: FiniteDuration,
    token: String,
    system: ClassicActorSystemProvider
)(implicit ec: ExecutionContext) {

  import BigQueryConnectorDriver._

  private val PollPause = 200.millis
  /** The server-side wait of one `jobs.query` or `getQueryResults` call: it holds a slot and a body reservation while BigQuery works, so a slow
   *  query hands them back between polls and the owner's other reads take turns. */
  private val PollWaitMs = 2000L

  def timeoutMessage: String = s"BigQuery query did not finish within ${totalTimeout.toSeconds} s"

  private def enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
  private def url(path: String, query: Seq[(String, String)] = Nil): String =
    apiBase + path + (if (query.isEmpty) "" else query.map { case (k, v) => s"$k=${enc(v)}" }.mkString("?", "&", ""))

  private def bodyTimeout(): Option[FiniteDuration] = {
    val left = deadline.timeLeft
    if (left <= Duration.Zero) None else Some(left.min(30.seconds).max(1.millis))
  }

  /** `RestPagedFetch`'s rule: after any result, a read whose deadline passed or whose reservations closed is a timeout, never an inner text. */
  private def ended: Boolean = deadline.isOverdue() || reads.isClosed

  private def send(method: HttpMethod, u: String, body: Option[JsObject] = None): Future[Either[String, JsValue]] =
    if (deadline.isOverdue()) Future.successful(Left(timeoutMessage))
    else {
      // The access token rides on the request as the redaction attribute (HEL-504 D9): the issuer scrubs it out of an upstream error body, and
      // the same scrub is applied again to the error text that comes back. A message built from a successful response is not covered by
      // this: such a message must not repeat response text (see `tableInfo`).
      val request = RestTokenRedaction.attach(
        HttpRequest(method, Uri(u), headers = List(Authorization(OAuth2BearerToken(token))),
          entity = body.fold(HttpEntity.Empty: RequestEntity)(b => HttpEntity(ContentTypes.`application/json`, b.compactPrint))),
        token
      )
      issue(request, () => bodyTimeout()).map {
        case _ if ended => Left(timeoutMessage)
        // A page over the page limit is a read limit with advice that fits BigQuery (never `maxResponseBytes`).
        case Left(e) if e.startsWith(SourceReadLimits.BodyTooLargePrefix) => Left(SourceReadLimits.BigQueryPageMessage)
        // A limit error is passed through whole: the run classifies it by its text. An upstream error starts with `HTTP <code>:`, so it cannot imitate one.
        case Left(e) if SourceReadLimits.isLimitError(e) => Left(e)
        case Left(e) => Left(s"BigQuery request failed: ${RestTokenRedaction.scrub(request, e)}")
        case Right(reply) =>
          perRow = BigQueryPageSize.widest(perRow, reply.bodyBytes, rowsOf(obj(reply.json)).size)
          Right(reply.json)
      }
    }

  private def obj(v: JsValue): JsObject = v match { case o: JsObject => o; case _ => JsObject.empty }
  private def str(o: JsObject, k: String): Option[String] = o.fields.get(k).collect { case JsString(s) => s }
  private def rowsOf(o: JsObject): Vector[JsValue] = o.fields.get("rows").collect { case JsArray(r) => r }.getOrElse(Vector.empty)
  private def totalOf(o: JsObject): Option[Long] = str(o, "totalRows").flatMap(s => Try(s.toLong).toOption)
  private def remainingMs: Long = math.max(1000L, deadline.timeLeft.toMillis)
  private def pollMs: Long = math.min(PollWaitMs, remainingMs)

  /** The widest bytes-per-row of any reply with rows so far (0 until one arrives); replies are handled one at a time, in order. */
  @volatile private var perRow: Long = 0L

  /** The `maxResults` of the next request: `remaining` rows are still wanted; a table-mode read passes its top-level column count. */
  private def page(remaining: Int, tableCols: Option[Int] = None): String = BigQueryPageSize.rows(pageLimit, perRow, remaining, tableCols).toString

  /** Counts and keeps one reply's schema and rows inside `reads.extracting`; `Left(timeoutMessage)` when the read closed before that began. */
  private def keep(schema: Option[JsValue], rows: Vector[JsValue]): Either[String, Unit] =
    reads.extracting {
      for {
        _ <- if (held.hasSchema) Right(()) else schema.map(BigQueryTypes.parseSchema).filter(_.nonEmpty).fold[Either[String, Unit]](Right(()))(held.useSchema)
        _ <- held.add(rows)
      } yield ()
    }.getOrElse(Left(timeoutMessage))

  private def queryBody(config: BigQuerySourceConfig, extra: (String, JsValue)*): JsObject =
    JsObject(Map[String, JsValue]("query" -> JsString(config.query.getOrElse("")), "useLegacySql" -> JsFalse) ++
      config.location.map(l => "location" -> JsString(l)) ++ extra)

  /** The dry run: BigQuery must report the statement type `SELECT` (the authoritative read-only check) and an estimate within 1 GiB. */
  def dryRun(config: BigQuerySourceConfig): Future[Either[String, Unit]] = dryRunReply(config).map(_.map(_ => ()))

  /** [[dryRun]], handing back the accepted reply. */
  private def dryRunReply(config: BigQuerySourceConfig): Future[Either[String, JsObject]] =
    send(HttpMethods.POST, url(s"projects/${enc(config.projectId)}/queries"), Some(queryBody(config, "dryRun" -> JsTrue))).map(_.flatMap { v =>
      val o = obj(v)
      if (!str(o, "statementType").contains("SELECT")) Left(NotSelectMessage)
      else {
        // Fail closed (C101): an absent or unparseable estimate is a refusal, never 0 bytes.
        str(o, "totalBytesProcessed").flatMap(s => Try(s.toLong).toOption) match {
          case None                                => Left(NoEstimateMessage)
          case Some(bytes) if bytes > BillingCapBytes => Left(overCapMessage(bytes))
          case Some(_)                             => Right(o)
        }
      }
    })

  /** HEL-2321: the source's columns without running a query or reading a row: a query's dry run (BigQuery does not charge for it), a table's
   *  `tables.get`, whose `numRows` is the total. A reply without columns is that mode's "no columns" text. */
  def describe(config: BigQuerySourceConfig): Future[Either[String, BqResult]] = {
    val isQuery   = config.query.exists(_.trim.nonEmpty)
    val noColumns = if (isQuery) NoQueryColumnsMessage else NoTableColumnsMessage
    val reply =
      if (isQuery) dryRunReply(config).map(_.map(o => o -> None))
      else tableInfo(tableBase(config)).map(_.map(o => o -> str(o, "numRows").flatMap(s => Try(s.toLong).toOption)))
    reply.map(_.flatMap { case (o, total) =>
      keep(o.fields.get("schema"), Vector.empty).flatMap(_ => Either.cond(held.schema.nonEmpty, BqResult(held.schema, Vector.empty, total), noColumns))
    })
  }

  /** The real query (capped at 1 GiB billed), then `getQueryResults` pages until `want` rows are held or no token remains. */
  def query(config: BigQuerySourceConfig, want: Int): Future[Either[String, BqResult]] =
    send(
      HttpMethods.POST,
      url(s"projects/${enc(config.projectId)}/queries"),
      Some(queryBody(config, "maximumBytesBilled" -> JsString(BillingCapBytes.toString), "maxResults" -> JsNumber(page(want).toInt), "timeoutMs" -> JsNumber(pollMs)))
    ).flatMap {
      case Left(e)  => Future.successful(Left(e))
      case Right(v) => results(config, obj(v), want, None, None)
    }

  /** Walks a query's result pages. The schema comes from the first page that carries it (later pages repeat it and it is parsed once); the job
   *  reference (id and location) from the first response, which every later `getQueryResults` call names. */
  private def results(config: BigQuerySourceConfig, o: JsObject, want: Int, total: Option[Long], job: Option[(String, Option[String])]): Future[Either[String, BqResult]] = {
    val complete = o.fields.get("jobComplete").forall(_ == JsTrue)
    val ref      = o.fields.get("jobReference").map(obj).getOrElse(JsObject.empty)
    val jobRef   = job.orElse(str(ref, "jobId").map(id => (id, str(ref, "location").orElse(config.location))))
    val totalNow = totalOf(o).orElse(total)
    val token    = str(o, "pageToken")
    def next(id: String, location: Option[String], params: Seq[(String, String)], pause: FiniteDuration): Future[Either[String, BqResult]] =
      if (deadline.isOverdue()) Future.successful(Left(timeoutMessage))
      else
        pattern.after(pause)(
          send(HttpMethods.GET, url(s"projects/${enc(config.projectId)}/queries/${enc(id)}", params ++ location.map("location" -> _)))
        )(system).flatMap {
          case Left(e)  => Future.successful(Left(e))
          case Right(v) => results(config, obj(v), want, totalNow, jobRef)
        }
    keep(o.fields.get("schema"), rowsOf(o)) match {
      case Left(e) => Future.successful(Left(e))
      case Right(()) =>
        jobRef match {
          case None if !complete => Future.successful(Left("BigQuery did not return a job reference"))
          case Some((id, loc)) if !complete => next(id, loc, Seq("timeoutMs" -> pollMs.toString, "maxResults" -> page(want - held.size)), PollPause)
          case Some((id, loc)) if held.size < want && token.isDefined =>
            next(id, loc, Seq("pageToken" -> token.get, "maxResults" -> page(want - held.size)), Duration.Zero)
          case _ => Future.successful(Right(BqResult(held.schema, held.snapshot, totalNow)))
        }
    }
  }

  private def tableBase(config: BigQuerySourceConfig): String =
    s"projects/${enc(config.projectId)}/datasets/${enc(config.dataset.getOrElse(""))}/tables/${enc(config.table.getOrElse(""))}"

  /** Table mode: `tables.get` for the schema (base tables only), then `tabledata.list` pages. Bills no query bytes. The schema is parsed and
   *  counted inside `reads.extracting`, like a page's rows; a table with no schema keeps no columns. */
  def table(config: BigQuerySourceConfig, want: Int): Future[Either[String, BqResult]] = {
    val base = tableBase(config)
    tableInfo(base).flatMap {
      case Left(e) => Future.successful(Left(e))
      case Right(info) =>
        val parsed = info.fields.get("schema").map(BigQueryTypes.parseSchema).getOrElse(Vector.empty)
        reads.extracting(held.useSchema(parsed)).getOrElse(Left(timeoutMessage)) match {
          case Left(e)   => Future.successful(Left(e))
          case Right(()) => tableRows(base, want, None, None)
        }
    }
  }

  /** `tables.get`: the table object, base tables only. */
  private def tableInfo(base: String): Future[Either[String, JsObject]] =
    send(HttpMethods.GET, url(base)).map(_.flatMap { v =>
      val o = obj(v)
      str(o, "type").getOrElse("TABLE") match {
        case "TABLE" => Right(o)
        // The type is text from the response: only a known name is repeated, anything else is described without being echoed.
        case known @ ("VIEW" | "EXTERNAL" | "MATERIALIZED_VIEW" | "SNAPSHOT") =>
          Left(s"BigQuery table mode reads base tables only (this is a $known); ${BigQueryReader.UseQueryMode}")
        case _ => Left(s"BigQuery table mode reads base tables only (this is not a base table); ${BigQueryReader.UseQueryMode}")
      }
    })

  def tableCheck(config: BigQuerySourceConfig): Future[Either[String, Unit]] = tableInfo(tableBase(config)).map(_.map(_ => ()))

  private def tableRows(base: String, want: Int, token: Option[String], total: Option[Long]): Future[Either[String, BqResult]] =
    send(HttpMethods.GET, url(s"$base/data", Seq("maxResults" -> page(want - held.size, Some(held.schema.size))) ++ token.map("pageToken" -> _))).flatMap {
      case Left(e) => Future.successful(Left(e))
      case Right(v) =>
        val o   = obj(v)
        val tot = totalOf(o).orElse(total)
        keep(None, rowsOf(o)) match {
          case Left(e) => Future.successful(Left(e))
          case Right(()) =>
            str(o, "pageToken") match {
              case Some(t) if held.size < want => tableRows(base, want, Some(t), tot)
              case _                           => Future.successful(Right(BqResult(held.schema, held.snapshot, tot)))
            }
        }
    }
}

private[connectors] object BigQueryReader {
  val UseQueryMode: String = "create a new source that uses query mode (a saved source can't switch from a table to a query)"
}
