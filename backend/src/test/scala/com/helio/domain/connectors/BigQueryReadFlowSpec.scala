package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.UserId
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, HttpResponse}
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import scala.concurrent.duration._
import scala.concurrent.{Await, Future}

/** HEL-2211: the paths of a BigQuery read that are not the limit itself: ordinary multi-page reads, empty pages, a stalled reply, waits for the
 *  owner's slots, and rows that arrive before a schema. Injected pools and short limits (`BigQueryReadSupport`). */
class BigQueryReadFlowSpec extends AnyWordSpec with Matchers with BigQueryReadSupport {

  private def values(out: FetchOutcome, column: String): Vector[JsValue] = out.rows.map(_.asJsObject.fields(column))
  private def timeoutText(seconds: Int): String = s"BigQuery query did not finish within $seconds s"

  "an ordinary multi-page read" should {
    for ((mode, config) <- Seq("query" -> cfg(), "table" -> tableConfig)) {
      s"return every row in order, in $mode mode" in {
        val pools = new Pools()
        reset(if (mode == "query") queryScript(3)(n => (textSchema, pageRows(n, 4))) else tableScript(3)(n => pageRows(n, 4)))
        val out = fetch(new PooledDriver(pools), config).toOption.get
        values(out, "n") shouldBe (1 to 12).map(i => JsNumber(i)).toVector
        out.truncated shouldBe false
        pageRequests shouldBe 3
        awaitIdle(pools); pools.idle shouldBe true
      }

      s"truncate at the row cap and ask for no more pages, in $mode mode" in {
        reset(if (mode == "query") queryScript(5)(n => (textSchema, pageRows(n, 4))) else tableScript(5)(n => pageRows(n, 4)))
        val out = fetch(new PooledDriver(), config, maxRows = 5).toOption.get
        values(out, "n") shouldBe (1 to 5).map(i => JsNumber(i)).toVector
        out.truncated shouldBe true
        pageRequests shouldBe 2 // 4 rows, then 4 more: six rows are held and the sixth proves the truncation
      }
    }

    "keep the schema of the first page and ignore the schemas later pages repeat" in {
      val other = schemaOf(field("zzz", "STRING"))
      reset(queryScript(2)(n => (if (n == 1) textSchema else other, pageRows(n, 2))))
      val out = fetch(new PooledDriver(), cfg()).toOption.get
      out.rows.head.asJsObject.fields.keySet shouldBe Set("a", "n")
      out.rows should have size 4
    }
  }

  "pages with no rows" should {
    "end in the timeout message at the deadline with no rows held" in {
      val pools = new Pools()
      val claim = SourceReadLimits.bigQueryClaimBytes(101)
      @volatile var peak = 0L
      reset(queryScript(Int.MaxValue, _ => peak = math.max(peak, pools.rows.inUse))(_ => (textSchema, "[]")))
      val result = fetch(new PooledDriver(pools, total = 2.seconds), cfg())
      result shouldBe Left(timeoutText(2))
      peak should be <= claim // nothing but the opening claim ever sat in the rows pool
      awaitIdle(pools); pools.idle shouldBe true
    }
  }

  "an amplified nested column" should {
    "be refused before its text is built" in {
      val pools = new Pools()
      val names = (1 to 5).map(i => field(("n" * 200) + i, "STRING")).toVector
      val schema = schemaOf(s"""{"name":"r","type":"RECORD","mode":"REPEATED","fields":[${names.mkString(",")}]}""")
      val element = """{"v":{"f":[{"v":"a"},{"v":"b"},{"v":"c"},{"v":"d"},{"v":"e"}]}}"""
      val row     = s"""{"f":[{"v":[${Seq.fill(3000)(element).mkString(",")}]}]}"""
      reset(queryScript(1)(_ => (schema, s"[$row]")))
      // The wire row is about 190 KB; the text it would print is about 3.3 MB and is estimated at twice that, over a 2 MB limit.
      val result = fetch(new PooledDriver(pools, budget = 2L * 1024 * 1024), cfg())
      result shouldBe Left(SourceReadLimits.BigQueryTotalMessage)
      awaitIdle(pools); pools.idle shouldBe true
    }
  }

  "a row over the limit" should {
    "be refused before it is built (a row the builder cannot build is still refused by its estimate)" in {
      // The repeated column's first item is a bare string, which `BigQueryTypes.row` cannot decode (it throws). The estimate is taken first, so the
      // read ends with the limit message; a read that built the row first would end with the generic failure.
      val schema = schemaOf(field("r", "STRING", "REPEATED"))
      val row    = s"""{"f":[{"v":["x",{"v":"${"y" * 5000}"}]}]}"""
      reset(queryScript(1)(_ => (schema, s"[$row]")))
      fetch(new PooledDriver(budget = 4000L), cfg()) shouldBe Left(SourceReadLimits.BigQueryTotalMessage)
    }
  }

  "a reply that never ends" should {
    "give the timeout message at the deadline and give its reservations back" in {
      val pools = new Pools()
      reset(s =>
        if (s.isDryRun) dryRun(Some("SELECT"), 10)
        else HttpResponse(entity = HttpEntity.Default(ContentTypes.`application/json`, 1000L, Source.single(ByteString("{")).concat(Source.never[ByteString])))
      )
      fetch(new PooledDriver(pools, total = 2.seconds), cfg()) shouldBe Left(timeoutText(2))
      awaitIdle(pools); pools.idle shouldBe true
    }
  }

  "the pools a BigQuery read waits on" should {
    "wait at most 10 s, never longer than an injected shorter wait, and keep the shared pools and the density budget" in {
      val shared = new Pools(acquireTimeout = 30.seconds, budgetBytes = 12345L)
      val view   = new PooledDriver(shared).requestPools
      view.acquireTimeout shouldBe SourceReadLimits.SourceRowsRequestWaitSeconds.seconds
      (view.body, view.parse, view.slots) shouldBe ((shared.body, shared.parse, shared.slots))
      view.budgetBytes shouldBe 12345L
      new PooledDriver(new Pools(acquireTimeout = 300.millis)).requestPools.acquireTimeout shouldBe 300.millis
    }
  }

  "the server-side wait of a query" should {
    "be at most 2 s on the first call and on every poll of an incomplete answer" in {
      reset(s =>
        if (s.isDryRun) dryRun(Some("SELECT"), 10)
        else if (s.method == "POST") jsonOk("""{"jobComplete":false,"jobReference":{"jobId":"j1","location":"EU"}}""")
        else queryScript(1)(_ => (textSchema, pageRows(1, 2)))(s)
      )
      fetch(new PooledDriver(), cfg()).isRight shouldBe true
      val first = realQueries.head.json.fields("timeoutMs").asInstanceOf[JsNumber].value.toLong
      val poll  = seenList.find(s => s.method == "GET" && s.path.contains("/queries/")).get.query.split("&").collectFirst { case p if p.startsWith("timeoutMs=") => p.stripPrefix("timeoutMs=").toLong }.get
      first should be <= 2000L
      poll should be <= 2000L
    }
  }

  "a wait for the owner's request slots" should {
    "end in the timeout message when it crosses the deadline, and send no request" in {
      val pools = new Pools()
      (1 to 4).foreach(_ => pools.slots.acquire(caller.id.value, 1.second))
      reset(queryScript(1)(_ => (textSchema, pageRows(1, 2))))
      try {
        fetch(new PooledDriver(pools, total = 1.second), cfg()) shouldBe Left(timeoutText(1))
        seenList shouldBe empty
      } finally (1 to 4).foreach(_ => pools.slots.release(caller.id.value))
    }

    "end in the busy refusal when the slots stay taken past the wait, and send no request" in {
      val pools = new Pools(acquireTimeout = 300.millis)
      (1 to 4).foreach(_ => pools.slots.acquire(caller.id.value, 1.second))
      reset(queryScript(1)(_ => (textSchema, pageRows(1, 2))))
      try {
        fetch(new PooledDriver(pools), cfg()) shouldBe Left(SourceReadLimits.PerPrincipalBusyMessage)
        seenList shouldBe empty
      } finally (1 to 4).foreach(_ => pools.slots.release(caller.id.value))
    }

    "be taken under the caller's id for a connection test and for schema inference" in {
      val pools = new Pools()
      @volatile var heldAtRequest = 0
      reset(s => { heldAtRequest = math.max(heldAtRequest, pools.slots.held("00000000-0000-0000-0000-0000000000aa")); queryScript(1)(_ => (textSchema, pageRows(1, 2)))(s) })
      val keySource = () => Future.successful(ServiceAccountKey.parse(validKeyJson))
      val other     = UserId("00000000-0000-0000-0000-0000000000aa")
      Await.result(new PooledDriver(pools).testWithKey(cfg(), keySource, other), 20.seconds) shouldBe Right(())
      heldAtRequest shouldBe 1
      heldAtRequest = 0
      Await.result(new PooledDriver(pools).inferSchemaWithKey(cfg(), keySource, other), 20.seconds).isRight shouldBe true
      heldAtRequest shouldBe 1
    }
  }

  "rows that arrive before any schema" should {
    "fail the read with a fixed message, never return rows without their columns" in {
      reset(s =>
        if (s.isDryRun) dryRun(Some("SELECT"), 10)
        else jsonOk(s"""{"jobComplete":true,"jobReference":{"jobId":"j1"},"rows":${pageRows(1, 2)},"totalRows":"2"}""")
      )
      fetch(new PooledDriver(), cfg()) shouldBe Left(BigQueryHeldRows.NoSchemaMessage)
    }
  }
}
