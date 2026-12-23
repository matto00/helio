package com.helio.api.routes.pipelines

import com.helio.domain.model.{AuthenticatedUser, PipelineId}
import com.helio.testsupport.{RequestCpu, SameHashNames}
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, StatusCodes}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-2221: step-config writes refuse more than 8 names with one hash code (422, the route's existing status for a bad config, no name quoted), accept 8,
 *  answer 16,000 of them in a fraction of the time a hashed map of them takes, and never refuse a STORED config that already holds them. */
class StepSameHashRoutesSpec extends AnyWordSpec with Matchers with StepWriteRoutesFixture {

  private val names9  = SameHashNames.sameHash(9)
  private val probe   = SameHashNames.sameHash(RequestCpu.Probe)
  private val plain   = SameHashNames.plain(RequestCpu.Probe)
  private val Marker  = "hash code"

  private def json(v: JsValue): String = v.compactPrint

  private def post(owner: AuthenticatedUser, pid: PipelineId, kind: String, config: JsValue)(assertion: => Any): Unit =
    Post(s"/pipelines/${pid.value}/steps", HttpEntity(ContentTypes.`application/json`, json(JsObject("type" -> JsString(kind), "config" -> config)))) ~> routesFor(owner) ~> check { assertion }

  private def renames(from: Seq[String], to: Seq[String]): JsValue =
    JsObject("renames" -> RequestCpu.jsonObject(from.zip(to).map { case (f, t) => f -> (JsString(t): JsValue) }))

  private def noName(body: String): Unit = names9.foreach(n => body should not include n)

  private def refused(owner: AuthenticatedUser, pid: PipelineId, kind: String, config: JsValue): Unit =
    post(owner, pid, kind, config) {
      status shouldBe StatusCodes.UnprocessableEntity
      val body = responseAs[String]
      body should include(Marker)
      noName(body)
    }

  "POST /pipelines/:id/steps" should {
    "refuse nine same-hash rename keys and nine same-hash rename targets, and accept eight" in {
      val owner = newUser(); val pid = emptyPipeline(owner)
      refused(owner, pid, "rename", renames(names9, SameHashNames.plain(9)))
      refused(owner, pid, "rename", renames(SameHashNames.plain(9), names9))
      post(owner, pid, "rename", renames(names9.take(8), SameHashNames.plain(8))) { status shouldBe StatusCodes.Created }
      post(owner, pid, "rename", renames(SameHashNames.plain(8), names9.take(8))) { status shouldBe StatusCodes.Created }
      stepCountOf(owner, pid) shouldBe 2
    }

    "refuse nine same-hash cast targets and aggregate groupBy names and aliases" in {
      val owner = newUser(); val pid = emptyPipeline(owner)
      refused(owner, pid, "cast", JsObject("casts" -> RequestCpu.jsonObject(names9.map(_ -> (JsString("string"): JsValue)))))
      val groupBy = JsArray(names9.map(n => JsObject("name" -> JsString(n), "type" -> JsString("string"))).toVector)
      refused(owner, pid, "aggregate", JsObject("groupBy" -> groupBy, "aggregations" -> JsArray.empty))
      val aggs = JsArray(names9.map(n => JsObject("alias" -> JsString(n), "fn" -> JsString("count"), "field" -> JsString("x"))).toVector)
      refused(owner, pid, "aggregate", JsObject("groupBy" -> JsArray.empty, "aggregations" -> aggs))
    }

    "refuse 16,000 same-hash rename keys and targets in a fraction of the CPU a hashed map of them costs" in {
      val owner = newUser(); val pid = emptyPipeline(owner)
      // Warm-up at the probe's own size with names that hash apart: JIT and class loading stay out of the figures below.
      post(owner, pid, "rename", renames(plain, plain)) { status shouldBe StatusCodes.Created }
      val (_, keysMs) = RequestCpu.best("rename create, 16,000 same-hash keys") { refused(owner, pid, "rename", renames(probe, plain)) }
      val (_, valsMs) = RequestCpu.best("rename create, 16,000 same-hash targets") { refused(owner, pid, "rename", renames(plain, probe)) }
      keysMs should be <= RequestCpu.BudgetMs
      valsMs should be <= RequestCpu.BudgetMs
    }

    "answer a pipeline create with 16,000 same-hash client ids with the refusal quickly" in {
      val owner = newUser()
      val steps = JsArray(probe.map(id => JsObject("clientId" -> JsString(id), "type" -> JsString("rename"), "config" -> JsObject("renames" -> JsObject.empty))).toVector)
      val body  = JsObject("name" -> JsString("p"), "roots" -> JsArray(JsObject("sourceId" -> JsString(newSource(owner)))), "steps" -> steps,
        "outputs" -> JsArray(JsObject("name" -> JsString("o"), "kind" -> JsString("no-such-kind"))))
      val (_, ms) = RequestCpu.best("pipeline create, 16,000 same-hash client ids") {
        Post("/pipelines", HttpEntity(ContentTypes.`application/json`, json(body))) ~> routesFor(owner) ~> check {
          status shouldBe StatusCodes.BadRequest
          responseAs[String] should include(Marker)
        }
      }
      ms should be <= RequestCpu.BudgetMs
    }
  }

  "a STORED rename config with same-hash names" should {
    "still be listed quickly, and duplicating it is refused with 422 while the original stays" in {
      val owner = newUser(); val pid = emptyPipeline(owner)
      val big   = renames(probe, plain).compactPrint
      val step  = seedStep(pid, "rename", big, None, 0)
      Get(s"/pipelines/${pid.value}/steps") ~> routesFor(owner) ~> check { status shouldBe StatusCodes.OK } // warm-up
      val (_, ms) = RequestCpu.best("GET steps of a stored 16,000 same-hash rename config") {
        Get(s"/pipelines/${pid.value}/steps") ~> routesFor(owner) ~> check { status shouldBe StatusCodes.OK }
      }
      ms should be <= RequestCpu.BudgetMs
      val legacy = seedStep(pid, "rename", renames(names9, SameHashNames.plain(9)).compactPrint, None, 1)
      Post(s"/pipeline-steps/$legacy/duplicate") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        responseAs[String] should include(Marker)
      }
      stepCountOf(owner, pid) shouldBe 2
      step should not be empty
    }
  }

  "RenameStep" should {
    // The chain a -> e -> b is order dependent: folded in the iteration order of Scala's HashMap of these five entries (e, k5, a, k1, k3) `e` is renamed before
    // `a` is, so `b` keeps e's value and `e` receives a's; folded in sorted order (a, e, ...) the value of `a` ends up in `b` and nothing is left in `e`.
    // The expected row below is a literal, taken from the UNMODIFIED code (ed3de9e81), so a decoder that always builds a sorted map (what the same-hash
    // branch is for, and C1 forbids for ordinary names) fails it.
    "fold an order-dependent chain over five ordinary entries exactly as the unmodified code did, through both decode paths" in {
      import com.helio.domain.steps.{RenameConfig, RenameStep}
      val entries  = Vector("a" -> "e", "e" -> "b", "k1" -> "k2", "k3" -> "k4", "k5" -> "k6")
      val renames  = JsObject(entries.toMap.map { case (f, t) => f -> (JsString(t): JsValue) })
      val rows     = Seq(Map[String, Any]("a" -> 1, "e" -> 2, "k1" -> 3, "k3" -> 4, "k5" -> 5))
      val expected = Seq(Map[String, Any]("b" -> 2, "e" -> 1, "k2" -> 3, "k4" -> 4, "k6" -> 5))
      // The step-config text decode (`StepCodecUtil.stringMap`)
      RenameStep.apply(rows, RenameConfig.decode(JsObject("renames" -> renames).compactPrint)) shouldBe expected
      // The spray format (`RequestNameLimits.readStringMap`), on an object built in memory
      RenameStep.apply(rows, RenameConfig.format.read(JsObject("renames" -> renames))) shouldBe expected
    }
  }
}
