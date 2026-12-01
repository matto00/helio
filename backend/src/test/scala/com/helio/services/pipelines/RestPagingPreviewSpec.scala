package com.helio.services.pipelines

import com.helio.domain.connectors.PagingEarlyStop
import com.helio.domain.model.PagingObservation
import com.helio.testsupport.PagingRunHarness
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.time.Instant

/** HEL-1901: a step preview shares the paging loop (it sends the probe) but never sets or clears a source warning; only a
 *  real or dry run does. The sink is carried on `TruncationSink`, so this is a convention the suite pins. */
class RestPagingPreviewSpec extends AnyWordSpec with Matchers with PagingRunHarness {

  "a step preview of a clamped source" should {
    "send the probe but set no warning, while a real run of the same pipeline does" in {
      log.clear()
      val (pid, ds) = seed("/clamp", pageClamp)
      await(service.previewStep(pid, firstStepId(pid), dummyUser)) shouldBe a[Right[_, _]]
      requestsTo("/clamp") should have size 2
      withWarning(sourceJsonSettled(ds)) shouldBe false
      run(pid)
      withWarning(sourceJsonWhen(ds)(withWarning)) shouldBe true
    }

    "not set a warning for a clamped join secondary" in {
      val (pid, _, secondary) = seedJoin("/fits", pageClamp, "/clamp", pageClamp)
      await(service.previewStep(pid, firstStepId(pid), dummyUser)) shouldBe a[Right[_, _]]
      withWarning(sourceJsonSettled(secondary)) shouldBe false
    }

    "not clear an existing warning when the source has stopped clamping" in {
      toggleClamps.set(true)
      val (pid, ds) = seed("/toggle", pageClamp)
      val stop      = PagingEarlyStop(PagingEarlyStop.PageSizeClamped, 2, requestedPageSize = Some(4), returnedPageSize = Some(2))
      await(dataSourceRepo.applyPagingObservationsInternal(Seq(PagingObservation(ds, "n", Some(stop), Instant.parse("2026-01-02T00:00:00Z")))))
      toggleClamps.set(false)
      await(service.previewStep(pid, firstStepId(pid), dummyUser)) shouldBe a[Right[_, _]]
      withWarning(sourceJsonSettled(ds)) shouldBe true
      toggleClamps.set(true)
    }
  }
}
