package com.helio.services.pipelines

import com.helio.domain.connectors.LargeReadGate
import com.helio.domain.model.PipelineId
import com.helio.testsupport.PagingRunHarness
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._
import spray.json.DefaultJsonProtocol._

import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future, Promise}
import scala.jdk.CollectionConverters._
import scala.util.Try

/** HEL-1012: per-source row cap and REST body limit, end to end through a real run (embedded Postgres, local stub server, real driver).
 *  R1 the over-1000 run, R2 the default stays exactly 1000, R4 live and persisted truncation reporting at the effective cap (primary and
 *  secondary), R3b a stored over-ceiling value fails the READ loudly, R5 the per-source body limit, R6/M11 the large-read permit, R8 the
 *  JSON-value budget of an opt-in body. */
class RowCapRunSpec extends AnyWordSpec with Matchers with PagingRunHarness {

  /** Records ACQUIRED / RELEASED into the harness's request log so the permit's scope is checked against the requests it covers. */
  private val recordingGate = new LargeReadGate(permits = 1, acquireTimeout = 300.millis) {
    override def withPermit[A](limit: Long, systemDefault: Long)(read: => Future[Either[String, A]])(implicit
        ec: ExecutionContext
    ): Future[Either[String, A]] =
      super.withPermit(limit, systemDefault) {
        if (limit > systemDefault) log.add("ACQUIRED")
        val f = read
        // RELEASED is logged inside the read future's own chain, so whoever awaits the gate's future (the run, or a test holding
        // the permit directly) observes it only after RELEASED is in the log.
        if (limit > systemDefault)
          f.transform { done =>
            log.add("RELEASED")
            done
          }
        else f
      }
  }
  override protected def largeReadGate: LargeReadGate = recordingGate

  private val pageOf500 = """{"style":"page","pageSizeParam":"size","pageSize":500}"""
  private val tenMiB    = 10L * 1024L * 1024L

  /** The failed run's error text exactly as the run-history record carries it. */
  private def errorLog(pid: PipelineId): String = historyJson(pid).fields("errorLog").convertTo[String]

  private def rows(n: Int): String = objs(1 to n)
  private def wide(n: Int, width: Int): String =
    (1 to n).map(i => s"""{"id":$i,"pad":"${"x" * width}"}""").mkString("[", ",", "]")

  extraBodies.put("/rows1500", _ => rows(1500))
  extraBodies.put("/rows1001", _ => rows(1001))
  extraBodies.put("/paged1500", page => pageSlice(page, 500, 1500))
  extraBodies.put("/rows10", _ => rows(10))
  extraBodies.put("/sec1500", page => pageSlice(page, 500, 1500))
  extraBodies.put("/body9mib", _ => wide(9000, 1000))
  extraBodies.put("/dense", _ => (1 to 800000).map(_ => "1").mkString("[", ",", "]"))
  extraBodies.put("/sleeper", _ => (1 to 11000).map(i => s"""{"player_id":"$i","meta":{"a":1,"b":[1,2]},"pad":"${"n" * 1250}"}""").mkString("[", ",", "]"))

  "a source with a rowCap above 1000" should {
    "return more than 1000 rows and report no truncation (R1)" in {
      val (pid, _) = seedWith("/rows1500", None, None, ""","rowCap":2000""")
      val result   = run(pid)
      result.rowCount shouldBe 1500
      result.sourceTruncated shouldBe false
      result.truncatedReads shouldBe empty
    }

    "return more than 1000 rows from a paged read (R1 paged)" in {
      val (pid, _) = seedWith("/paged1500", Some(pageOf500), None, ""","rowCap":2000""")
      run(pid).rowCount shouldBe 1500
    }
  }

  "a source with no rowCap" should {
    "cap at exactly 1000, truncated, reporting rowCap 1000 (R2)" in {
      val (pid, _) = seedWith("/rows1001", None, None, "")
      val result   = run(pid)
      result.rowCount shouldBe 1000
      result.sourceTruncated shouldBe true
      result.truncatedReads.head.rowCap shouldBe 1000
    }
  }

  "a run truncated at an overridden cap" should {
    "report the override live, in the notice, and in the persisted run record (R4)" in {
      val (pid, _) = seedWith("/rows1500", None, None, ""","rowCap":1200""")
      val result   = run(pid)
      result.rowCount shouldBe 1200
      result.truncatedReads.head.rowCap shouldBe 1200
      result.truncationNotice.get should include("1200-row run cap")
      val record = truncationJson(pid)
      record.fields("reads").asInstanceOf[JsArray].elements.head.asJsObject.fields("rowCap") shouldBe JsNumber(1200)
      record.fields("notice").convertTo[String] should include("1200-row run cap")
    }

    "report the override of a truncated SECONDARY read (R4 secondary)" in {
      val (pid, _, _) = seedJoin("/rows10", pageOf500, "/sec1500", pageOf500, secondaryExtra = ""","rowCap":1200""")
      val result      = run(pid)
      val secondary   = result.truncatedReads.find(_.dataSourceName.contains("sec1500")).get
      secondary.rowCap shouldBe 1200
      result.truncationNotice.get should include("1200-row run cap")
      val persisted = truncationJson(pid).fields("reads").asInstanceOf[JsArray].elements.map(_.asJsObject)
      persisted.find(_.fields("dataSourceName").convertTo[String].contains("sec1500")).get.fields("rowCap") shouldBe JsNumber(1200)
    }

    "read a persisted entry written before rowCap existed as the default cap 1000 (R4 legacy)" in {
      val (pid, _) = seedWith("/rows1001", None, None, "")
      run(pid)
      val raw      = await(db.run(sql"SELECT truncated_reads::text FROM pipeline_runs WHERE pipeline_id = ${pid.value}".as[String])).head.parseJson.asJsObject
      val stripped = JsObject(raw.fields + ("reads" -> JsArray(raw.fields("reads").asInstanceOf[JsArray].elements.map(r => JsObject(r.asJsObject.fields - "rowCap")))))
      await(db.run(sqlu"""UPDATE pipeline_runs SET truncated_reads = ${stripped.compactPrint}::jsonb WHERE pipeline_id = ${pid.value}"""))
      val reads = truncationJson(pid).fields("reads").asInstanceOf[JsArray].elements.head.asJsObject
      reads.fields("rowCap") shouldBe JsNumber(1000)
      truncationJson(pid).fields("notice").convertTo[String] should include("1000-row run cap")
    }
  }

  "a stored rowCap above the ceiling" should {
    "list the source but fail every read naming the source and the ceiling (R3b)" in {
      val (pid, ds) = seedWith("/rows1500", None, None, ""","rowCap":25001""")
      sourceJson(ds).fields("config").asJsObject.fields("rowCap") shouldBe JsNumber(25001)
      val failed = runEither(pid)
      failed shouldBe a[Left[_, _]]
      errorLog(pid) should (include("25000") and include("rowCap"))
    }
  }

  "a stored maxResponseBytes above the ceiling" should {
    "fail every read naming the source and the field, as a stored rowCap does" in {
      val (pid, _) = seedWith("/rows10", None, None, ""","maxResponseBytes":99999999999""")
      val failed   = runEither(pid)
      failed shouldBe a[Left[_, _]]
      errorLog(pid) should (include("paged-rows10") and include("maxResponseBytes") and include("16777216"))
    }
  }

  "a source's maxResponseBytes" should {
    "let a 9 MiB body through when raised and refuse it at the default (R5)" in {
      val (defaultPid, _) = seedWith("/body9mib", None, None, "")
      runEither(defaultPid) shouldBe a[Left[_, _]]
      val (raisedPid, _) = seedWith("/body9mib", None, None, s""","maxResponseBytes":$tenMiB""")
      run(raisedPid).rowCount shouldBe 1000
    }
  }

  "the large-read permit" should {
    "refuse an opt-in read with the busy error while the only permit is held, and let a default read proceed (R6)" in {
      val held = Promise[Either[String, Unit]]()
      val holder = recordingGate.withPermit(tenMiB, 8L * 1024L * 1024L)(held.future)
      val body = Try {
        val (optIn, _) = seedWith("/rows10", None, None, s""","maxResponseBytes":$tenMiB""")
        val busy       = runEither(optIn)
        busy shouldBe a[Left[_, _]]
        errorLog(optIn) should include("Server busy with other large source reads")
        val (plain, _) = seedWith("/rows10", None, None, "")
        run(plain).rowCount shouldBe 10
      }
      held.success(Right(()))
      // Wait for this read's RELEASED to be logged and the permit freed before the next test clears the shared log; the body's own
      // failure is rethrown first so a bounded-wait timeout never masks it.
      val released = Try(Await.result(holder, 10.seconds))
      body.get
      released.get
    }

    "be held from before the first page request until the rows exist, one permit per read (R6/M11 order)" in {
      log.clear()
      val (pid, _) = seedWith("/paged1500", Some(pageOf500), None, s""","rowCap":2000,"maxResponseBytes":$tenMiB""")
      run(pid).rowCount shouldBe 1500
      val events = log.asScala.toVector
      events.count(_ == "ACQUIRED") shouldBe 1
      events.count(_ == "RELEASED") shouldBe 1
      val acquired = events.indexOf("ACQUIRED")
      val released = events.indexOf("RELEASED")
      val requests = events.zipWithIndex.collect { case (e, i) if e.startsWith("/paged1500") => i }
      requests should have size 4 // three pages of 500 and the empty fourth that ends the read
      all(requests) should (be > acquired and be < released)
    }
  }

  "an opt-in body" should {
    "be refused with the value-budget error when it holds too many JSON values (R8)" in {
      val (pid, _) = seedWith("/dense", None, None, s""","maxResponseBytes":$tenMiB""")
      val failed   = runEither(pid)
      failed shouldBe a[Left[_, _]]
      errorLog(pid) should include("too many JSON values")
    }

    "admit a Sleeper-shaped document of about 14 MiB (R8)" in {
      val (pid, _) = seedWith("/sleeper", None, None, s""","maxResponseBytes":${16L * 1024L * 1024L}""")
      val result   = run(pid)
      result.rowCount shouldBe 1000
      result.sourceTruncated shouldBe true
      result.sourceAvailableRowCount shouldBe Some(11000L)
    }

    "read every row of the Sleeper-shaped document with rowCap 25000 and the body limit at the ceiling, untruncated (spec scenario)" in {
      val (pid, _) = seedWith("/sleeper", None, None, s""","rowCap":25000,"maxResponseBytes":${16L * 1024L * 1024L}""")
      val result   = run(pid)
      result.sourceRowCount shouldBe 11000L
      result.sourceTruncated shouldBe false
      result.truncatedReads shouldBe empty
    }

    "leave a default-limit dense body unscanned and unaffected (R8 default)" in {
      val (pid, _) = seedWith("/dense", None, None, "")
      val result   = run(pid)
      result.rowCount should be > 0
      result.sourceTruncated shouldBe true
    }
  }
}
