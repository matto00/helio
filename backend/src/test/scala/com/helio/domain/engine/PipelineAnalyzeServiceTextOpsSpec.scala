package com.helio.domain.engine

import com.helio.domain.engine.PipelineAnalyzeService._
import com.helio.domain.engine.PipelineAnalyzeServiceTestSupport.{baseSchema, field, step}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** analyze: text and document-shaping steps (split out of PipelineAnalyzeServiceSpec). */
class PipelineAnalyzeServiceTextOpsSpec extends AnyWordSpec with Matchers {

  "PipelineAnalyzeService.analyze" should {

    "splittext — valid string-body field appends indexField as integer" in {
      val schema = Vector(field("content", "string-body"))
      val steps  = Vector(step("splittext", """{"field":"content","indexField":"segmentIndex"}"""))
      val result = analyze(steps, schema)

      result(0).validationError shouldBe None
      result(0).outputSchema shouldBe Vector(
        field("content", "string-body"),
        field("segmentIndex", "integer")
      )
    }

    "splittext — unknown field is flagged at analyze time" in {
      val steps  = Vector(step("splittext", """{"field":"missing"}"""))
      val result = analyze(steps, baseSchema)

      result(0).validationError shouldBe Some("Unknown field 'missing'")
      result(0).outputSchema shouldBe baseSchema
    }

    "splittext — non-string-body field is flagged at analyze time" in {
      val steps  = Vector(step("splittext", """{"field":"price"}"""))
      val schema = Vector(field("price", "integer"))
      val result = analyze(steps, schema)

      result(0).validationError shouldBe Some(
        "Field 'price' is not a content field (string-body); splittext requires a string-body field"
      )
      result(0).outputSchema shouldBe schema
    }

    "splittext — missing indexField config defaults to 'segmentIndex'" in {
      val schema = Vector(field("content", "string-body"))
      val steps  = Vector(step("splittext", """{"field":"content"}"""))
      val result = analyze(steps, schema)

      result(0).validationError shouldBe None
      result(0).outputSchema.map(_.name) should contain("segmentIndex")
    }

    "splittext — indexField collision with an existing field replaces it (last write wins)" in {
      val schema = Vector(field("content", "string-body"), field("segmentIndex", "string"))
      val steps  = Vector(step("splittext", """{"field":"content","indexField":"segmentIndex"}"""))
      val result = analyze(steps, schema)

      result(0).validationError shouldBe None
      result(0).outputSchema shouldBe Vector(
        field("content", "string-body"),
        field("segmentIndex", "integer")
      )
    }

    "splittext — malformed config produces validationError and identity outputSchema" in {
      val steps  = Vector(step("splittext", "NOT_JSON"))
      val result = analyze(steps, baseSchema)

      result(0).validationError should not be empty
      result(0).outputSchema shouldBe baseSchema
    }

    // HEL-1105 task 4.5 (design.md D6): mirrors `splittext`'s validate-then-shape tests above.

    "convertformat — valid string-body field and supported pair sets outputField as string-body" in {
      val schema = Vector(field("content", "string-body"))
      val steps  = Vector(step("convertformat", """{"field":"content","from":"csv","to":"json"}"""))
      val result = analyze(steps, schema)

      result(0).validationError shouldBe None
      result(0).outputSchema shouldBe Vector(field("content", "string-body"))
    }

    "convertformat — a distinct outputField is appended as string-body, input field untouched" in {
      val schema = Vector(field("content", "string-body"))
      val steps  = Vector(step("convertformat", """{"field":"content","from":"csv","to":"json","outputField":"contentJson"}"""))
      val result = analyze(steps, schema)

      result(0).validationError shouldBe None
      result(0).outputSchema shouldBe Vector(field("content", "string-body"), field("contentJson", "string-body"))
    }

    "convertformat — unknown field is flagged at analyze time" in {
      val steps  = Vector(step("convertformat", """{"field":"missing","from":"csv","to":"json"}"""))
      val result = analyze(steps, baseSchema)

      result(0).validationError shouldBe Some("Unknown field 'missing'")
      result(0).outputSchema shouldBe baseSchema
    }

    "convertformat — non-string-body field is flagged at analyze time" in {
      val steps  = Vector(step("convertformat", """{"field":"price","from":"csv","to":"json"}"""))
      val schema = Vector(field("price", "integer"))
      val result = analyze(steps, schema)

      result(0).validationError shouldBe Some(
        "Field 'price' is not a content field (string-body); convertformat requires a string-body field"
      )
      result(0).outputSchema shouldBe schema
    }

    "convertformat — an unsupported pair is flagged at analyze time" in {
      // HEL-814 Decision 4: the write-path shape check (`validateRawConfig`, which
      // `ConvertFormatConfig.pairError` is folded into) runs BEFORE `inferOutputSchema`
      // dispatch, so a present-but-unsupported pair is caught there first -- this is the
      // SAME validationError surface `analyze` reports either way, just phrased by the
      // earlier hook rather than `inferConvertFormat`'s own message.
      val schema = Vector(field("content", "string-body"))
      val steps  = Vector(step("convertformat", """{"field":"content","from":"csv","to":"markdown"}"""))
      val result = analyze(steps, schema)

      result(0).validationError shouldBe defined
      result(0).validationError.get should include("unsupported from/to pair")
      result(0).outputSchema shouldBe schema
    }

    "convertformat — inferConvertFormat's own unsupported-pair message when invoked directly (bypassing the write-path hook)" in {
      val schema = Vector(field("content", "string-body"))
      val (outSchema, err) = inferOutputSchema("convertformat", """{"field":"content","from":"csv","to":"markdown"}""", schema)
      err shouldBe defined
      err.get should include("Unsupported convertformat pair")
      outSchema shouldBe schema
    }

    "convertformat — malformed config produces validationError and identity outputSchema" in {
      val steps  = Vector(step("convertformat", "NOT_JSON"))
      val result = analyze(steps, baseSchema)

      result(0).validationError should not be empty
      result(0).outputSchema shouldBe baseSchema
    }


    // HEL-1106 task 3.5 (design.md D7): mirrors convertformat's validate-then-shape tests above.

    "analyzewithai — valid string field appends the declared columns in declared order" in {
      val schema = Vector(field("content", "string"))
      val steps  = Vector(step(
        "analyzewithai",
        """{"inputField":"content","instruction":"go","outputSchema":[{"name":"sentiment","type":"string"},{"name":"score","type":"float"}]}"""
      ))
      val result = analyze(steps, schema)

      result(0).validationError shouldBe None
      result(0).outputSchema shouldBe Vector(field("content", "string"), field("sentiment", "string"), field("score", "float"))
    }

    "analyzewithai — accepts a string-body input field too" in {
      val schema = Vector(field("content", "string-body"))
      val steps  = Vector(step(
        "analyzewithai",
        """{"inputField":"content","instruction":"go","outputSchema":[{"name":"summary","type":"string"}]}"""
      ))
      val result = analyze(steps, schema)

      result(0).validationError shouldBe None
      result(0).outputSchema shouldBe Vector(field("content", "string-body"), field("summary", "string"))
    }

    "analyzewithai — unknown input field is flagged at analyze time" in {
      val steps  = Vector(step(
        "analyzewithai",
        """{"inputField":"missing","instruction":"go","outputSchema":[{"name":"sentiment","type":"string"}]}"""
      ))
      val result = analyze(steps, baseSchema)

      result(0).validationError shouldBe Some("Unknown field 'missing'")
      result(0).outputSchema shouldBe baseSchema
    }

    "analyzewithai — a non-string input field is flagged at analyze time" in {
      val steps  = Vector(step(
        "analyzewithai",
        """{"inputField":"amount","instruction":"go","outputSchema":[{"name":"sentiment","type":"string"}]}"""
      ))
      val result = analyze(steps, baseSchema)

      result(0).validationError shouldBe defined
      result(0).validationError.get should include("'amount' is not a string field")
      result(0).outputSchema shouldBe baseSchema
    }

    "analyzewithai — an invalid config (empty instruction) is flagged before inference runs" in {
      val schema = Vector(field("content", "string"))
      val steps  = Vector(step("analyzewithai", """{"inputField":"content","instruction":"","outputSchema":[{"name":"x","type":"string"}]}"""))
      val result = analyze(steps, schema)

      result(0).validationError shouldBe defined
      result(0).validationError.get should include("instruction")
      result(0).outputSchema shouldBe schema
    }

    "analyzewithai — malformed config produces validationError and identity outputSchema" in {
      val steps  = Vector(step("analyzewithai", "NOT_JSON"))
      val result = analyze(steps, baseSchema)

      result(0).validationError should not be empty
      result(0).outputSchema shouldBe baseSchema
    }

    "extractheadings — valid string-body field appends indexField and levelField as integer" in {
      val schema = Vector(field("content", "string-body"))
      val steps  = Vector(step("extractheadings", """{"field":"content","indexField":"headingIndex","levelField":"headingLevel"}"""))
      val result = analyze(steps, schema)

      result(0).validationError shouldBe None
      result(0).outputSchema shouldBe Vector(
        field("content", "string-body"),
        field("headingIndex", "integer"),
        field("headingLevel", "integer")
      )
    }

    "extractheadings — unknown field is flagged at analyze time" in {
      val steps  = Vector(step("extractheadings", """{"field":"missing"}"""))
      val result = analyze(steps, baseSchema)

      result(0).validationError shouldBe Some("Unknown field 'missing'")
      result(0).outputSchema shouldBe baseSchema
    }

    "extractheadings — non-string-body field is flagged at analyze time" in {
      val steps  = Vector(step("extractheadings", """{"field":"price"}"""))
      val schema = Vector(field("price", "integer"))
      val result = analyze(steps, schema)

      result(0).validationError shouldBe Some(
        "Field 'price' is not a content field (string-body); extractheadings requires a string-body field"
      )
      result(0).outputSchema shouldBe schema
    }

    "extractheadings — missing indexField/levelField config defaults to 'headingIndex'/'headingLevel'" in {
      val schema = Vector(field("content", "string-body"))
      val steps  = Vector(step("extractheadings", """{"field":"content"}"""))
      val result = analyze(steps, schema)

      result(0).validationError shouldBe None
      result(0).outputSchema.map(_.name) should contain allOf ("headingIndex", "headingLevel")
    }

    "extractheadings — indexField/levelField collision with existing fields replaces them (last write wins)" in {
      val schema = Vector(field("content", "string-body"), field("headingIndex", "string"), field("headingLevel", "string"))
      val steps  = Vector(step("extractheadings", """{"field":"content","indexField":"headingIndex","levelField":"headingLevel"}"""))
      val result = analyze(steps, schema)

      result(0).validationError shouldBe None
      result(0).outputSchema shouldBe Vector(
        field("content", "string-body"),
        field("headingIndex", "integer"),
        field("headingLevel", "integer")
      )
    }

    "extractheadings — malformed config produces validationError and identity outputSchema" in {
      val steps  = Vector(step("extractheadings", "NOT_JSON"))
      val result = analyze(steps, baseSchema)

      result(0).validationError should not be empty
      result(0).outputSchema shouldBe baseSchema
    }


    "chunkbytokencount — valid string-body field appends indexField and tokenCountField as integer" in {
      val schema = Vector(field("content", "string-body"))
      val steps  = Vector(step("chunkbytokencount", """{"field":"content","indexField":"chunkIndex","tokenCountField":"tokenCount"}"""))
      val result = analyze(steps, schema)

      result(0).validationError shouldBe None
      result(0).outputSchema shouldBe Vector(
        field("content", "string-body"),
        field("chunkIndex", "integer"),
        field("tokenCount", "integer")
      )
    }

    "chunkbytokencount — unknown field is flagged at analyze time" in {
      val steps  = Vector(step("chunkbytokencount", """{"field":"missing"}"""))
      val result = analyze(steps, baseSchema)

      result(0).validationError shouldBe Some("Unknown field 'missing'")
      result(0).outputSchema shouldBe baseSchema
    }

    "chunkbytokencount — non-string-body field is flagged at analyze time" in {
      val steps  = Vector(step("chunkbytokencount", """{"field":"price"}"""))
      val schema = Vector(field("price", "integer"))
      val result = analyze(steps, schema)

      result(0).validationError shouldBe Some(
        "Field 'price' is not a content field (string-body); chunkbytokencount requires a string-body field"
      )
      result(0).outputSchema shouldBe schema
    }

    "chunkbytokencount — missing indexField/tokenCountField config defaults to 'chunkIndex'/'tokenCount'" in {
      val schema = Vector(field("content", "string-body"))
      val steps  = Vector(step("chunkbytokencount", """{"field":"content"}"""))
      val result = analyze(steps, schema)

      result(0).validationError shouldBe None
      result(0).outputSchema.map(_.name) should contain allOf ("chunkIndex", "tokenCount")
    }

    "chunkbytokencount — indexField/tokenCountField collision with existing fields replaces them (last write wins)" in {
      val schema = Vector(field("content", "string-body"), field("chunkIndex", "string"), field("tokenCount", "string"))
      val steps  = Vector(step("chunkbytokencount", """{"field":"content","indexField":"chunkIndex","tokenCountField":"tokenCount"}"""))
      val result = analyze(steps, schema)

      result(0).validationError shouldBe None
      result(0).outputSchema shouldBe Vector(
        field("content", "string-body"),
        field("chunkIndex", "integer"),
        field("tokenCount", "integer")
      )
    }

    "chunkbytokencount — malformed config produces validationError and identity outputSchema" in {
      val steps  = Vector(step("chunkbytokencount", "NOT_JSON"))
      val result = analyze(steps, baseSchema)

      result(0).validationError should not be empty
      result(0).outputSchema shouldBe baseSchema
    }
  }
}
