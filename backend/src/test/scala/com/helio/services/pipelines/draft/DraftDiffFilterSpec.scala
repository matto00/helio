package com.helio.services.pipelines.draft

import com.helio.api.protocols.pipelines.{DraftSaveRequest, DraftStepRequest}
import com.helio.infrastructure.persistence.pipelines.DefinitionRows
import com.helio.infrastructure.persistence.pipelines.PipelineStepRepository.PipelineStepRow
import com.helio.services.ServiceError
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.time.Instant
import java.util.UUID

/** HEL-1766 task 4.2/4.6 at the draft-save planner: a new or changed filter with an unknown operator is a 400 naming the
 *  step and field path; an untouched stored `neq` filter and a RESTORING plan (undo) are not refused. */
class DraftDiffFilterSpec extends AnyWordSpec with Matchers {

  private val now   = Instant.now()
  private val owner = UUID.fromString("00000000-0000-0000-0000-0000000000a1")
  private val neq   = """{"combinator":"AND","conditions":[{"field":"a","operator":"neq","value":"1"}]}"""
  private val ok    = """{"combinator":"AND","conditions":[{"field":"a","operator":"!=","value":"1"}]}"""
  private val flat  = """{"field":"secretfield","operator":"!=","value":"secretvalue"}"""

  private val current = DefinitionRows(
    "p", owner, Vector("r1"),
    Vector(
      PipelineStepRow("s1", "p", 0, "limit", """{"count":1}""", true, now, now, None, Some("r1")),
      PipelineStepRow("f1", "p", 0, "filter", neq, true, now, now, Some("s1"), None)
    ),
    Vector.empty
  )

  private def limit(count: Int) = DraftStepRequest(Some("s1"), None, "limit", JsObject("count" -> JsNumber(count)), Some(true), None, None, Some("r1"), 0)
  private def filter(cfg: String) = DraftStepRequest(Some("f1"), None, "filter", cfg.parseJson.asJsObject, Some(true), Some("s1"), None, None, 0)
  private def plan(steps: Vector[DraftStepRequest], restoring: Boolean = false): Either[ServiceError, DraftPlan] = {
    var n = 0
    DraftDiff.plan(current, DraftSaveRequest("fp", steps, Vector.empty, None, None), restoring, () => { n += 1; s"new-$n" })
  }

  "a draft save" should {
    "not refuse an UNTOUCHED stored neq filter when another step changes" in {
      val p = plan(Vector(limit(5), filter(neq))).fold(e => fail(e.message), identity)
      p.contentUpdates.map(_.id) should contain("s1")
      p.contentUpdates.map(_.id) should not contain "f1"
    }

    "refuse a CHANGED filter whose operator is unknown with a 400 naming the step and conditions[0].operator" in {
      val changed = neq.replace("\"1\"", "\"2\"")
      plan(Vector(limit(1), filter(changed))) match {
        case Left(ServiceError.BadRequest(m)) => m should include("f1"); m should include("conditions[0].operator")
        case other                            => fail(s"expected 400, got $other")
      }
    }

    "refuse a flat filter over the stored one without echoing its keys or values" in {
      plan(Vector(limit(1), filter(flat))) match {
        case Left(ServiceError.BadRequest(m)) => m should include("{combinator, conditions"); m should not include "secretfield"; m should not include "secretvalue"
        case other                            => fail(s"expected 400, got $other")
      }
    }

    "accept a valid change of the filter" in {
      plan(Vector(limit(1), filter(ok))).isRight shouldBe true
    }

    "refuse a NEW filter with an unknown operator" in {
      val created = DraftStepRequest(None, Some("c1"), "filter", neq.parseJson.asJsObject, None, Some("s1"), None, None, 1)
      plan(Vector(limit(1), filter(neq), created)).isLeft shouldBe true
    }
  }

  "a RESTORING plan (draft-save undo)" should {
    val storedOk = current.copy(steps = current.steps.map(s => if (s.id == "f1") s.copy(config = ok) else s))
    def restorePlan(steps: Vector[DraftStepRequest], rows: DefinitionRows) = {
      var n = 0
      DraftDiff.plan(rows, DraftSaveRequest("fp", steps, Vector.empty, None, None), true, () => { n += 1; s"new-$n" })
    }

    "write back a stored neq filter over the current one" in {
      restorePlan(Vector(limit(1), filter(neq)), storedOk).fold(e => fail(e.message), identity).contentUpdates.map(_.id) should contain("f1")
    }

    "re-create a deleted stored neq filter under its original id" in {
      restorePlan(Vector(limit(1), filter(neq)), storedOk.copy(steps = storedOk.steps.filterNot(_.id == "f1"))).isRight shouldBe true
    }
  }
}
