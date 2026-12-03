package com.helio.domain.engine

import com.helio.domain.engine.PipelineAnalyzeService._
import com.helio.domain.engine.PipelineAnalyzeServiceTestSupport.{baseSchema, field}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** analyzeNodes: tails, rejoins and multi-root resolution (split out of PipelineAnalyzeServiceSpec). */
class PipelineAnalyzeServiceNodesSpec extends AnyWordSpec with Matchers {

  "PipelineAnalyzeService.analyzeNodes" should {

    def nodeStep(id: String, parentStepId: Option[String], op: String, config: String, position: Int = 0): NodeStepInput =
      NodeStepInput(id = id, parentStepId = parentStepId, position = position, op = op, config = config)

    "project a tail's schema independently of the trunk -- a tail's select drops a column the trunk keeps" in {
      // Trunk: source -> trunk-1 (rename, keeps all 3 columns).
      // Tail:  branches off trunk-1 (position >= 1) with a select that drops "created_at".
      val trunkStep = nodeStep("trunk-1", None, "rename", """{"mapping":{"order_id":"order_id"}}""", position = 0)
      val tailStep  = nodeStep("tail-1", Some("trunk-1"), "select", """{"fields":["order_id","amount"]}""", position = 1)

      val result = analyzeNodes(Vector(trunkStep, tailStep), baseSchema)

      result should have size 2
      val trunkProjection = result("trunk-1").outputSchema
      val tailProjection  = result("tail-1").outputSchema

      // The trunk keeps every column (rename is a no-op shape-wise); the tail's select drops
      // "created_at" -- the two projections must genuinely differ, not just be independently
      // computed copies of the same schema.
      trunkProjection shouldBe baseSchema
      tailProjection shouldBe Vector(field("order_id", "string"), field("amount", "float"))
      tailProjection should not equal trunkProjection
    }

    "a tail's input schema is its own parent's output schema, not the pipeline's raw source" in {
      val trunkStep = nodeStep("trunk-1", None, "select", """{"fields":["order_id","amount"]}""", position = 0)
      val tailStep  = nodeStep("tail-1", Some("trunk-1"), "rename", """{"mapping":{"amount":"amount"}}""", position = 1)

      val result = analyzeNodes(Vector(trunkStep, tailStep), baseSchema)

      result("tail-1").inputSchema shouldBe result("trunk-1").outputSchema
      result("tail-1").inputSchema should not equal baseSchema
    }

    "returns an empty map for an empty step list" in {
      analyzeNodes(Vector.empty, baseSchema) shouldBe empty
    }

    // HEL-911 (design.md Engine contract item 12, evaluation-1.md CR3, cycle 2): the
    // shipped `pipeline-analyze-api` delta's own scenario, exercised for real -- "Rejoin
    // schema is projected from both lanes", asserting the MERGED schema, not the parent
    // lane alone (which is what `secondarySchema = None`'s best-effort passthrough would
    // have produced pre-fix).
    "union rejoin: a lane-kind secondaryInput's schema is projected alongside the parent lane's (both inputs, not the parent alone)" in {
      // laneA (parent lane): baseSchema unchanged. laneB: select projects only order_id +
      // created_at (drops amount) -- a genuinely DIFFERENT schema from laneA's.
      val laneA = nodeStep("laneA", None, "rename", """{"mapping":{"order_id":"order_id"}}""", position = 0)
      val laneB = nodeStep("laneB", None, "select", """{"fields":["order_id","created_at"]}""", position = 1)
      val rejoin = nodeStep(
        "rejoin", Some("laneA"), "union",
        """{"mode":"byName","secondaryInput":{"kind":"lane","stepId":"laneB"}}""",
        position = 0
      )

      val result = analyzeNodes(Vector(laneA, laneB, rejoin), baseSchema)

      result("laneB").outputSchema shouldBe Vector(field("order_id", "string"), field("created_at", "string"))
      // Parent lane alone (laneA's own outputSchema) is baseSchema (order_id/amount/created_at)
      // -- laneB adds nothing new by name (all three of its fields already exist on laneA), so
      // the union is exactly laneA's own schema. The NEXT test proves a genuinely NEW field
      // gets pulled in, which this one alone can't distinguish from "ignored the secondary
      // entirely".
      result("rejoin").outputSchema shouldBe result("laneA").outputSchema
    }

    "union rejoin genuinely merges a field the parent lane does not have (proves both-input derivation, not passthrough)" in {
      val laneA = nodeStep("laneA", None, "select", """{"fields":["order_id"]}""", position = 0)
      val laneB = nodeStep(
        "laneB", None, "compute", """{"column":"discount","expression":"1","type":"integer"}""", position = 1
      )
      val rejoin = nodeStep(
        "rejoin", Some("laneA"), "union",
        """{"mode":"byName","secondaryInput":{"kind":"lane","stepId":"laneB"}}""",
        position = 0
      )

      val result = analyzeNodes(Vector(laneA, laneB, rejoin), baseSchema)

      // laneA alone projects only order_id. If the rejoin ignored the secondary input (the
      // pre-fix behavior), its outputSchema would be identical to laneA's. It is not:
      // laneB's own fields (including "discount", which laneA never had) are merged in.
      result("laneA").outputSchema shouldBe Vector(field("order_id", "string"))
      result("rejoin").outputSchema.map(_.name) should contain("discount")
      result("rejoin").outputSchema should not equal result("laneA").outputSchema
    }

    "join rejoin: schema is both inputs; a colliding secondary column is projected as right_<name>, the left column untouched (HEL-1236)" in {
      val laneA = nodeStep("laneA", None, "rename", """{"mapping":{"order_id":"order_id"}}""", position = 0)
      // laneB redeclares "amount" (present on laneA too, as float) as a string-typed field
      // via a cast step -- the LEFT column keeps its name and type, the right one is renamed.
      val laneB = nodeStep(
        "laneB", None, "cast", """{"casts":{"amount":"string"}}""", position = 1
      )
      val rejoin = nodeStep(
        "rejoin", Some("laneA"), "join",
        """{"joinKey":"order_id","joinType":"inner","secondaryInput":{"kind":"lane","stepId":"laneB"}}""",
        position = 0
      )

      val result = analyzeNodes(Vector(laneA, laneB, rejoin), baseSchema)

      val rejoinFields = result("rejoin").outputSchema.map(f => f.name -> f.`type`).toMap
      rejoinFields("order_id") shouldBe "string"
      rejoinFields("created_at") shouldBe "string" // carried through from laneA, untouched
      rejoinFields("amount") shouldBe "float" // left (laneA) keeps the name and type
      rejoinFields("right_amount") shouldBe "string" // the secondary (laneB) column, prefixed
      rejoinFields("right_created_at") shouldBe "string"
    }

    "join with no dispatch case before this ticket now projects a schema instead of 'Unknown op' (evaluation-1.md CR3)" in {
      val laneA = nodeStep("laneA", None, "select", """{"fields":["order_id"]}""", position = 0)
      val join  = nodeStep(
        "join1", Some("laneA"), "join",
        """{"joinKey":"order_id","joinType":"inner","secondaryInput":{"kind":"source","dataSourceId":""}}""",
        position = 0
      )
      val result = analyzeNodes(Vector(laneA, join), baseSchema)
      result("join1").validationError shouldBe None
      result("join1").outputSchema shouldBe result("laneA").outputSchema
    }

    "lookup rejoin: a requested column's REAL type is pulled from the resolved lane schema, not the 'string' placeholder" in {
      val laneA  = nodeStep("laneA", None, "rename", """{"mapping":{"order_id":"order_id"}}""", position = 0)
      val laneB  = nodeStep("laneB", None, "select", """{"fields":["amount"]}""", position = 1) // amount: float
      val rejoin = nodeStep(
        "rejoin", Some("laneA"), "lookup",
        """{"sourceKey":"order_id","lookupKey":"order_id","columns":["amount"],"secondaryInput":{"kind":"lane","stepId":"laneB"}}""",
        position = 0
      )

      val result = analyzeNodes(Vector(laneA, laneB, rejoin), baseSchema)

      result("rejoin").outputSchema.find(_.name == "amount").map(_.`type`) shouldBe Some("float")
    }

    "a lane reference the config never resolves (source-kind secondaryInput) still degrades to the documented best-effort passthrough" in {
      val laneA = nodeStep("laneA", None, "select", """{"fields":["order_id"]}""", position = 0)
      val union = nodeStep(
        "union1", Some("laneA"), "union",
        """{"mode":"byName","secondaryInput":{"kind":"source","dataSourceId":"ds-1"}}""",
        position = 0
      )
      val result = analyzeNodes(Vector(laneA, union), baseSchema)
      result("union1").outputSchema shouldBe result("laneA").outputSchema
    }

    // HEL-1520. Red on base / under mutation M-proj (remove `union` from sourceDependencyOf).
    "a source-kind union secondary whose schema is supplied appends its secondary-only fields after the parent's" in {
      val union = nodeStep(
        "union1", None, "union",
        """{"mode":"byName","secondaryInput":{"kind":"source","dataSourceId":"ds-1"}}""",
        position = 0
      )
      val secondary = Vector(field("order_id", "integer"), field("extra", "boolean"))
      val result = PipelineAnalyzeService.analyzeNodes(Vector(union), Map("" -> baseSchema), Map("ds-1" -> secondary))
      result("union1").validationError shouldBe None
      result("union1").outputSchema shouldBe baseSchema ++ Vector(field("extra", "boolean"))
    }

    "a source-kind union secondary with an empty dataSourceId passes through even if the map has an empty-id entry" in {
      val union = nodeStep(
        "union1", None, "union",
        """{"mode":"byName","secondaryInput":{"kind":"source","dataSourceId":""}}""",
        position = 0
      )
      val result = PipelineAnalyzeService.analyzeNodes(Vector(union), Map("" -> baseSchema), Map("" -> Vector(field("extra", "boolean"))))
      result("union1").outputSchema shouldBe baseSchema
    }

    "a source-kind union secondary absent from the supplied map passes through" in {
      val union = nodeStep(
        "union1", None, "union",
        """{"mode":"byName","secondaryInput":{"kind":"source","dataSourceId":"ds-1"}}""",
        position = 0
      )
      val result = PipelineAnalyzeService.analyzeNodes(Vector(union), Map("" -> baseSchema), Map("other" -> Vector(field("extra", "boolean"))))
      result("union1").outputSchema shouldBe baseSchema
    }

    "secondarySourceIdOf / sourceDependencyOf: union is covered by both, lookup only by the first" in {
      val src = """{"mode":"byName","secondaryInput":{"kind":"source","dataSourceId":"ds-9"}}"""
      PipelineAnalyzeService.sourceDependencyOf("union", src) shouldBe Some("ds-9")
      PipelineAnalyzeService.secondarySourceIdOf("union", src) shouldBe Some("ds-9")
      val lk = """{"secondaryInput":{"kind":"source","dataSourceId":"ds-9"},"sourceKey":"a","lookupKey":"b","columns":[]}"""
      PipelineAnalyzeService.sourceDependencyOf("lookup", lk) shouldBe None
      PipelineAnalyzeService.secondarySourceIdOf("lookup", lk) shouldBe Some("ds-9")
    }

    // HEL-913 task 5.9: root-keyed schema resolution, not a bare `getOrElse` onto ONE implicit
    // schema. Two root-level nodes, each bound to a DIFFERENT root with a genuinely different
    // schema -- if `schemaAt` ever regresses to "the first/only schema" (the exact defect this
    // task's own header names), rootB's node would silently see rootA's fields instead of its
    // own, and this test would go from green to red.
    "a root-level node resolves against ITS OWN root's schema under the multi-root overload, not a shared fallback" in {
      val rootASchema = Vector(field("order_id", "string"), field("amount", "float"))
      val rootBSchema = Vector(field("user_id", "string"), field("signup_date", "timestamp"))
      val nodeOnRootA = NodeStepInput(id = "a1", parentStepId = None, position = 0, op = "rename",
        config = """{"renames":{"order_id":"oid"}}""", rootId = Some("rootA"))
      val nodeOnRootB = NodeStepInput(id = "b1", parentStepId = None, position = 0, op = "rename",
        config = """{"renames":{"user_id":"uid"}}""", rootId = Some("rootB"))

      val result = analyzeNodes(Vector(nodeOnRootA, nodeOnRootB), Map("rootA" -> rootASchema, "rootB" -> rootBSchema))

      result("a1").inputSchema shouldBe rootASchema
      result("b1").inputSchema shouldBe rootBSchema
      result("a1").outputSchema.map(_.name) should contain("oid")
      result("b1").outputSchema.map(_.name) should contain("uid")
    }

    "a rootId naming a root absent from sourceSchemasByRoot resolves to an empty schema, not another root's" in {
      val nodeOnUnknownRoot = NodeStepInput(id = "x1", parentStepId = None, position = 0, op = "rename",
        config = """{"renames":{}}""", rootId = Some("missingRoot"))

      val result = analyzeNodes(Vector(nodeOnUnknownRoot), Map("rootA" -> Vector(field("order_id", "string"))))

      result("x1").inputSchema shouldBe empty
    }
  }
}
