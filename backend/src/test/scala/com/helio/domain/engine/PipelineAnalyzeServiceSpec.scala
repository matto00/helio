package com.helio.domain.engine

import com.helio.domain.engine.PipelineAnalyzeService._
import com.helio.domain.engine.PipelineAnalyzeServiceTestSupport.{baseSchema, field, step}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

class PipelineAnalyzeServiceSpec extends AnyWordSpec with Matchers {

  "PipelineAnalyzeService.analyze" should {

    "return an empty result for an empty step list" in {
      val result = analyze(Vector.empty, baseSchema)
      result shouldBe empty
    }


    "select — filters fields present in config.fields" in {
      val steps = Vector(step("select", """{"fields":["order_id","amount"]}"""))
      val result = analyze(steps, baseSchema)

      result should have size 1
      result(0).validationError shouldBe None
      result(0).inputSchema  shouldBe baseSchema
      result(0).outputSchema shouldBe Vector(field("order_id", "string"), field("amount", "float"))
    }

    "select — empty fields list produces empty outputSchema" in {
      val steps  = Vector(step("select", """{"fields":[]}"""))
      val result = analyze(steps, baseSchema)

      result(0).outputSchema shouldBe empty
      result(0).validationError shouldBe None
    }

    "select — malformed config produces validationError and identity outputSchema" in {
      val steps  = Vector(step("select", "NOT_JSON"))
      val result = analyze(steps, baseSchema)

      result(0).validationError should not be empty
      result(0).outputSchema shouldBe baseSchema
    }


    "rename — replaces field names per config.renames map" in {
      val steps  = Vector(step("rename", """{"renames":{"order_id":"id","amount":"total"}}"""))
      val result = analyze(steps, baseSchema)

      result(0).validationError shouldBe None
      val names = result(0).outputSchema.map(_.name)
      names should contain("id")
      names should contain("total")
      names should contain("created_at")
      names should not contain "order_id"
      names should not contain "amount"
    }

    "rename — malformed config produces validationError and identity outputSchema" in {
      val steps  = Vector(step("rename", """{"renames": "not-a-map"}"""))
      val result = analyze(steps, baseSchema)

      result(0).validationError should not be empty
      result(0).outputSchema shouldBe baseSchema
    }


    "cast — retypes fields per config.casts map" in {
      val steps  = Vector(step("cast", """{"casts":{"amount":"integer"}}"""))
      val result = analyze(steps, baseSchema)

      result(0).validationError shouldBe None
      result(0).outputSchema.find(_.name == "amount").map(_.`type`) shouldBe Some("integer")
      result(0).outputSchema.find(_.name == "order_id").map(_.`type`) shouldBe Some("string")
    }

    "cast — malformed config produces validationError and identity outputSchema" in {
      val steps  = Vector(step("cast", """{"casts": 42}"""))
      val result = analyze(steps, baseSchema)

      result(0).validationError should not be empty
      result(0).outputSchema shouldBe baseSchema
    }

    "cast — non-canonical legacy target types (double/long/date) are canonicalized (HEL-895/638/906 cycle 3)" in {
      val steps  = Vector(step("cast", """{"casts":{"amount":"double","order_id":"long","created_at":"date"}}"""))
      val result = analyze(steps, baseSchema)

      result(0).validationError shouldBe None
      result(0).outputSchema.find(_.name == "amount").map(_.`type`) shouldBe Some("float")
      result(0).outputSchema.find(_.name == "order_id").map(_.`type`) shouldBe Some("integer")
      result(0).outputSchema.find(_.name == "created_at").map(_.`type`) shouldBe Some("timestamp")
    }


    "filter — identity: outputSchema equals inputSchema" in {
      val steps  = Vector(step("filter", """{"expression":"amount > 0"}"""))
      val result = analyze(steps, baseSchema)
      result(0).outputSchema shouldBe baseSchema
      result(0).validationError shouldBe None
    }

    "limit — identity: outputSchema equals inputSchema" in {
      val steps  = Vector(step("limit", """{"n":100}"""))
      val result = analyze(steps, baseSchema)
      result(0).outputSchema shouldBe baseSchema
      result(0).validationError shouldBe None
    }

    "sort — identity: outputSchema equals inputSchema" in {
      val steps  = Vector(step("sort", """{"by":"amount","dir":"desc"}"""))
      val result = analyze(steps, baseSchema)
      result(0).outputSchema shouldBe baseSchema
      result(0).validationError shouldBe None
    }

    "dedupe — identity: outputSchema equals inputSchema" in {
      val steps  = Vector(step("dedupe", """{"keys":["order_id"],"keep":"first"}"""))
      val result = analyze(steps, baseSchema)
      result(0).outputSchema shouldBe baseSchema
      result(0).validationError shouldBe None
    }

    "fillnull — identity: outputSchema equals inputSchema" in {
      val steps  = Vector(step("fillnull", """{"columns":["amount"],"strategy":"mean"}"""))
      val result = analyze(steps, baseSchema)
      result(0).outputSchema shouldBe baseSchema
      result(0).validationError shouldBe None
    }

    // HEL-384 — union: documented best-effort passthrough (design.md Decision
    // 6) for an UNRESOLVED source secondary. This harness supplies no
    // `secondarySourceSchemas` entry for `ds-2`, so the output schema is
    // exactly the input schema unchanged (HEL-1520: a supplied schema is
    // projected instead, see the cases further down), and — unlike
    // JoinStep, which has no case here at all — this is a real dispatch case,
    // so no validationError is emitted.
    "union — identity passthrough: outputSchema equals inputSchema, no validationError" in {
      val steps  = Vector(step("union", """{"secondaryInput":{"kind":"source","dataSourceId":"ds-2"},"mode":"byName"}"""))
      val result = analyze(steps, baseSchema)
      result(0).outputSchema shouldBe baseSchema
      result(0).validationError shouldBe None
    }

    // HEL-386 — lookup: additive best-effort typing (design.md Decision 7).
    // The reference source's schema isn't resolved at analyze time, so each
    // requested `columns` entry is appended typed string, and this is a real
    // dispatch case — no validationError is emitted.
    "lookup — appends the requested columns typed string, no validationError" in {
      val cfg = """{"secondaryInput":{"kind":"source","dataSourceId":"ds-2"},"sourceKey":"order_id","lookupKey":"code","columns":["label","category"]}"""
      val steps  = Vector(step("lookup", cfg))
      val result = analyze(steps, baseSchema)
      result(0).outputSchema shouldBe (baseSchema :+ field("label", "string") :+ field("category", "string"))
      result(0).validationError shouldBe None
    }

    "lookup — a same-named field is kept and the looked-up column is appended as right_<name> (HEL-1250)" in {
      val cfg = """{"secondaryInput":{"kind":"source","dataSourceId":"ds-2"},"sourceKey":"order_id","lookupKey":"code","columns":["amount"]}"""
      val steps  = Vector(step("lookup", cfg))
      val result = analyze(steps, baseSchema)
      result(0).outputSchema shouldBe Vector(
        field("order_id", "string"), field("amount", "float"), field("created_at", "string"), field("right_amount", "string")
      )
      result(0).validationError shouldBe None
    }

    "lookup — empty columns is a no-op, outputSchema equals inputSchema" in {
      val cfg = """{"secondaryInput":{"kind":"source","dataSourceId":"ds-2"},"sourceKey":"order_id","lookupKey":"code","columns":[]}"""
      val steps  = Vector(step("lookup", cfg))
      val result = analyze(steps, baseSchema)
      result(0).outputSchema shouldBe baseSchema
      result(0).validationError shouldBe None
    }


    "assert — identity output schema, no validationError for a well-formed config" in {
      val cfg = """{"rules":[{"kind":"notNull","field":"order_id","params":{},"severity":"error"}]}"""
      val steps  = Vector(step("assert", cfg))
      val result = analyze(steps, baseSchema)
      result(0).outputSchema shouldBe baseSchema
      result(0).validationError shouldBe None
    }

    "assert — empty rules produces identity output schema and no validationError" in {
      val steps  = Vector(step("assert", """{"rules":[]}"""))
      val result = analyze(steps, baseSchema)
      result(0).outputSchema shouldBe baseSchema
      result(0).validationError shouldBe None
    }

    "assert — unknown field on a notNull rule produces a validationError naming the field, output schema unchanged" in {
      val cfg = """{"rules":[{"kind":"notNull","field":"missing_field","params":{},"severity":"error"}]}"""
      val steps  = Vector(step("assert", cfg))
      val result = analyze(steps, baseSchema)
      result(0).validationError.get should include ("missing_field")
      result(0).outputSchema shouldBe baseSchema
    }

    "assert — invalid kind produces a validationError naming the kind, output schema unchanged" in {
      val cfg = """{"rules":[{"kind":"bogus","field":null,"params":{},"severity":"error"}]}"""
      val steps  = Vector(step("assert", cfg))
      val result = analyze(steps, baseSchema)
      result(0).validationError.get should include ("bogus")
      result(0).outputSchema shouldBe baseSchema
    }

    "assert — invalid severity produces a validationError naming the severity, output schema unchanged" in {
      val cfg = """{"rules":[{"kind":"unique","field":"order_id","params":{},"severity":"critical"}]}"""
      val steps  = Vector(step("assert", cfg))
      val result = analyze(steps, baseSchema)
      result(0).validationError.get should include ("critical")
      result(0).outputSchema shouldBe baseSchema
    }

    "assert — rowCountMin rule is not checked against field, no validationError from an absent field" in {
      val cfg = """{"rules":[{"kind":"rowCountMin","field":null,"params":{"count":1},"severity":"warn"}]}"""
      val steps  = Vector(step("assert", cfg))
      val result = analyze(steps, baseSchema)
      result(0).validationError shouldBe None
      result(0).outputSchema shouldBe baseSchema
    }

    "assert — rowCountMax rule is not checked against field, no validationError from an absent field" in {
      val cfg = """{"rules":[{"kind":"rowCountMax","field":null,"params":{"count":100},"severity":"warn"}]}"""
      val steps  = Vector(step("assert", cfg))
      val result = analyze(steps, baseSchema)
      result(0).validationError shouldBe None
      result(0).outputSchema shouldBe baseSchema
    }

    "assert — missing field on a field-required rule produces a validationError" in {
      val cfg = """{"rules":[{"kind":"unique","field":null,"params":{},"severity":"warn"}]}"""
      val steps  = Vector(step("assert", cfg))
      val result = analyze(steps, baseSchema)
      result(0).validationError.get should include ("missing field")
      result(0).outputSchema shouldBe baseSchema
    }

    "assert — problems across multiple rules are aggregated into one validationError, not short-circuited on the first" in {
      val cfg = """{"rules":[
          {"kind":"bogus","field":null,"params":{},"severity":"error"},
          {"kind":"notNull","field":"missing_field","params":{},"severity":"error"}
        ]}"""
      val steps  = Vector(step("assert", cfg))
      val result = analyze(steps, baseSchema)
      result(0).validationError.get should include ("bogus")
      result(0).validationError.get should include ("missing_field")
      result(0).outputSchema shouldBe baseSchema
    }

    "assert — malformed config produces validationError and identity outputSchema" in {
      val steps  = Vector(step("assert", "NOT_JSON"))
      val result = analyze(steps, baseSchema)
      result(0).validationError should not be empty
      result(0).outputSchema shouldBe baseSchema
    }

  }
}
