package com.helio.services.pipelines

import com.helio.testsupport.PagingRunHarness
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import com.helio.domain.model.PipelineId
import slick.jdbc.PostgresProfile.api._
import spray.json._
import spray.json.DefaultJsonProtocol._

/** HEL-1901: the run record of a paged REST source that stops early without an error. Behavioural throughout: request
 *  counts at the stub and the raw run-history JSON. Tests labelled GUARD pin a false positive (they pass on main by
 *  construction and are each paired with a mutation in the change's mutations.md). */
class RestPagingEarlyStopRunSpec extends AnyWordSpec with Matchers with PagingRunHarness {

  private val clampMessage =
    "Paging stopped after page 1: the server returned 2 rows when 4 were requested, but more rows exist. The server likely limits page size to 2; set pageSize (or limit) to 2 or lower."

  "a clamped page size on page one" should {
    "probe page two exactly once and keep page one's rows" in {
      log.clear()
      val (pid, _) = seed("/clamp", pageClamp)
      val result   = run(pid)
      requestsTo("/clamp") should have size 2
      result.rowCount shouldBe 2
    }

    "put a page_size_clamped entry with the clamp message in raw run history, and change nothing else in the record" in {
      val (pid, _) = seed("/clamp", pageClamp)
      run(pid)
      val stops = pagingStops(pid).get
      stops should have size 1
      val e = stops.head.asJsObject.fields
      e("dataSourceName") shouldBe JsString("paged-clamp")
      e("reason") shouldBe JsString("page_size_clamped")
      e("rowsRead") shouldBe JsNumber(2)
      e("requestedPageSize") shouldBe JsNumber(4)
      e("returnedPageSize") shouldBe JsNumber(2)
      e("message") shouldBe JsString(clampMessage)
      e.keySet should not contain "dataSourceId"
      val t = truncationJson(pid).fields
      t("truncated") shouldBe JsBoolean(false)
      t("reads") shouldBe JsArray()
      t.get("notice") shouldBe None
    }

    "record a dry run's early stop too" in {
      val (pid, _) = seed("/clamp", pageClamp)
      run(pid, dry = true)
      pagingStops(pid).get should have size 1
    }

    "record an offset source whose server serves fewer rows than limit, probing at offset = rows received" in {
      log.clear()
      val (pid, _) = seed("/offclamp", offsetClamp)
      run(pid)
      requestsTo("/offclamp") should have size 2
      requestsTo("/offclamp").last should include("offset=2")
      pagingStops(pid).get.head.asJsObject.fields("reason") shouldBe JsString("page_size_clamped")
    }

    "name a clamped join secondary, with the primary's own entries first" in {
      val (pid, _, _) = seedJoin("/clamp", pageClamp, "/toggle", pageClamp)
      run(pid)
      val names = pagingStops(pid).get.map(_.asJsObject.fields("dataSourceName").convertTo[String])
      names shouldBe Vector("paged-clamp", "paged-toggle")
    }

    "name only the secondary when only the secondary is clamped" in {
      val (pid, _, _) = seedJoin("/fits", pageClamp, "/clamp", pageClamp)
      run(pid)
      pagingStops(pid).get.map(_.asJsObject.fields("dataSourceName")) shouldBe Vector(JsString("paged-clamp"))
    }
  }

  "a missing next-page path on page one" should {
    "put a next_path_missing entry in raw run history and make exactly one request" in {
      log.clear()
      val (pid, _) = seed("/curmiss", cursorPath, Some("data"))
      run(pid)
      requestsTo("/curmiss") should have size 1
      val e = pagingStops(pid).get.head.asJsObject.fields
      e("reason") shouldBe JsString("next_path_missing")
      e("path") shouldBe JsString("meta.next")
      e("message") shouldBe JsString(
        "Paging stopped after page 1: meta.next was not found in the response, but the response indicates more pages. Check the next-page path."
      )
    }
  }

  "the persisted record" should {
    "carry an empty pagingStops for a run with no early stop" in {
      val (pid, _) = seed("/fits", pageClamp)
      run(pid)
      pagingStops(pid) shouldBe Some(Vector.empty)
    }

    "carry an empty pagingStops for a failed run" in {
      val (pid, _) = seed("/fail", pageClamp)
      runEither(pid) shouldBe a[Left[_, _]]
      pagingStops(pid) shouldBe Some(Vector.empty)
    }

    "read a row written before this field back with pagingStops absent, never empty" in {
      val (pid, _) = seed("/fits", pageClamp)
      run(pid)
      await(db.run(sqlu"""UPDATE pipeline_runs SET truncated_reads = '{"primaryAvailableRowCount":null,"reads":[]}'::jsonb WHERE pipeline_id = ${pid.value}"""))
      val t = truncationJson(pid).fields
      t.get("pagingStops") shouldBe None
      t("reads") shouldBe JsArray()
    }

    "degrade a malformed pagingStops to absent without losing the truncation facts" in {
      val (pid, _) = seed("/fits", pageClamp)
      run(pid)
      await(db.run(sqlu"""UPDATE pipeline_runs SET truncated_reads = '{"primaryAvailableRowCount":null,"reads":[{"dataSourceName":"s","rowsRead":3,"availableRowCount":null}],"pagingStops":"garbage"}'::jsonb WHERE pipeline_id = ${pid.value}"""))
      val t = truncationJson(pid).fields
      t.get("pagingStops") shouldBe None
      t("truncated") shouldBe JsBoolean(true)
      t("reads").asInstanceOf[JsArray].elements should have size 1
    }

    "recompose the message on read, never storing it" in {
      val (pid, _) = seed("/clamp", pageClamp)
      run(pid)
      val stored = await(db.run(sql"""SELECT truncated_reads::text FROM pipeline_runs WHERE pipeline_id = ${pid.value}""".as[String])).head
      stored should not include "Paging stopped"
      stored should not include "message"
    }
  }

  // ---- GUARDS: false positives. These pass on main by construction; each is paired with a mutation (mutations.md). ----

  "GUARD: no false positive" should {
    def noStops(pid: PipelineId): Unit = pagingStops(pid) shouldBe Some(Vector.empty)

    "stay silent when the data fits on one page (page style)" in { val (pid, _) = seed("/fits", pageClamp); run(pid); noStops(pid) }
    "stay silent when the data fits on one page (offset style)" in { val (pid, _) = seed("/offfits", offsetClamp); run(pid); noStops(pid) }

    "stay silent on a legitimately short final page after full pages, with no probe" in {
      log.clear()
      val (pid, _) = seed("/final", """{"style":"page","pageSizeParam":"size","pageSize":2}""")
      run(pid).rowCount shouldBe 5
      requestsTo("/final") should have size 3
      noStops(pid)
    }

    "stay silent when the server ignores the page parameter" in { val (pid, _) = seed("/ignore", pageClamp); run(pid); noStops(pid) }
    "stay silent for a missing cursor path with no more-pages signal" in { val (pid, _) = seed("/cursignal", cursorPath, Some("data")); run(pid); noStops(pid) }
    "stay silent when an explicit has_more false vetoes a present cursor key" in { val (pid, _) = seed("/curveto", cursorPath, Some("data")); run(pid); noStops(pid) }
    "stay silent when the probe answers 404" in { val (pid, _) = seed("/probe404", pageClamp); run(pid).rowCount shouldBe 2; noStops(pid) }
  }
}
