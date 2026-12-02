package com.helio.services.pipelines

import com.helio.domain.connectors.PagingEarlyStop
import com.helio.domain.model.{DataSourceId, PagingObservation, PipelineId}
import com.helio.testsupport.PagingRunHarness
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.time.Instant

/** HEL-1901: the warning a REST source carries after a run reads it. The write is asynchronous, so a test that expects a
 *  warning polls the row, and one that expects none lets the write settle first. Tests labelled GUARD pin a false
 *  positive or a lost warning; each is paired with a mutation in the change's mutations.md. */
class RestPagingWarningSpec extends AnyWordSpec with Matchers with PagingRunHarness {

  private def reason(j: JsObject): String = j.fields("pagingWarning").asJsObject.fields("reason").asInstanceOf[JsString].value

  private def seededWarning(endpoint: String, pagination: String = pageClamp): (PipelineId, DataSourceId) = {
    val (pid, ds) = seed(endpoint, pagination)
    run(pid)
    withWarning(sourceJsonWhen(ds)(withWarning)) shouldBe true
    (pid, ds)
  }

  "a source read by a run" should {
    "get a page_size_clamped warning with the composed message and an observation time" in {
      val (pid, ds) = seed("/clamp", pageClamp)
      run(pid)
      val w = sourceJsonWhen(ds)(withWarning).fields("pagingWarning").asJsObject.fields
      w("reason") shouldBe JsString("page_size_clamped")
      w("message").asInstanceOf[JsString].value should startWith("Paging stopped after page 1: the server returned 2 rows when 4 were requested")
      Instant.parse(w("observedAt").asInstanceOf[JsString].value) should not be null
      w.keySet shouldBe Set("reason", "message", "observedAt")
    }

    "get a next_path_missing warning" in {
      val (pid, ds) = seed("/curmiss", cursorPath, Some("data"))
      run(pid)
      reason(sourceJsonWhen(ds)(withWarning)) shouldBe "next_path_missing"
    }

    "get the warning from a dry run too" in {
      val (pid, ds) = seed("/clamp", pageClamp)
      run(pid, dry = true)
      reason(sourceJsonWhen(ds)(withWarning)) shouldBe "page_size_clamped"
    }

    "get the warning of a join secondary, not only of the root" in {
      val (pid, primary, secondary) = seedJoin("/fits", pageClamp, "/clamp", pageClamp)
      run(pid)
      reason(sourceJsonWhen(secondary)(withWarning)) shouldBe "page_size_clamped"
      withWarning(sourceJsonSettled(primary)) shouldBe false
    }

    "get the warning even when the run then fails" in {
      val (pid, primary, _) = seedJoin("/clamp", pageClamp, "/fail", pageClamp)
      runEither(pid) shouldBe a[Left[_, _]]
      reason(sourceJsonWhen(primary)(withWarning)) shouldBe "page_size_clamped"
    }

    "not change updatedAt when the warning is written" in {
      val (pid, ds) = seed("/clamp", pageClamp)
      val before    = sourceJson(ds).fields("updatedAt")
      run(pid)
      sourceJsonWhen(ds)(withWarning).fields("updatedAt") shouldBe before
    }

    "clear the warning when the next run's read no longer stops early" in {
      toggleClamps.set(true)
      val (pid, ds) = seed("/toggle", pageClamp)
      run(pid)
      sourceJsonWhen(ds)(withWarning)
      toggleClamps.set(false)
      Thread.sleep(20)
      run(pid)
      withWarning(sourceJsonWhen(ds)(j => !withWarning(j))) shouldBe false
      toggleClamps.set(true)
    }

    "clear the warning when pagination is removed from the source and a run reads it" in {
      val (pid, ds) = seededWarning("/clamp")
      await(db.run(sqlu"""UPDATE data_sources SET config = '{"connectorId":"c-plain","endpoint":"/clamp","queryParams":[]}' WHERE id = ${ds.value}"""))
      Thread.sleep(20)
      run(pid)
      withWarning(sourceJsonWhen(ds)(j => !withWarning(j))) shouldBe false
    }
  }

  "GUARD: an inconclusive or failed read" should {
    val stop = PagingEarlyStop(PagingEarlyStop.PageSizeClamped, 2, requestedPageSize = Some(4), returnedPageSize = Some(2))

    /** A source that already carries a warning from an earlier, older observation. */
    def warned(endpoint: String, pagination: String): (PipelineId, DataSourceId) = {
      val (pid, ds) = seed(endpoint, pagination)
      await(dataSourceRepo.applyPagingObservationsInternal(Seq(PagingObservation(ds, "n", Some(stop), Instant.parse("2026-01-02T00:00:00Z")))))
      withWarning(sourceJson(ds)) shouldBe true
      (pid, ds)
    }

    "keep the warning when the probe answers 404" in {
      val (pid, ds) = warned("/probe404", pageClamp)
      run(pid).rowCount shouldBe 2
      withWarning(sourceJsonSettled(ds)) shouldBe true
    }

    "keep the warning when maxRequests 1 means no probe is sent" in {
      log.clear()
      val (pid, ds) = warned("/clamp", """{"style":"page","pageSizeParam":"size","pageSize":4,"maxRequests":1}""")
      run(pid)
      requestsTo("/clamp") should have size 1
      withWarning(sourceJsonSettled(ds)) shouldBe true
    }

    "keep the warning when the read fails" in {
      val (pid, ds) = warned("/fail", pageClamp)
      runEither(pid) shouldBe a[Left[_, _]]
      withWarning(sourceJsonSettled(ds)) shouldBe true
    }
  }

  "an observation" should {
    val stop = PagingEarlyStop(PagingEarlyStop.PageSizeClamped, 2, requestedPageSize = Some(4), returnedPageSize = Some(2))
    def obs(ds: DataSourceId, s: Option[PagingEarlyStop], at: Instant) = PagingObservation(ds, "n", s, at)
    val t1 = Instant.parse("2026-12-01T10:00:00Z")
    val t2 = Instant.parse("2026-12-01T10:00:05Z")

    "GUARD: not resurrect a warning cleared by a newer clean observation" in {
      val (_, ds) = seed("/fits", pageClamp)
      await(dataSourceRepo.applyPagingObservationsInternal(Seq(obs(ds, None, t2))))
      await(dataSourceRepo.applyPagingObservationsInternal(Seq(obs(ds, Some(stop), t1))))
      withWarning(sourceJson(ds)) shouldBe false
    }

    "GUARD: not clear a warning set by a newer early stop" in {
      val (_, ds) = seed("/fits", pageClamp)
      await(dataSourceRepo.applyPagingObservationsInternal(Seq(obs(ds, Some(stop), t2))))
      await(dataSourceRepo.applyPagingObservationsInternal(Seq(obs(ds, None, t1))))
      withWarning(sourceJson(ds)) shouldBe true
    }

    "set the warning for a newer early stop over an older clean one" in {
      val (_, ds) = seed("/fits", pageClamp)
      await(dataSourceRepo.applyPagingObservationsInternal(Seq(obs(ds, None, t1))))
      await(dataSourceRepo.applyPagingObservationsInternal(Seq(obs(ds, Some(stop), t2))))
      withWarning(sourceJson(ds)) shouldBe true
    }

    "apply only the newest of several observations of the same source in one call" in {
      val (_, ds) = seed("/fits", pageClamp)
      await(dataSourceRepo.applyPagingObservationsInternal(Seq(obs(ds, Some(stop), t1), obs(ds, None, t2))))
      withWarning(sourceJson(ds)) shouldBe false
    }
  }
}
