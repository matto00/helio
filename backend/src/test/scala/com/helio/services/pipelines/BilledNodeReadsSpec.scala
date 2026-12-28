package com.helio.services.pipelines

import com.helio.api.protocols.pipelines.PipelineStepConfigCodec
import com.helio.domain.model._
import com.helio.domain.steps._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.nio.file.{Files, Paths}
import java.time.Instant

/** HEL-2288: the server's node rule over the trees the client's rule is held to. */
class BilledNodeReadsSpec extends AnyWordSpec with Matchers {

  private val fixture = Files.readString(Paths.get("../shared-test-fixtures/billed-source-editor/nodes.json")).parseJson.asJsObject

  private def strings(o: JsObject, key: String): Vector[String] = o.fields(key).asInstanceOf[JsArray].elements.collect { case JsString(s) => s }
  private def objects(o: JsObject, key: String): Vector[JsObject] = o.fields(key).asInstanceOf[JsArray].elements.map(_.asJsObject)
  private def opt(o: JsObject, key: String): Option[String]       = o.fields.get(key).collect { case JsString(s) => s }

  private val billed = strings(fixture, "billedSourceIds").toSet

  private def step(json: JsObject): PipelineStep = {
    val op     = opt(json, "op").get
    val input  = opt(json, "source").map(s => JsObject("kind" -> JsString("source"), "dataSourceId" -> JsString(s)))
      .orElse(opt(json, "lane").map(s => JsObject("kind" -> JsString("lane"), "stepId" -> JsString(s))))
    val config = input.fold(JsObject("count" -> JsNumber(1)))(i => JsObject("secondaryInput" -> i))
    val (id, pid, parent) = (PipelineStepId(opt(json, "id").get), PipelineId("p"), opt(json, "parentStepId").map(PipelineStepId(_)))
    val enabled = !json.fields.get("enabled").contains(JsFalse)
    val now     = Instant.EPOCH
    PipelineStepConfigCodec.decode(op, config.compactPrint).get match {
      case c: LimitConfig  => LimitStep(id, pid, 0, c, now, now, parent, enabled)
      case c: JoinConfig   => JoinStep(id, pid, 0, c, now, now, parent, enabled)
      case c: UnionConfig  => UnionStep(id, pid, 0, c, now, now, parent, enabled)
      case c: LookupConfig => LookupStep(id, pid, 0, c, now, now, parent, enabled)
      case other           => sys.error(s"no step for $other")
    }
  }

  "the node rule" should {
    for (testCase <- objects(fixture, "cases")) {
      opt(testCase, "name").get in {
        val roots        = objects(testCase, "roots").map(r => opt(r, "id").get -> opt(r, "sourceId").get)
        val rawSteps     = objects(testCase, "steps")
        val steps        = rawSteps.map(step)
        val rootIdOfStep = rawSteps.flatMap(s => opt(s, "rootId").map(opt(s, "id").get -> _)).toMap
        val billedRoots  = roots.collect { case (rootId, sourceId) if billed(sourceId) => rootId }.toSet
        def isBilled(reads: BilledNodeReads.Reads) = reads.rootIds.exists(billedRoots) || reads.secondarySourceIds.exists(billed)

        val fromSteps = steps.filter(s => isBilled(BilledNodeReads.ofStep(steps, s, rootIdOfStep, roots.head._1))).map(_.id.value)
        val fromRoots = roots.map(_._1).filter(rootId => isBilled(BilledNodeReads.ofRoot(rootId)))

        (fromSteps ++ fromRoots).toSet shouldBe strings(testCase, "billed").toSet
      }
    }
  }
}
