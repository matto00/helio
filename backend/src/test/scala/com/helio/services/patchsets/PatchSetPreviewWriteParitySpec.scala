package com.helio.services.patchsets

import com.helio.api.JsonProtocols
import com.helio.api.protocols.patchsets.PatchSet
import com.helio.api.protocols.pipelines.CreatePipelineStepRequest
import com.helio.domain.model._
import com.helio.services.pipelines.PipelineService
import com.helio.services.sources.DataSourceService
import com.helio.testkit.{HelioRouteTest, TempDirectorySupport}
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-1722: patch-set PREVIEW vs the DIRECT service write, for the edit kinds HEL-1638 left behind: `pipelineStep`
 *  create/update, `dataSource` create/update, and a `pipeline` create whose roots have no steps or Outputs.
 *
 *  The oracle is the service itself (`PipelineService.addStep`/`updateStep`/`create`, `DataSourceService.createStatic`/
 *  `update`), never `PatchSetApplyService` (after the fix apply's `resolveAll` agrees with preview by construction).
 *  Each corpus entry builds a fresh fixture, previews a one-edit set, then runs the direct write on the SAME fixture
 *  (preview writes nothing, asserted) and requires: accepted iff accepted, and every rejection is the same status with
 *  message `edit 0: <service message>`. A rejected direct write must also leave the snapshot untouched.
 *
 *  Same-set entries (design D7) run end to end through `PatchSetApplyService` and must stay green: a set whose later
 *  edit is only valid against the graph an earlier edit leaves must still apply.
 *
 *  Harness: private embedded Postgres; every service and repository runs on the non-BYPASSRLS `helio_app_test` role. */
class PatchSetPreviewWriteParitySpec
    extends AnyWordSpec with Matchers with HelioRouteTest with BeforeAndAfterAll with JsonProtocols with TempDirectorySupport with PatchSetPreviewWriteParitySupport {

  "patch-set preview vs the direct service write" should {
    corpus.foreach { e =>
      s"[${e.family}] ${e.name}" in {
        val sc     = e.build()
        val before = sc.snapshot()
        val prev   = await(previewService.preview(PatchSet(None, Vector(sc.edit)), sc.user))
        withClue("preview must write nothing: ") { sc.snapshot() shouldBe before }
        val direct = await(sc.direct())
        withClue(s"direct write accepted? (expected ${e.accept}) -> $direct: ") { direct.isRight shouldBe e.accept }
        withClue(s"preview accepted? (expected ${e.accept}) -> ${prev.left.toOption}: ") { prev.isRight shouldBe e.accept }
        if (!e.accept) {
          val p = prev.left.getOrElse(fail("preview accepted"))
          val d = direct.left.getOrElse(fail("direct accepted"))
          p.getClass shouldBe d.getClass
          p.message shouldBe s"edit 0: ${d.message}"
          withClue("a rejected direct write must leave nothing behind: ") { sc.snapshot() shouldBe before }
        }
      }
    }
  }

  "same-set graph edits (design D7), applied end to end" should {
    "apply two creates at position N then N+1 (the second is only valid after the first)" in {
      val g = graph() // s1, s2, s3 -> three steps
      val n = 3
      val set = PatchSet(None, Vector(
        createEdit(g.pid, CreatePipelineStepRequest("limit", limit(1), position = Some(n))),
        createEdit(g.pid, CreatePipelineStepRequest("limit", limit(2), position = Some(n + 1)))
      ))
      await(applyService.apply(set, g.owner)).fold(e => fail(s"apply refused: $e"), r => r.failure shouldBe None)
      await(stepRepo.listByPipelineInternal(PipelineId(g.pid))).size shouldBe 5
    }

    "apply an update dropping D's lane to T followed by an update giving T a lane to D" in {
      val g = graph() // s3 has a lane to s2; s2 -> lane to s3 would be refused against the stored graph
      val set = PatchSet(None, Vector(
        updateEdit(g.s3, cfgUpdate(unionSource(g.srcId))),
        updateEdit(g.s2, cfgUpdate(unionLane(g.s3)))
      ))
      await(applyService.apply(set, g.owner)).fold(e => fail(s"apply refused: $e"), r => r.failure shouldBe None)
    }

    "still judge a step create's graph checks at preview when an earlier edit touches a DIFFERENT pipeline" in {
      val g     = graph()
      val other = pipeline(g.owner, Vector(g.srcId))
      val set = PatchSet(None, Vector(
        createEdit(other, CreatePipelineStepRequest("limit", limit(1))),
        createEdit(g.pid, CreatePipelineStepRequest("limit", limit(2), position = Some(99)))
      ))
      val prev = await(previewService.preview(set, g.owner))
      prev.left.map(_.message) shouldBe Left("edit 1: position must be between 0 and 3 (the pipeline's current step count)")
    }
  }
}
