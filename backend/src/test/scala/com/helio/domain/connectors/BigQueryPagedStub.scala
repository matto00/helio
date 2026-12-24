package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.{BigQuerySourceConfig, UserId}
import org.apache.pekko.http.scaladsl.model.HttpResponse
import org.scalatest.Suite
import spray.json.JsNumber

import java.net.InetAddress
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentLinkedQueue
import scala.concurrent.duration._
import scala.concurrent.{Await, Future}
import scala.jdk.CollectionConverters._
import scala.util.Success

/** HEL-2218: a BigQuery stub that honours `maxResults`, as the real service does: a data request for `n` rows is answered with at most `n` rows
 *  of a table of STRING columns, from the requested offset, compact JSON, and a `pageToken` while rows remain. Nothing is cached: a page is built
 *  when asked for, so 25,001 rows of 50 columns are never held by the stub. A cell holds no character that JSON would escape.
 *
 *  It records every data reply (`Reply`), so a test sees the `maxResults` asked, the rows and bytes answered and the number of data requests. */
trait BigQueryPagedStub extends BigQueryStub { this: Suite =>

  /** A table of `total` rows and `cols` STRING columns; `cell(row, col)` is 1-based. */
  final case class Table(cols: Int, total: Int, cell: (Int, Int) => String) {
    def fieldNames: Seq[String] = (1 to cols).map(c => s"c$c")
    def schema: String          = schemaOf(fieldNames.map(field(_, "STRING")): _*)
  }

  /** One data reply: `maxResults` as asked, the offset it started at, the rows and the UTF-8 bytes of its body. */
  final case class Reply(maxResults: Int, offset: Int, rows: Int, bytes: Int)

  private val replyLog = new ConcurrentLinkedQueue[Reply]()
  protected def replies: List[Reply] = replyLog.asScala.toList
  protected def dataRequests: Int    = replyLog.size

  protected def rowsJson(t: Table, offset: Int, n: Int): String = {
    val sb = new StringBuilder()
    sb.append('[')
    var r = offset + 1
    while (r <= offset + n) {
      if (r > offset + 1) sb.append(',')
      sb.append("""{"f":[""")
      var c = 1
      while (c <= t.cols) {
        if (c > 1) sb.append(',')
        sb.append("""{"v":"""").append(t.cell(r, c)).append("\"}")
        c += 1
      }
      sb.append("]}")
      r += 1
    }
    sb.append(']').toString
  }

  private def utf8(s: String): Int = s.getBytes(StandardCharsets.UTF_8).length

  private def queryParam(s: Seen, key: String): Option[String] = s.query.split("&").collectFirst { case p if p.startsWith(s"$key=") => p.stripPrefix(s"$key=") }

  /** The query-mode body of the page of `n` rows at `offset`. */
  protected def queryBody(t: Table, offset: Int, n: Int): String = {
    val next  = offset + n
    val token = if (next < t.total) s""","pageToken":"p$next"""" else ""
    s"""{"jobComplete":true,"jobReference":{"projectId":"my-project","jobId":"j1","location":"EU"},"schema":${t.schema},"rows":${rowsJson(t, offset, n)},"totalRows":"${t.total}"$token}"""
  }

  /** The table-mode body (`tabledata.list`) of the page of `n` rows at `offset`. */
  protected def tableBody(t: Table, offset: Int, n: Int): String = {
    val next  = offset + n
    val token = if (next < t.total) s""","pageToken":"p$next"""" else ""
    s"""{"rows":${rowsJson(t, offset, n)},"totalRows":"${t.total}"$token}"""
  }

  private def answer(t: Table, asked: Int, offset: Int, body: (Table, Int, Int) => String): HttpResponse = {
    val n    = math.max(0, math.min(asked, t.total - offset))
    val text = body(t, offset, n)
    replyLog.add(Reply(asked, offset, n, utf8(text)))
    jsonOk(text)
  }

  /** Query mode: the dry run, the first page (`maxResults` in the POST body) and every `getQueryResults` page. */
  protected def serveQuery(t: Table): Unit = {
    replyLog.clear(); seen.clear()
    script = s =>
      if (s.method == "POST" && s.isDryRun) dryRun(Some("SELECT"), 10)
      else if (s.method == "POST") answer(t, s.json.fields.get("maxResults").collect { case JsNumber(n) => n.toInt }.getOrElse(t.total), 0, queryBody)
      else answer(t, queryParam(s, "maxResults").map(_.toInt).getOrElse(t.total), queryParam(s, "pageToken").fold(0)(_.stripPrefix("p").toInt), queryBody)
  }

  /** Table mode: `tables.get` and every `tabledata.list` page. */
  protected def serveTable(t: Table): Unit = {
    replyLog.clear(); seen.clear()
    script = s =>
      if (s.path.endsWith("/data")) answer(t, queryParam(s, "maxResults").map(_.toInt).getOrElse(t.total), queryParam(s, "pageToken").fold(0)(_.stripPrefix("p").toInt), tableBody)
      else jsonOk(s"""{"type":"TABLE","schema":${t.schema}}""")
  }

  /** A driver on the real limits and shared pools, with a long deadline so a slow machine never turns a read into a timeout. */
  private class WideDriver extends BigQueryConnectorDriver(null, (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))), (_, _) => false, 120.seconds, ownerGate = flagOn)(bqSystem) {
    override protected def apiBase: String = apiBaseUrl
    override protected def loadKey(config: BigQuerySourceConfig, ownerId: UserId): Future[Either[String, ServiceAccountKey]] =
      Future.successful(ServiceAccountKey.parse(validKeyJson))
    override protected def accessToken(key: ServiceAccountKey): Future[Either[String, String]] = Future.successful(Right("test-token"))
  }

  protected val queryConfig: BigQuerySourceConfig = cfg()
  protected val tableConfig: BigQuerySourceConfig = cfg(query = None, dataset = Some("ds"), table = Some("t"))

  /** One read of up to `maxRows` rows on a run's own rows unit (so the shared pool is charged as a run charges it), closed afterwards. */
  protected def readRows(config: BigQuerySourceConfig, maxRows: Int): Either[String, FetchOutcome] = {
    val hold = new RowsHold(new WeightedReadPool(SourceReadLimits.SourceRowsPoolBytes, SourceReadLimits.SourceRowsFairnessMillis), ClaimBudget.request())
    try Await.result(new WideDriver().fetchInUnit(config, maxRows, caller.id, hold), 120.seconds)
    finally hold.close()
  }
}
