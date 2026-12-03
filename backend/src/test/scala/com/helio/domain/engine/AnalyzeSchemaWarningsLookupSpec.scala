package com.helio.domain.engine

import com.helio.domain.engine.PipelineAnalyzeService.NodeStepInput
import com.helio.domain.engine.AnalyzeSchemaWarningsTestSupport.{Missing, Renamed, TypeMismatch, codes, f, laneJoin, node, warnings}
import com.helio.domain.model.{PipelineExecutionContext, PipelineId, PipelineStepId}
import com.helio.domain.steps.{JoinConfig, JoinStep, SecondaryInput}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.time.Instant
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** Lookup warnings, ordering and the join runtime value-equality probe (split out of AnalyzeSchemaWarningsSpec). */
class AnalyzeSchemaWarningsLookupSpec extends AnyWordSpec with Matchers {

  // ---------------------------------------------------------------- HEL-1414 lookup key + source-secondary warnings

  private def laneLookup(cfgKeys: (String, String), cols: String, leftCols: Vector[SchemaField], rightCols: Vector[SchemaField], leftPrefix: Vector[NodeStepInput] = Vector.empty) = {
    val laneL = node("laneL", None, 0, "rename", """{"renames":{}}""", root = Some("L"))
    val laneR = node("laneR", None, 1, "rename", """{"renames":{}}""", root = Some("R"))
    val chain = laneL +: leftPrefix
    val lk = node("lk", Some(chain.last.id), 10, "lookup",
      s"""{"secondaryInput":{"kind":"lane","stepId":"laneR"},"sourceKey":"${cfgKeys._1}","lookupKey":"${cfgKeys._2}","columns":[$cols]}""")
    (chain :+ laneR :+ lk, Map("L" -> leftCols, "R" -> rightCols))
  }

  private def sourceLookup(cfgKeys: (String, String), cols: String, leftCols: Vector[SchemaField], ds: Option[Vector[SchemaField]]) = {
    val lk = node("lk", None, 0, "lookup",
      s"""{"secondaryInput":{"kind":"source","dataSourceId":"ds"},"sourceKey":"${cfgKeys._1}","lookupKey":"${cfgKeys._2}","columns":[$cols]}""")
    (Vector(lk), Map("L" -> leftCols), ds.fold(Map.empty[String, Vector[SchemaField]])(d => Map("ds" -> d)))
  }

  "lookup key type mismatch (HEL-1414)" should {

    "warn for a lane secondary whose lookupKey family differs from the sourceKey" in {
      val (steps, roots) = laneLookup(("customer_id", "id"), "\"name\"", Vector(f("customer_id", "string")), Vector(f("id", "integer"), f("name")))
      val ws = warnings(steps, roots)
      codes(ws) shouldBe Vector("lk" -> TypeMismatch)
      ws.head.message should startWith("lookup:")
      Seq("customer_id", "id", "string", "integer").foreach(t => ws.head.message should include(t))
    }

    "warn for a source secondary whose lookupKey family differs from the sourceKey" in {
      val (steps, roots, sec) = sourceLookup(("customer_id", "id"), "\"name\"", Vector(f("customer_id", "string")), Some(Vector(f("id", "integer"), f("name"))))
      val projections = PipelineAnalyzeService.analyzeNodes(steps, roots, sec)
      val ws = AnalyzeSchemaWarnings.compute(steps, projections, sec)
      codes(ws) shouldBe Vector("lk" -> TypeMismatch)
      ws.head.message should startWith("lookup:")
    }

    "warn when the lookupKey is absent from a lane secondary" in {
      val (steps, roots) = laneLookup(("id", "cust_id"), "\"name\"", Vector(f("id")), Vector(f("id"), f("name")))
      val ws = warnings(steps, roots)
      codes(ws) shouldBe Vector("lk" -> Missing)
      ws.head.message should startWith("lookup:")
      ws.head.message should include("reference match field 'cust_id'")
    }

    "warn when the lookupKey is absent from a source secondary" in {
      val (steps, roots, sec) = sourceLookup(("id", "cust_id"), "\"name\"", Vector(f("id")), Some(Vector(f("id"), f("name"))))
      val ws = AnalyzeSchemaWarnings.compute(steps, PipelineAnalyzeService.analyzeNodes(steps, roots, sec), sec)
      codes(ws) shouldBe Vector("lk" -> Missing)
      ws.head.message should include("cust_id")
    }

    "GUARD: not warn when key families match (integer vs float)" in {
      val (steps, roots) = laneLookup(("id", "id"), "\"name\"", Vector(f("id", "integer")), Vector(f("id", "float"), f("name")))
      warnings(steps, roots) shouldBe empty
    }

    "GUARD: not warn when the input types are untrusted (after a compute)" in {
      val compute = node("c", Some("laneL"), 5, "compute", """{"column":"id","expression":"$a * 1","type":"float"}""")
      val (steps, roots) = laneLookup(("id", "id"), "\"name\"", Vector(f("a", "float")), Vector(f("id", "string"), f("name")), leftPrefix = Vector(compute))
      warnings(steps, roots) shouldBe empty
    }

    "GUARD: not warn for an unresolved source secondary" in {
      val (steps, roots, sec) = sourceLookup(("customer_id", "id"), "\"name\"", Vector(f("customer_id", "string")), None)
      AnalyzeSchemaWarnings.compute(steps, PipelineAnalyzeService.analyzeNodes(steps, roots, sec), sec) shouldBe empty
    }

    "GUARD: keep a source-secondary lookup's output type-untrusted for a downstream join" in {
      val lk = node("lk", Some("laneL"), 5, "lookup",
        """{"secondaryInput":{"kind":"source","dataSourceId":"ds"},"sourceKey":"k","lookupKey":"k","columns":["val"]}""")
      val (steps, roots) = laneJoin(Vector(f("k", "string")), Vector(f("val", "integer")), key = "val", leftPrefix = Vector(lk))
      val sec = Map("ds" -> Vector(f("k", "string"), f("val", "integer")))
      val ws = AnalyzeSchemaWarnings.compute(steps, PipelineAnalyzeService.analyzeNodes(steps, roots, sec), sec)
      ws.filter(_.code == TypeMismatch) shouldBe empty
    }
  }

  // HEL-1465: the lookup warnings name the fields by the labels on the lookup card ("Match on field" /
  // "Reference match field"), not the config keys; the join wording ("key '...'") is untouched.
  "lookup warning wording (HEL-1465)" should {

    "name the fields by the card labels in the type-mismatch message" in {
      val (steps, roots) = laneLookup(("customer_id", "id"), "\"name\"", Vector(f("customer_id", "string")), Vector(f("id", "integer"), f("name")))
      val ws = warnings(steps, roots)
      codes(ws) shouldBe Vector("lk" -> TypeMismatch)
      ws.head.message shouldBe "lookup: match field 'customer_id' is string on the input but reference match field 'id' is integer on the secondary input; " +
        "values of different types never match, so no row will find a match (types are from the inferred schemas)"
      ws.head.message should not include "source key"
      ws.head.message should not include "lookup key"
    }

    "call a missing secondary-side field the reference match field" in {
      val (steps, roots) = laneLookup(("id", "cust_id"), "\"name\"", Vector(f("id")), Vector(f("id"), f("name")))
      val ws = warnings(steps, roots)
      codes(ws) shouldBe Vector("lk" -> Missing)
      ws.head.message shouldBe "lookup: reference match field 'cust_id' not found in this step's inferred secondary input schema (available: id, name)"
    }

    "call a missing input-side field the match field" in {
      val (steps, roots) = laneLookup(("nope", "id"), "\"name\"", Vector(f("id")), Vector(f("id"), f("name")))
      val ws = warnings(steps, roots)
      codes(ws) shouldBe Vector("lk" -> Missing)
      ws.head.message shouldBe "lookup: match field 'nope' not found in this step's inferred input schema (available: id)"
    }

    "GUARD: leave the join missing-key wording unchanged" in {
      val (steps, roots) = laneJoin(Vector(f("id", "string")), Vector(f("other", "string")))
      warnings(steps, roots).map(_.message) shouldBe Vector(
        "join: key 'id' not found in this step's inferred secondary input schema (available: other)")
      val (leftSteps, leftRoots) = laneJoin(Vector(f("other", "string")), Vector(f("id", "integer")))
      warnings(leftSteps, leftRoots).map(_.message) shouldBe Vector(
        "join: field 'id' not found in this step's inferred input schema (available: other)")
    }
  }

  "lookup over a source secondary column rename (HEL-1414)" should {
    "warn for a requested column colliding with an input column" in {
      val (steps, roots, sec) = sourceLookup(("id", "id"), "\"name\"", Vector(f("id"), f("name")), Some(Vector(f("id"), f("name"))))
      val projections = PipelineAnalyzeService.analyzeNodes(steps, roots, sec)
      val ws = AnalyzeSchemaWarnings.compute(steps, projections, sec)
      codes(ws) shouldBe Vector("lk" -> Renamed)
      ws.head.message should include("right_name")
    }
  }

  "ordering" should {
    "be by step position, then id, then code" in {
      val (steps0, roots) = laneJoin(Vector(f("id", "string"), f("total")), Vector(f("id", "integer"), f("total")))
      val after = node("late", Some("join"), 20, "select", """{"fields":["nope"]}""")
      val ws = warnings(steps0 :+ after, roots)
      codes(ws) shouldBe Vector("join" -> Renamed, "join" -> TypeMismatch, "late" -> Missing)
    }
  }

  // ---------------------------------------------------------------- D4 runtime probe (task 1.3)

  "join runtime value equality (probe backing the type families)" should {
    implicit val ec: ExecutionContext = ExecutionContext.global
    val now = Instant.now()
    type Row = Map[String, Any]

    def matches(leftKey: Any, rightKey: Any): Boolean = {
      val step = JoinStep(PipelineStepId("j"), PipelineId("p"), 0, JoinConfig(SecondaryInput.Lane("r"), "id", "inner"), now, now)
      val right: Seq[Row] = Seq(Map("id" -> rightKey, "v" -> 1))
      val ctx = PipelineExecutionContext(
        dataSourceRepo = new DataSourceRepository(null)(ec),
        loadSource     = _ => Future.failed(new IllegalStateException("unused")),
        resolveLane    = id => if (id == "r") Some(right) else None
      )
      Await.result(step.evaluate(Seq(Map("id" -> leftKey)), ctx), 5.seconds).nonEmpty
    }

    "match every numeric class pair (Int, Long, Double, BigDecimal) through the real JoinStep index" in {
      val numerics: Seq[Any] = Seq(1, 1L, 1.0, BigDecimal(1))
      for (l <- numerics; r <- numerics) withClue(s"${l.getClass.getSimpleName} vs ${r.getClass.getSimpleName}") {
        matches(l, r) shouldBe true
      }
    }

    "never match a String against a number or boolean" in {
      matches("1", 1) shouldBe false
      matches("1", 1L) shouldBe false
      matches("1", 1.0) shouldBe false
      matches(1L, "1") shouldBe false
      matches("true", true) shouldBe false
      matches(true, 1) shouldBe false
    }
  }
}
