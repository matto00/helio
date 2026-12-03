package com.helio.domain.engine

import com.helio.domain.engine.PipelineAnalyzeService._
import com.helio.domain.engine.PipelineAnalyzeServiceTestSupport.{baseSchema, field, step}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** analyze: reshaping steps, validation messages, cascades and unknown ops (split out of PipelineAnalyzeServiceSpec). */
class PipelineAnalyzeServiceReshapeSpec extends AnyWordSpec with Matchers {

  "PipelineAnalyzeService.analyze" should {

    "datebucket — overwrite case: resolved output field is retyped timestamp (HEL-895/638), no duplicate" in {
      val steps  = Vector(step("datebucket", """{"field":"created_at","granularity":"day"}"""))
      val result = analyze(steps, baseSchema)

      result(0).validationError shouldBe None
      result(0).outputSchema.count(_.name == "created_at") shouldBe 1
      result(0).outputSchema.find(_.name == "created_at").map(_.`type`) shouldBe Some("timestamp")
      // other fields pass through unchanged
      result(0).outputSchema.find(_.name == "order_id").map(_.`type`) shouldBe Some("string")
      result(0).outputSchema.find(_.name == "amount").map(_.`type`) shouldBe Some("float")
    }

    "datebucket — new outputColumn is appended, source field type unchanged" in {
      val steps  = Vector(step("datebucket", """{"field":"created_at","granularity":"month","outputColumn":"created_month"}"""))
      val result = analyze(steps, baseSchema)

      result(0).validationError shouldBe None
      result(0).outputSchema shouldBe baseSchema :+ field("created_month", "timestamp")
      result(0).outputSchema.find(_.name == "created_at").map(_.`type`) shouldBe Some("string")
    }

    "datebucket — malformed config produces validationError and identity outputSchema" in {
      val steps  = Vector(step("datebucket", "NOT_JSON"))
      val result = analyze(steps, baseSchema)

      result(0).validationError should not be empty
      result(0).outputSchema shouldBe baseSchema
    }


    "pivot — output schema is index-only, no false validation error" in {
      val steps  = Vector(step("pivot", """{"index":["order_id"],"column":"created_at","values":"amount","agg":"sum"}"""))
      val result = analyze(steps, baseSchema)

      result(0).validationError shouldBe None
      result(0).outputSchema shouldBe Vector(field("order_id", "string"))
    }

    "pivot — unknown index field yields a real validation error" in {
      val steps  = Vector(step("pivot", """{"index":["nonexistent"],"column":"created_at","values":"amount","agg":"sum"}"""))
      val result = analyze(steps, baseSchema)

      result(0).validationError should not be empty
      result(0).validationError.get should include ("nonexistent")
      result(0).outputSchema shouldBe baseSchema
    }

    "pivot — unknown column field yields a real validation error" in {
      val steps  = Vector(step("pivot", """{"index":["order_id"],"column":"missingCol","values":"amount","agg":"sum"}"""))
      val result = analyze(steps, baseSchema)

      result(0).validationError should not be empty
      result(0).validationError.get should include ("missingCol")
      result(0).outputSchema shouldBe baseSchema
    }

    "pivot — unknown values field yields a real validation error" in {
      val steps  = Vector(step("pivot", """{"index":["order_id"],"column":"created_at","values":"missingVals","agg":"sum"}"""))
      val result = analyze(steps, baseSchema)

      result(0).validationError should not be empty
      result(0).validationError.get should include ("missingVals")
      result(0).outputSchema shouldBe baseSchema
    }

    "pivot — multiple index fields all carry their looked-up types" in {
      val steps  = Vector(step("pivot", """{"index":["order_id","amount"],"column":"created_at","values":"amount","agg":"sum"}"""))
      val result = analyze(steps, baseSchema)

      result(0).validationError shouldBe None
      result(0).outputSchema shouldBe Vector(field("order_id", "string"), field("amount", "float"))
    }

    "pivot — malformed config produces validationError and identity outputSchema" in {
      val steps  = Vector(step("pivot", "NOT_JSON"))
      val result = analyze(steps, baseSchema)

      result(0).validationError should not be empty
      result(0).outputSchema shouldBe baseSchema
    }


    "window — appends outputColumn with integer type for row_number/rank/dense_rank" in {
      val steps  = Vector(step("window", """{"partitionBy":["order_id"],"orderBy":[{"field":"amount","direction":"desc"}],"function":"rank","outputColumn":"category_rank"}"""))
      val result = analyze(steps, baseSchema)

      result(0).validationError shouldBe None
      result(0).outputSchema shouldBe baseSchema :+ field("category_rank", "integer")
    }

    "window — appends outputColumn with canonical float type for running_sum (HEL-895/638)" in {
      val steps  = Vector(step("window", """{"partitionBy":["order_id"],"orderBy":[],"function":"running_sum","field":"amount","outputColumn":"cum"}"""))
      val result = analyze(steps, baseSchema)

      result(0).validationError shouldBe None
      result(0).outputSchema shouldBe baseSchema :+ field("cum", "float")
    }

    "window — infers lag/lead output type from field's declared type in the input schema" in {
      val steps  = Vector(step("window", """{"partitionBy":["order_id"],"orderBy":[],"function":"lag","field":"amount","outputColumn":"prev_amount"}"""))
      val result = analyze(steps, baseSchema)

      result(0).validationError shouldBe None
      result(0).outputSchema shouldBe baseSchema :+ field("prev_amount", "float")
    }

    "window — lag/lead falls back to string type when field is absent from the input schema" in {
      val steps  = Vector(step("window", """{"partitionBy":["order_id"],"orderBy":[],"function":"lag","field":"nonexistent","outputColumn":"prev"}"""))
      val result = analyze(steps, baseSchema)

      result(0).validationError shouldBe None
      result(0).outputSchema shouldBe baseSchema :+ field("prev", "string")
    }

    // HEL-859: before the analyze-time validation hook, `inferWindow`'s type
    // computation degraded an unrecognized function to "string" silently —
    // exactly the "validation that exists but only fires at execution" gap
    // this ticket closes. `window.function` is now analyze-time validated
    // (design.md Decision 6), so an unrecognized function is reported before
    // any run, with the identity-fallback outputSchema like every other
    // validation failure.
    "window — an unrecognized function is now reported as a validationError at analyze time" in {
      val steps  = Vector(step("window", """{"partitionBy":["order_id"],"orderBy":[],"function":"median","outputColumn":"m"}"""))
      val result = analyze(steps, baseSchema)

      result(0).validationError shouldBe defined
      result(0).validationError.get should include("median")
      result(0).outputSchema shouldBe baseSchema
    }

    "window — outputColumn replaces an existing field of the same name (collision rule)" in {
      val steps  = Vector(step("window", """{"partitionBy":["order_id"],"orderBy":[],"function":"rank","outputColumn":"amount"}"""))
      val result = analyze(steps, baseSchema)

      result(0).validationError shouldBe None
      result(0).outputSchema shouldBe Vector(field("order_id", "string"), field("created_at", "string"), field("amount", "integer"))
    }

    "window — malformed config produces validationError and identity outputSchema" in {
      val steps  = Vector(step("window", "NOT_JSON"))
      val result = analyze(steps, baseSchema)

      result(0).validationError should not be empty
      result(0).outputSchema shouldBe baseSchema
    }


    "unpivot — output schema is idVars + varName(string) + valueName(common type), no false validation error" in {
      val steps  = Vector(step("unpivot", """{"idVars":["order_id"],"valueVars":["amount"],"varName":"month","valueName":"value"}"""))
      val result = analyze(steps, baseSchema)

      result(0).validationError shouldBe None
      result(0).outputSchema shouldBe Vector(field("order_id", "string"), field("month", "string"), field("value", "float"))
    }

    "unpivot — mixed valueVars types fall back to string for valueName" in {
      val steps  = Vector(step("unpivot", """{"idVars":[],"valueVars":["amount","created_at"],"varName":"variable","valueName":"value"}"""))
      val result = analyze(steps, baseSchema)

      result(0).validationError shouldBe None
      result(0).outputSchema shouldBe Vector(field("variable", "string"), field("value", "string"))
    }

    "unpivot — unknown idVars field yields a real validation error" in {
      val steps  = Vector(step("unpivot", """{"idVars":["nonexistent"],"valueVars":["amount"],"varName":"variable","valueName":"value"}"""))
      val result = analyze(steps, baseSchema)

      result(0).validationError should not be empty
      result(0).validationError.get should include ("nonexistent")
      result(0).outputSchema shouldBe baseSchema
    }

    "unpivot — unknown valueVars field yields a real validation error" in {
      val steps  = Vector(step("unpivot", """{"idVars":[],"valueVars":["missingCol"],"varName":"variable","valueName":"value"}"""))
      val result = analyze(steps, baseSchema)

      result(0).validationError should not be empty
      result(0).validationError.get should include ("missingCol")
      result(0).outputSchema shouldBe baseSchema
    }

    "unpivot — malformed config produces validationError and identity outputSchema" in {
      val steps  = Vector(step("unpivot", "NOT_JSON"))
      val result = analyze(steps, baseSchema)

      result(0).validationError should not be empty
      result(0).outputSchema shouldBe baseSchema
    }


    "stringops — overwrite case: outputColumn == field retypes in place, no duplicate" in {
      val steps  = Vector(step("stringops", """{"operation":"trim","field":"order_id","outputColumn":"order_id"}"""))
      val result = analyze(steps, baseSchema)

      result(0).validationError shouldBe None
      result(0).outputSchema shouldBe Vector(field("amount", "float"), field("created_at", "string"), field("order_id", "string"))
      result(0).outputSchema.count(_.name == "order_id") shouldBe 1
    }

    "stringops — new outputColumn is appended, typed string" in {
      val steps  = Vector(step("stringops", """{"operation":"concat","fields":["order_id","created_at"],"separator":" ","outputColumn":"fullName"}"""))
      val result = analyze(steps, baseSchema)

      result(0).validationError shouldBe None
      result(0).outputSchema shouldBe baseSchema :+ field("fullName", "string")
    }

    "stringops — outputColumn replaces an existing field of a different name (collision rule)" in {
      val steps  = Vector(step("stringops", """{"operation":"upper","field":"order_id","outputColumn":"amount"}"""))
      val result = analyze(steps, baseSchema)

      result(0).validationError shouldBe None
      result(0).outputSchema shouldBe Vector(field("order_id", "string"), field("created_at", "string"), field("amount", "string"))
    }

    "stringops — malformed config produces validationError and identity outputSchema" in {
      val steps  = Vector(step("stringops", "NOT_JSON"))
      val result = analyze(steps, baseSchema)

      result(0).validationError should not be empty
      result(0).outputSchema shouldBe baseSchema
    }

    // HEL-859 (tasks.md 5.3): the ticket's own repro — the analyze surface
    // must catch an unsupported stringops operation BEFORE any run is
    // attempted, naming both the rejected value and the supported name the
    // reporter actually needed.
    "stringops — analyze-time validation: unsupported operation is reported before any run" in {
      val steps  = Vector(step("stringops", """{"operation":"regexExtract","field":"order_id","pattern":"(a)","outputColumn":"x"}"""))
      val result = analyze(steps, baseSchema)

      result(0).validationError shouldBe defined
      result(0).validationError.get should include("regexExtract")
      result(0).validationError.get should include("extractRegex")
      result(0).outputSchema shouldBe baseSchema
    }

    // HEL-859 (tasks.md 5.4): a valid stringops step is unaffected by the new
    // validation hook — it still reports no validationError and the
    // previously inferred outputSchema (not the identity fallback).
    "stringops — analyze-time validation: a valid operation still infers its outputSchema" in {
      val steps  = Vector(step("stringops", """{"operation":"extractRegex","field":"order_id","pattern":"(a)","outputColumn":"extracted"}"""))
      val result = analyze(steps, baseSchema)

      result(0).validationError shouldBe None
      result(0).outputSchema shouldBe baseSchema :+ field("extracted", "string")
    }

    // HEL-859 (tasks.md 5.5): proves the analyze-time validation hook is not
    // a stringops special case — fillnull's `strategy` is validated too.
    "fillnull — analyze-time validation: unsupported strategy is reported before any run" in {
      val steps  = Vector(step("fillnull", """{"columns":["amount"],"strategy":"bogus"}"""))
      val result = analyze(steps, baseSchema)

      result(0).validationError shouldBe defined
      result(0).validationError.get should include("bogus")
      result(0).validationError.get should include("mean")
      result(0).outputSchema shouldBe baseSchema
    }

    "fillnull — analyze-time validation: constant strategy without value is reported" in {
      val steps  = Vector(step("fillnull", """{"columns":["amount"],"strategy":"constant"}"""))
      val result = analyze(steps, baseSchema)

      result(0).validationError shouldBe defined
      result(0).validationError.get should include("requires 'value'")
      result(0).outputSchema shouldBe baseSchema
    }


    "rename cascade — renamed field is visible to downstream step" in {
      val steps = Vector(
        step("rename", """{"renames":{"order_id":"id"}}""",   position = 0),
        step("select", """{"fields":["id","amount"]}""",      position = 1)
      )
      val result = analyze(steps, baseSchema)

      result should have size 2
      // After rename, step 1 should see "id" (not "order_id")
      result(1).inputSchema.map(_.name) should contain("id")
      result(1).inputSchema.map(_.name) should not contain "order_id"
      // select then keeps only id and amount
      result(1).outputSchema.map(_.name) shouldBe Vector("id", "amount")
    }


    "malformed config step treats as identity so downstream steps get prior schema" in {
      val steps = Vector(
        step("select", "INVALID_JSON",                        position = 0),
        step("select", """{"fields":["order_id"]}""",         position = 1)
      )
      val result = analyze(steps, baseSchema)

      result(0).validationError should not be empty
      // Step 0 identity → step 1 inputSchema == baseSchema
      result(1).inputSchema shouldBe baseSchema
      result(1).outputSchema shouldBe Vector(field("order_id", "string"))
    }


    "unknown op produces validationError and identity outputSchema" in {
      val steps  = Vector(step("explode", """{}"""))
      val result = analyze(steps, baseSchema)
      result(0).validationError.map(_.toLowerCase) should not be empty
      result(0).outputSchema shouldBe baseSchema
    }
  }
}
