package com.helio.domain.connectors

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

/** HEL-527: what one BigQuery read produced: the result schema, the rows held (at most the `want` asked for) and BigQuery's own row total. */
private[connectors] final case class BqResult(schema: Vector[BqField], rows: Vector[JsValue], total: Option[Long])

/** HEL-527: the REST calls of one BigQuery read, from the v2 discovery document (revision 20261203):
 *  `jobs.query` (`POST projects/{p}/queries`), `jobs.getQueryResults` (`GET projects/{p}/queries/{jobId}`), `tables.get` and `tabledata.list`.
 *  One instance serves one read: `deadline` is the read's single 30 s budget, covering the token and every call and page.
 *  `issue` sends a request through the SSRF-guarded transport and parses the JSON body (a non-2xx status is its `Left`). */
private[connectors] final class BigQueryReader(
    apiBase: String,
    issue: HttpRequest => Future[Either[String, JsValue]],
    deadline: Deadline,
    totalTimeout: FiniteDuration,
    token: String,
    system: ClassicActorSystemProvider
)(implicit ec: ExecutionContext) {

  import BigQueryConnectorDriver._

  private val PollPause = 200.millis

  def timeoutMessage: String = s"BigQuery query did not finish within ${totalTimeout.toSeconds} s"

  private def enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
  private def url(path: String, query: Seq[(String, String)] = Nil): String =
    apiBase + path + (if (query.isEmpty) "" else query.map { case (k, v) => s"$k=${enc(v)}" }.mkString("?", "&", ""))

  private def send(method: HttpMethod, u: String, body: Option[JsObject] = None): Future[Either[String, JsValue]] =
    if (deadline.isOverdue()) Future.successful(Left(timeoutMessage))
    else
    {
      // The access token rides on the request as the redaction attribute (HEL-504 D9): the issuer scrubs it out of an upstream error body, and
      // the same scrub is applied again to the error text that comes back. A message built from a successful response is not covered by
      // this: such a message must not repeat response text (see `tableSchema`).
      val request = RestTokenRedaction.attach(
        HttpRequest(method, Uri(u), headers = List(Authorization(OAuth2BearerToken(token))),
          entity = body.fold(HttpEntity.Empty: RequestEntity)(b => HttpEntity(ContentTypes.`application/json`, b.compactPrint))),
        token
      )
      issue(request).map(_.left.map(e => s"BigQuery request failed: ${RestTokenRedaction.scrub(request, e)}"))
    }

  private def obj(v: JsValue): JsObject = v match { case o: JsObject => o; case _ => JsObject.empty }
  private def str(o: JsObject, k: String): Option[String] = o.fields.get(k).collect { case JsString(s) => s }
  private def rowsOf(o: JsObject): Vector[JsValue] = o.fields.get("rows").collect { case JsArray(r) => r }.getOrElse(Vector.empty)
  private def totalOf(o: JsObject): Option[Long] = str(o, "totalRows").flatMap(s => Try(s.toLong).toOption)
  private def remainingMs: Long = math.max(1000L, deadline.timeLeft.toMillis)
  private def page(want: Int): String = math.min(want, 10000).toString

  private def queryBody(config: BigQuerySourceConfig, extra: (String, JsValue)*): JsObject =
    JsObject(Map[String, JsValue]("query" -> JsString(config.query.getOrElse("")), "useLegacySql" -> JsFalse) ++
      config.location.map(l => "location" -> JsString(l)) ++ extra)

  /** The dry run: BigQuery must report the statement type `SELECT` (the authoritative read-only check) and an estimate within 1 GiB. */
  def dryRun(config: BigQuerySourceConfig): Future[Either[String, Unit]] =
    send(HttpMethods.POST, url(s"projects/${enc(config.projectId)}/queries"), Some(queryBody(config, "dryRun" -> JsTrue))).map(_.flatMap { v =>
      val o = obj(v)
      if (!str(o, "statementType").contains("SELECT")) Left(NotSelectMessage)
      else {
        // Fail closed (C101): an absent or unparseable estimate is a refusal, never 0 bytes.
        str(o, "totalBytesProcessed").flatMap(s => Try(s.toLong).toOption) match {
          case None                                => Left(NoEstimateMessage)
          case Some(bytes) if bytes > BillingCapBytes => Left(overCapMessage(bytes))
          case Some(_)                             => Right(())
        }
      }
    })

  /** The real query (capped at 1 GiB billed), then `getQueryResults` pages until `want` rows are held or no token remains. */
  def query(config: BigQuerySourceConfig, want: Int): Future[Either[String, BqResult]] =
    send(
      HttpMethods.POST,
      url(s"projects/${enc(config.projectId)}/queries"),
      Some(queryBody(config, "maximumBytesBilled" -> JsString(BillingCapBytes.toString), "maxResults" -> JsNumber(page(want).toInt), "timeoutMs" -> JsNumber(remainingMs)))
    ).flatMap {
      case Left(e)  => Future.successful(Left(e))
      case Right(v) => results(config, obj(v), want, None, None)
    }

  /** Walks a query's result pages. `schema` comes from the first page that carries it; the job reference (id and location) from the
   *  first response, which every later `getQueryResults` call names. */
  private def results(config: BigQuerySourceConfig, o: JsObject, want: Int, held: Option[BqResult], job: Option[(String, Option[String])]): Future[Either[String, BqResult]] = {
    val complete = o.fields.get("jobComplete").forall(_ == JsTrue)
    val ref      = o.fields.get("jobReference").map(obj).getOrElse(JsObject.empty)
    val jobRef   = job.orElse(str(ref, "jobId").map(id => (id, str(ref, "location").orElse(config.location))))
    val schema   = o.fields.get("schema").map(BigQueryTypes.parseSchema).filter(_.nonEmpty).orElse(held.map(_.schema)).getOrElse(Vector.empty)
    val soFar    = BqResult(schema, held.map(_.rows).getOrElse(Vector.empty) ++ rowsOf(o), totalOf(o).orElse(held.flatMap(_.total)))
    val token    = str(o, "pageToken")
    def next(id: String, location: Option[String], params: Seq[(String, String)], pause: FiniteDuration): Future[Either[String, BqResult]] =
      if (deadline.isOverdue()) Future.successful(Left(timeoutMessage))
      else
        pattern.after(pause)(
          send(HttpMethods.GET, url(s"projects/${enc(config.projectId)}/queries/${enc(id)}", params ++ location.map("location" -> _)))
        )(system).flatMap {
          case Left(e)  => Future.successful(Left(e))
          case Right(v) => results(config, obj(v), want, Some(soFar), jobRef)
        }
    jobRef match {
      case None if !complete => Future.successful(Left("BigQuery did not return a job reference"))
      case Some((id, loc)) if !complete => next(id, loc, Seq("timeoutMs" -> remainingMs.toString, "maxResults" -> page(want)), PollPause)
      case Some((id, loc)) if soFar.rows.size < want && token.isDefined =>
        next(id, loc, Seq("pageToken" -> token.get, "maxResults" -> page(want - soFar.rows.size)), Duration.Zero)
      case _ => Future.successful(Right(soFar))
    }
  }

  /** Table mode: `tables.get` for the schema (base tables only), then `tabledata.list` pages. Bills no query bytes. */
  def table(config: BigQuerySourceConfig, want: Int): Future[Either[String, BqResult]] = {
    val base = s"projects/${enc(config.projectId)}/datasets/${enc(config.dataset.getOrElse(""))}/tables/${enc(config.table.getOrElse(""))}"
    tableSchema(base).flatMap {
      case Left(e)       => Future.successful(Left(e))
      case Right(schema) => tableRows(base, schema, want, None, Vector.empty, None)
    }
  }

  def tableSchema(base: String): Future[Either[String, Vector[BqField]]] =
    send(HttpMethods.GET, url(base)).map(_.flatMap { v =>
      val o = obj(v)
      str(o, "type").getOrElse("TABLE") match {
        case "TABLE" => Right(o.fields.get("schema").map(BigQueryTypes.parseSchema).getOrElse(Vector.empty))
        // The type is text from the response: only a known name is repeated, anything else is described without being echoed.
        case known @ ("VIEW" | "EXTERNAL" | "MATERIALIZED_VIEW" | "SNAPSHOT") =>
          Left(s"BigQuery table mode reads base tables only (this is a $known); use query mode")
        case _ => Left("BigQuery table mode reads base tables only (this is not a base table); use query mode")
      }
    })

  def tableCheck(config: BigQuerySourceConfig): Future[Either[String, Unit]] =
    tableSchema(s"projects/${enc(config.projectId)}/datasets/${enc(config.dataset.getOrElse(""))}/tables/${enc(config.table.getOrElse(""))}").map(_.map(_ => ()))

  private def tableRows(base: String, schema: Vector[BqField], want: Int, token: Option[String], held: Vector[JsValue], total: Option[Long]): Future[Either[String, BqResult]] =
    send(HttpMethods.GET, url(s"$base/data", Seq("maxResults" -> page(want - held.size)) ++ token.map("pageToken" -> _))).flatMap {
      case Left(e) => Future.successful(Left(e))
      case Right(v) =>
        val o    = obj(v)
        val rows = held ++ rowsOf(o)
        val tot  = totalOf(o).orElse(total)
        str(o, "pageToken") match {
          case Some(t) if rows.size < want => tableRows(base, schema, want, Some(t), rows, tot)
          case _                           => Future.successful(Right(BqResult(schema, rows, tot)))
        }
    }
}
