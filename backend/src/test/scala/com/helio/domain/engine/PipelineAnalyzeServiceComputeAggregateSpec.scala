package com.helio.domain.engine

import com.helio.domain.engine.PipelineAnalyzeService._
import com.helio.domain.engine.PipelineAnalyzeServiceTestSupport.{baseSchema, field, step}
import com.helio.domain.steps.{AggregateConfig, AggregateField, AggregateStep, Aggregation}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** analyze: compute and aggregate steps (split out of PipelineAnalyzeServiceSpec). */
class PipelineAnalyzeServiceComputeAggregateSpec extends AnyWordSpec with Matchers {

  "PipelineAnalyzeService.analyze" should {

    "compute — appends the declared output field to the schema (unified config shape)" in {
      val cfg    = """{"column":"tax","expression":"$amount * 0.1","type":"number"}"""
      val steps  = Vector(step("compute", cfg))
      val result = analyze(steps, baseSchema)

      result(0).validationError shouldBe None
      val names = result(0).outputSchema.map(_.name)
      names should contain allOf ("order_id", "amount", "created_at", "tax")
      result(0).outputSchema should have size (baseSchema.size + 1)
      result(0).outputSchema.last shouldBe SchemaField("tax", "float")
    }

    "compute — infers output field type from the expression, ignoring a stale wire type" in {
      val cfg    = """{"column":"label","expression":"concat($order_id, $amount)","type":"number"}"""
      val steps  = Vector(step("compute", cfg))
      val result = analyze(steps, baseSchema)

      result(0).validationError shouldBe None
      result(0).outputSchema.find(_.name == "label").map(_.`type`) shouldBe Some("string")
    }

    "compute — numeric functions infer float with no validationError (HEL-1315)" in {
      val cfg    = """{"column":"r","expression":"round($amount * 100, 1)","type":"string"}"""
      val result = analyze(Vector(step("compute", cfg)), baseSchema)

      result(0).validationError shouldBe None
      result(0).outputSchema.last shouldBe SchemaField("r", "float")
      val cfg2    = """{"column":"m","expression":"mod($amount, 3)","type":"string"}"""
      val result2 = analyze(Vector(step("compute", cfg2)), baseSchema)
      result2(0).validationError shouldBe None
      result2(0).outputSchema.last shouldBe SchemaField("m", "float")
    }

    "compute — unknown function surfaces the supported-function listing as validationError (HEL-1315)" in {
      val cfg    = """{"column":"r","expression":"reverse($order_id)","type":"string"}"""
      val result = analyze(Vector(step("compute", cfg)), baseSchema)

      result(0).validationError.get should include("supported functions: abs, add_days, ceil, coalesce, concat, date_trunc, floor")
      result(0).outputSchema shouldBe baseSchema
    }

    "compute — mixed numeric/text coalesce surfaces a validationError naming coalesce (HEL-1423)" in {
      val cfg    = """{"column":"r","expression":"coalesce($amount, \"n/a\")","type":"float"}"""
      val result = analyze(Vector(step("compute", cfg)), baseSchema)

      result(0).validationError.get should include("coalesce")
      result(0).validationError.get should include("concat(")
      result(0).outputSchema.map(_.name) should contain("r") // column still projected (wire-type fallback)
    }

    "compute — same-type coalesce has no validationError and infers the common type (HEL-1423)" in {
      val cfg    = """{"column":"r","expression":"coalesce($order_id, \"\")","type":"float"}"""
      val result = analyze(Vector(step("compute", cfg)), baseSchema)
      result(0).validationError shouldBe None
      result(0).outputSchema.last shouldBe SchemaField("r", "string")

      val cfg2    = """{"column":"r","expression":"coalesce(concat($amount), \"n/a\")","type":"float"}"""
      val result2 = analyze(Vector(step("compute", cfg2)), baseSchema)
      result2(0).validationError shouldBe None
      result2(0).outputSchema.last shouldBe SchemaField("r", "string")
    }

    "compute — single-field-reference expression infers the referenced field's type" in {
      val cfg    = """{"column":"label","expression":"$order_id","type":"number"}"""
      val steps  = Vector(step("compute", cfg))
      val result = analyze(steps, baseSchema)

      result(0).validationError shouldBe None
      result(0).outputSchema.find(_.name == "label").map(_.`type`) shouldBe Some("string")
    }

    "compute — computed field is visible to downstream steps" in {
      val computeCfg = """{"column":"tax","expression":"$amount * 0.1","type":"number"}"""
      val selectCfg  = """{"fields":["order_id","tax"]}"""
      val steps = Vector(
        step("compute", computeCfg, position = 0),
        step("select",  selectCfg,  position = 1)
      )
      val result = analyze(steps, baseSchema)

      result(1).inputSchema.map(_.name) should contain ("tax")
      result(1).outputSchema.map(_.name) shouldBe Vector("order_id", "tax")
    }

    "compute — malformed config (missing column key) produces validationError and identity outputSchema" in {
      val steps  = Vector(step("compute", """{"expression":"$amount * 0.1","type":"number"}"""))
      val result = analyze(steps, baseSchema)
      result(0).validationError should not be empty
      result(0).outputSchema shouldBe baseSchema
    }

    "compute — malformed config (empty JSON) produces validationError and identity outputSchema" in {
      val steps  = Vector(step("compute", "{}"))
      val result = analyze(steps, baseSchema)
      result(0).validationError should not be empty
      result(0).outputSchema shouldBe baseSchema
    }

    "compute — a legacy bare-identifier expression is flagged with a validationError but still appends the wire-typed field" in {
      val cfg    = """{"column":"revenue","expression":"amount * 0.1","type":"number"}"""
      val steps  = Vector(step("compute", cfg))
      val result = analyze(steps, baseSchema)

      result(0).validationError shouldBe Some("Column references require a '$' prefix")
      result(0).outputSchema.find(_.name == "revenue").map(_.`type`) shouldBe Some("float")
    }

    "compute — an unknown $-prefixed field reference is flagged with a validationError and falls back to the wire type" in {
      val cfg    = """{"column":"x","expression":"$missing * 2","type":"number"}"""
      val steps  = Vector(step("compute", cfg))
      val result = analyze(steps, baseSchema)

      result(0).validationError shouldBe Some("Unknown field: missing")
      result(0).outputSchema.find(_.name == "x").map(_.`type`) shouldBe Some("float")
    }

    // HEL-867 task 2.2: verify the dotted-reference error wording end-to-end on the
    // step-card validationError surface a user actually reads, not only at the
    // evaluator's return value.
    "compute — a \"double\" wire type in the fallback path is canonicalized to float (HEL-895/638/906 cycle 3)" in {
      val cfg    = """{"column":"revenue","expression":"amount * 0.1","type":"double"}"""
      val steps  = Vector(step("compute", cfg))
      val result = analyze(steps, baseSchema)

      // "amount * 0.1" is a legacy bare-identifier expression -- validate() rejects it, so this
      // exercises the Left(validationMsg) branch's canonicalizeLegacyType(wireType) call.
      result(0).validationError shouldBe Some("Column references require a '$' prefix")
      result(0).outputSchema.find(_.name == "revenue").map(_.`type`) shouldBe Some("float")
    }

        "compute — an unresolved dotted reference produces a validationError that names the whole" +
      " dotted reference, states it is matched as a literal flattened column (not a path), and" +
      " does not imply traversal was attempted" in {
      val cfg    = """{"column":"x","expression":"$stats.pts_ppr * 2","type":"number"}"""
      val steps  = Vector(step("compute", cfg))
      val result = analyze(steps, baseSchema)

      val msg = result(0).validationError.getOrElse(fail("Expected a validationError"))
      msg should include ("stats.pts_ppr")
      msg should include ("literal")
      msg should include ("not traversed as a path")
      result(0).outputSchema.find(_.name == "x").map(_.`type`) shouldBe Some("float")
    }


    "aggregate — groupBy fields plus alias fields in outputSchema" in {
      val cfg = """{
        "groupBy":[{"name":"created_at","type":"string"}],
        "aggregations":[
          {"alias":"total_amount","fn":"sum","field":"amount"},
          {"alias":"row_count","fn":"count","field":"order_id"}
        ]
      }"""
      val steps  = Vector(step("aggregate", cfg))
      val result = analyze(steps, baseSchema)

      result(0).validationError shouldBe None
      val output = result(0).outputSchema
      output.map(_.name) shouldBe Vector("created_at", "total_amount", "row_count")
      output.find(_.name == "created_at").map(_.`type`) shouldBe Some("string")
      output.find(_.name == "total_amount").map(_.`type`) shouldBe Some("float")
      output.find(_.name == "row_count").map(_.`type`) shouldBe Some("integer")
    }

    "aggregate — groupBy field with a non-canonical legacy type (double/long/date) is canonicalized (HEL-906 cycle 4)" in {
      val cfg = """{
        "groupBy":[{"name":"amount","type":"double"},{"name":"order_id","type":"long"},{"name":"created_at","type":"date"}],
        "aggregations":[]
      }"""
      val steps  = Vector(step("aggregate", cfg))
      val result = analyze(steps, baseSchema)

      result(0).validationError shouldBe None
      val output = result(0).outputSchema
      output.find(_.name == "amount").map(_.`type`) shouldBe Some("float")
      output.find(_.name == "order_id").map(_.`type`) shouldBe Some("integer")
      output.find(_.name == "created_at").map(_.`type`) shouldBe Some("timestamp")
    }

    "aggregate — count fn always yields integer type" in {
      val cfg = """{
        "groupBy":[],
        "aggregations":[{"alias":"cnt","fn":"count","field":"order_id"}]
      }"""
      val steps  = Vector(step("aggregate", cfg))
      val result = analyze(steps, baseSchema)
      result(0).outputSchema.find(_.name == "cnt").map(_.`type`) shouldBe Some("integer")
    }

    "aggregate — min/max infer float regardless of the source field type (apply returns Doubles)" in {
      val cfg = """{
        "groupBy":[],
        "aggregations":[
          {"alias":"min_amt","fn":"min","field":"amount"},
          {"alias":"max_created","fn":"max","field":"created_at"}
        ]
      }"""
      val steps  = Vector(step("aggregate", cfg))
      val result = analyze(steps, baseSchema)
      result(0).outputSchema.find(_.name == "min_amt").map(_.`type`) shouldBe Some("float")
      result(0).outputSchema.find(_.name == "max_created").map(_.`type`) shouldBe Some("float")
    }

    // ── HEL-1310 ───────────────────────────────────────────────────────────────
    "aggregate — median/percentile infer float and count_distinct infers integer, case-insensitively" in {
      val cfg = """{"groupBy":[],"aggregations":[
        {"alias":"m","fn":"median","field":"amount"},
        {"alias":"p","fn":"percentile","field":"amount","p":95},
        {"alias":"d","fn":"count_distinct","field":"order_id"},
        {"alias":"s","fn":"SUM","field":"amount"},
        {"alias":"M","fn":"MEDIAN","field":"order_id"}
      ]}"""
      val result = analyze(Vector(step("aggregate", cfg)), baseSchema)
      result(0).validationError shouldBe None
      def t(n: String) = result(0).outputSchema.find(_.name == n).map(_.`type`)
      t("m") shouldBe Some("float")
      t("p") shouldBe Some("float")
      t("d") shouldBe Some("integer")
      t("s") shouldBe Some("float")
      t("M") shouldBe Some("float")
    }

    "aggregate — each invalid-p / unsupported-fn case yields exactly ONE validationError naming the problem" in {
      def run(item: String) = analyze(Vector(step("aggregate", s"""{"groupBy":[],"aggregations":[$item]}""")), baseSchema)(0)
      val cases = Seq(
        """{"alias":"a","fn":"percentile","field":"amount"}"""                -> "requires 'p'",
        """{"alias":"a","fn":"percentile","field":"amount","p":-1}"""         -> "between 0 and 100",
        """{"alias":"a","fn":"percentile","field":"amount","p":100.5}"""      -> "between 0 and 100",
        """{"alias":"a","fn":"sum","field":"amount","p":50}"""                -> "only valid for percentile",
        """{"alias":"a","fn":"bogus_fn","field":"amount"}"""                  -> "Unsupported aggregation function"
      )
      cases.foreach { case (item, msg) =>
        withClue(item) {
          val err = run(item).validationError.getOrElse(fail("expected a validationError"))
          err should include(msg)
          err.split("; ") should have length 1
        }
      }
      stepConfigProblem("aggregate", """{"groupBy":[],"aggregations":[{"alias":"a","fn":"percentile","field":"amount"}]}""").get should include("requires 'p'")
      stepConfigProblem("aggregate", """{"groupBy":[],"aggregations":[{"alias":"a","fn":"percentile","field":"amount","p":90}]}""") shouldBe None
    }

    // Apply/infer parity: iterates AggregateStep.SupportedFunctions over integer- and float-declared
    // fields, so a function added without an inference case fails here without any edit to this
    // test, and a fn whose inferred type tracks the declared type (min/max) fails on the integer field.
    "aggregate — inferred type matches the runtime value type apply produces, for every supported fn and declared field type (HEL-1310 parity)" in {
      AggregateStep.SupportedFunctions should not be empty
      for {
        declared <- Seq("integer", "float")
        fn       <- AggregateStep.SupportedFunctions
      } withClue(s"fn=$fn declared=$declared: ") {
        val agg = Aggregation("out", fn, "amount", if (fn == "percentile") Some(50.0) else None)
        val cfg = AggregateConfig(Vector.empty[AggregateField], Vector(agg))
        val rows: Seq[Map[String, Any]] = Seq(
          Map("amount" -> 1.5, "order_id" -> "a"), Map("amount" -> 2.5, "order_id" -> "b"), Map("amount" -> 4.0, "order_id" -> "b")
        )
        val runtime  = AggregateStep.apply(rows, cfg).head("out")
        val schema   = Vector(field("amount", declared), field("order_id", "string"))
        val inferred = analyze(Vector(step("aggregate", cfg.toJson.compactPrint)), schema)(0).outputSchema.find(_.name == "out").map(_.`type`)
        val expected = runtime match {
          case _: Double => "float"
          case _: Long   => "integer"
          case other     => fail(s"unexpected runtime type ${other.getClass} for $fn")
        }
        inferred shouldBe Some(expected)
      }
    }

    // apply only ever returns Doubles for min/max, so a non-numeric declared type (a CSV
    // numeric-text column is `string` until cast) still infers float.
    "aggregate — min/max infer float for string- and timestamp-declared fields too (HEL-1407)" in {
      val schema = Vector(field("txt", "string"), field("ts", "timestamp"))
      val cfg = """{"groupBy":[],"aggregations":[
        {"alias":"a","fn":"min","field":"txt"},
        {"alias":"b","fn":"max","field":"ts"}
      ]}"""
      val out = analyze(Vector(step("aggregate", cfg)), schema)(0).outputSchema
      out.map(f => f.name -> f.`type`) shouldBe Vector("a" -> "float", "b" -> "float")
    }

    "aggregate — malformed config produces validationError and identity outputSchema" in {
      val steps  = Vector(step("aggregate", """{"groupBy":"bad"}"""))
      val result = analyze(steps, baseSchema)
      result(0).validationError should not be empty
      result(0).outputSchema shouldBe baseSchema
    }
  }
}
