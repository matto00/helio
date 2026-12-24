package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.{BigQuerySourceConfig, UserId}
import org.apache.pekko.http.scaladsl.model.{HttpResponse, StatusCodes}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.net.InetAddress
import java.util.concurrent.atomic.AtomicLong
import scala.concurrent.duration._
import scala.concurrent.{Await, Future}
import scala.util.Success

/** HEL-2211: a BigQuery read stops once the rows it holds pass the total limit (192 MB), however many pages it took, in both modes, and the
 *  shared source-rows pool sees page one's rows before page two is requested. These tests use the real limit and a real `RowsHold`, so they
 *  compile and run on the code as it was before the fix. */
class BigQueryReadTotalLimitSpec extends AnyWordSpec with Matchers with BigQueryStub {

  private class TestDriver extends BigQueryConnectorDriver(null, (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))), (_, _) => false, ownerGate = flagOn)(bqSystem) {
    override protected def apiBase: String = apiBaseUrl
    override protected def loadKey(config: BigQuerySourceConfig, ownerId: UserId): Future[Either[String, ServiceAccountKey]] =
      Future.successful(ServiceAccountKey.parse(validKeyJson))
    override protected def accessToken(key: ServiceAccountKey): Future[Either[String, String]] = Future.successful(Right("test-token"))
  }

  private val schema      = schemaOf(field("blob", "STRING"))
  private val CellChars   = 1300000
  private val RowsPerPage = 5
  // HEL-2218: the estimate follows the heap (about 7.3 MB a page, not the 13 MB the old estimate charged), so 192 MB is about 26 pages: 40 pages are on offer.
  private val AllPages    = 40

  /** A page of five 1.3-million-character cells: about 6.5 MB on the wire, under the 8 MiB page limit, about 6.5 MB once held (one byte a character), priced at about 7.3 MB. */
  private val pageRows: String = rowsOf(Seq.fill(RowsPerPage)(rowOf(Some("x" * CellChars))): _*)
  private val fields: Vector[BqField]     = Vector(BqField("blob", "STRING", "NULLABLE", Vector.empty))
  private val rowsOnAPage: Vector[JsValue] = pageRows.parseJson.asInstanceOf[JsArray].elements

  private def tokenOf(s: Seen): Option[String] = s.query.split("&").collectFirst { case p if p.startsWith("pageToken=") => p.stripPrefix("pageToken=") }
  private def pageNumber(token: Option[String]): Int = token.fold(1)(_.stripPrefix("p").toInt + 1)
  private def next(page: Int): String = if (page < AllPages) s""","pageToken":"p$page"""" else ""

  private def queryScript(onPage: Seen => Unit): Seen => HttpResponse = s => {
    if (s.method == "POST" && s.isDryRun) dryRun(Some("SELECT"), 10)
    else {
      onPage(s)
      val page = if (s.method == "POST") 1 else pageNumber(tokenOf(s))
      jsonOk(s"""{"jobComplete":true,"jobReference":{"projectId":"my-project","jobId":"j1","location":"EU"},"schema":$schema,"rows":$pageRows,"totalRows":"100"${next(page)}}""")
    }
  }

  private def tableScript(onPage: Seen => Unit): Seen => HttpResponse = s =>
    if (s.path.endsWith("/data")) {
      onPage(s)
      jsonOk(s"""{"rows":$pageRows,"totalRows":"100"${next(pageNumber(tokenOf(s)))}}""")
    }
    else jsonOk(s"""{"type":"TABLE","schema":$schema}""")

  private val tableConfig = cfg(query = None, dataset = Some("ds"), table = Some("t"))

  private def read(config: BigQuerySourceConfig, maxRows: Int, hold: RowsHold): Either[String, FetchOutcome] =
    Await.result(new TestDriver().fetchInUnit(config, maxRows, caller.id, hold), 60.seconds)

  private def newHold(): RowsHold =
    new RowsHold(new WeightedReadPool(SourceReadLimits.SourceRowsPoolBytes, SourceReadLimits.SourceRowsFairnessMillis), ClaimBudget.request())

  private def pagesRequested: Int = seenList.count(s => s.method == "GET" && (s.path.endsWith("/data") || s.path.contains("/queries/")))

  private val TotalMessage = "The BigQuery result is larger than the 192 MB"

  private def refused(out: Either[String, FetchOutcome]): String = {
    withClue("the read returned rows instead of stopping at the total limit: ") { out.isLeft shouldBe true }
    out.left.toOption.get
  }

  for ((mode, config, script) <- Seq(("query", cfg(), queryScript(_ => ())), ("table", tableConfig, tableScript(_ => ())))) {
    s"a $mode-mode read of pages that each fit the page limit" should {
      "stop with the total-size message once the rows it holds pass 192 MB, and request no further page" in {
        seen.clear(); script0(script)
        val hold = newHold()
        try {
          val message = refused(read(config, SourceReadLimits.DefaultRowCap, hold))
          message should startWith(TotalMessage)
          SourceReadLimits.isLimitError(message) shouldBe true
          // 192 MB at about 7.3 MB a page is 26 pages: the read must not go on to the last two of the forty.
          withClue(s"pages requested: ") { pagesRequested should be < (AllPages - 1) }
        } finally hold.close()
      }

      "count page one in the shared pool before the request for page two arrives" in {
        val atPageTwo = new AtomicLong(-1L)
        val hold      = newHold()
        val claim     = SourceReadLimits.restClaimBytes(11)
        val watch: Seen => Unit = s =>
          if (atPageTwo.get == -1L && (if (mode == "query") s.method == "GET" && tokenOf(s).isDefined else s.path.endsWith("/data") && tokenOf(s).isDefined))
            atPageTwo.set(hold.heldBytes)
        seen.clear(); script0(if (mode == "query") queryScript(watch) else tableScript(watch))
        try {
          read(config, 10, hold)
          // Page one holds five rows. Its estimate is far above the opening claim, so the pool use has to have grown past the claim by then.
          val built   = rowsOnAPage.size.toLong * CellChars // the cells' own characters, a byte each: a floor of the heap page one holds
          val pageOne = BigQueryRowEstimate.schemaBytes(fields) + rowsOnAPage.map(BigQueryRowEstimate.rowBytes(fields, _)).sum
          withClue(s"held when page two was requested (claim $claim, built rows $built, estimate $pageOne): ") {
            atPageTwo.get should be >= built
            atPageTwo.get shouldBe pageOne // the schema and page one, counted before page two was asked for
          }
        } finally hold.close()
      }
    }
  }

  private def script0(f: Seen => HttpResponse): Unit = script = f
}
