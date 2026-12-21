package com.helio.domain.engine

import com.helio.domain.model.CsvSourceConfig
import com.helio.testsupport.InferenceResults._
import com.helio.domain.model.{CsvSource, UserId}
import com.helio.domain.engine.InProcessPipelineEngine
import com.helio.services.sources.CsvLimits
import com.helio.domain.steps._
import com.helio.domain.model.{DataFieldType, DataSourceId}
import com.helio.api.protocols.pipelines.PipelineStepConfigCodec
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import com.helio.testkit.TempDirectorySupport
import spray.json._

import java.nio.charset.StandardCharsets
import java.time.Instant
import scala.concurrent.duration.DurationInt
import scala.concurrent.Await

/** Per-op engine behaviour: text ops, then loadRows over CSV sources (split out of InProcessPipelineEngineSpec). */
class InProcessPipelineEngineTextCsvSpec extends AnyWordSpec with Matchers with HelioRouteTest with TempDirectorySupport with InProcessPipelineEngineSpecSupport {

  "InProcessPipelineEngine" should {

    // ── splittext op (HEL-219) ─────────────────────────────────────────────────

    "splittext: paragraph mode emits one row per segment via the full engine round trip" in {
      val rows = Seq(Map[String, Any]("content" -> "Para one.\n\nPara two."))
      val cfg  = """{ "field": "content", "mode": "paragraph" }"""
      val step = makeStep("splittext", cfg)
      val result = run(rows, step)
      result should have size 2
      result.map(_("content")) shouldBe Seq("Para one.", "Para two.")
      result.map(_("segmentIndex")) shouldBe Seq(0, 1)
    }

    "splittext: heading mode round trip via config decode/engine execution" in {
      val rows = Seq(Map[String, Any]("content" -> "## A\nx\n## B\ny", "filename" -> "doc.md"))
      val cfg  = """{ "field": "content", "mode": "heading", "headingLevel": 2 }"""
      val step = makeStep("splittext", cfg)
      val result = run(rows, step)
      result should have size 2
      result.foreach(_("filename") shouldBe "doc.md")
      result.map(_("content")) shouldBe Seq("## A\nx", "## B\ny")
    }

    "splittext: null field value drops the row (engine round trip)" in {
      val rows = Seq(Map[String, Any]("content" -> null))
      val cfg  = """{ "field": "content", "mode": "paragraph" }"""
      val step = makeStep("splittext", cfg)
      run(rows, step) shouldBe empty
    }

    // ── extractheadings op (HEL-220) ────────────────────────────────────────────

    "extractheadings: mixed-level headings emit one row per heading via the full engine round trip" in {
      val rows = Seq(Map[String, Any]("content" -> "# Title\ntext\n## Section\nmore text"))
      val cfg  = """{ "field": "content" }"""
      val step = makeStep("extractheadings", cfg)
      val result = run(rows, step)
      result should have size 2
      result.map(_("content")) shouldBe Seq("Title", "Section")
      result.map(_("headingIndex")) shouldBe Seq(0, 1)
      result.map(_("headingLevel")) shouldBe Seq(1, 2)
    }

    "extractheadings: passes through other row fields unchanged" in {
      val rows = Seq(Map[String, Any]("content" -> "# Title", "filename" -> "doc.md"))
      val cfg  = """{ "field": "content" }"""
      val step = makeStep("extractheadings", cfg)
      val result = run(rows, step)
      result should have size 1
      result.foreach(_("filename") shouldBe "doc.md")
    }

    "extractheadings: null field value drops the row (engine round trip)" in {
      val rows = Seq(Map[String, Any]("content" -> null))
      val cfg  = """{ "field": "content" }"""
      val step = makeStep("extractheadings", cfg)
      run(rows, step) shouldBe empty
    }

    "extractheadings: no heading lines drops the row (engine round trip)" in {
      val rows = Seq(Map[String, Any]("content" -> "no headings here"))
      val cfg  = """{ "field": "content" }"""
      val step = makeStep("extractheadings", cfg)
      run(rows, step) shouldBe empty
    }

    // ── chunkbytokencount op (HEL-221) ──────────────────────────────────────────

    "chunkbytokencount: long content emits multiple chunk rows via the full engine round trip" in {
      val content = "one two three four five six seven eight nine ten"
      val rows    = Seq(Map[String, Any]("content" -> content))
      val cfg     = """{ "field": "content", "targetTokenCount": 3 }"""
      val step    = makeStep("chunkbytokencount", cfg)
      val result  = run(rows, step)

      result.size should be > 1
      result.map(_("chunkIndex")) shouldBe result.indices.toSeq
      result.foreach(_("tokenCount") shouldBe a[java.lang.Integer])
    }

    "chunkbytokencount: passes through other row fields unchanged" in {
      val rows = Seq(Map[String, Any]("content" -> "one two three", "filename" -> "doc.txt"))
      val cfg  = """{ "field": "content", "targetTokenCount": 500 }"""
      val step = makeStep("chunkbytokencount", cfg)
      val result = run(rows, step)
      result should have size 1
      result.foreach(_("filename") shouldBe "doc.txt")
    }

    "chunkbytokencount: null field value drops the row (engine round trip)" in {
      val rows = Seq(Map[String, Any]("content" -> null))
      val cfg  = """{ "field": "content" }"""
      val step = makeStep("chunkbytokencount", cfg)
      run(rows, step) shouldBe empty
    }

    "chunkbytokencount: empty-string field value drops the row (engine round trip)" in {
      val rows = Seq(Map[String, Any]("content" -> ""))
      val cfg  = """{ "field": "content" }"""
      val step = makeStep("chunkbytokencount", cfg)
      run(rows, step) shouldBe empty
    }

    "chunkbytokencount: cl100k_base encoding round trips via the full engine" in {
      val rows = Seq(Map[String, Any]("content" -> "one two three four five six"))
      val cfg  = """{ "field": "content", "targetTokenCount": 2, "encoding": "cl100k_base" }"""
      val step = makeStep("chunkbytokencount", cfg)
      val result = run(rows, step)
      result.size should be > 1
    }

    "unknown op fails at the codec boundary (compile-time exhaustive in the engine)" in {
      // Pre-CS2c-3a the engine rejected unknown ops at runtime via a string
      // `match`. After CS2c-3a the sealed-trait dispatch is exhaustive, so
      // unknown ops can't reach the engine — they're rejected at decode time.
      val ex = intercept[Exception](PipelineStepConfigCodec.decode("bogus", "{}").get)
      ex.getMessage should include ("Unknown step op: 'bogus'")
    }

    // Regression: HEL-237 — CSV configs are persisted under the "path" key by
    // DataSourceRoutes; the engine previously read "filePath", causing every
    // CSV pipeline run to fail with `key not found: filePath` (HTTP 422).
    "loadRows: CSV source reads filePath from the canonical 'path' config key" in {
      val tmp = newTempFile("helio-csv-regression-", ".csv").toFile
      val writer = new java.io.PrintWriter(tmp)
      try {
        writer.println("name,age")
        writer.println("alice,30")
        writer.println("bob,25")
      } finally writer.close()

      val ds = CsvSource(
        id        = DataSourceId("ds-csv-1"),
        name      = "csv-src",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now(),
        config    = CsvSourceConfig(tmp.getAbsolutePath)
      )
      val rows = Await.result(engine.loadRows(ds, null), 5.seconds)
      rows should have size 2
      rows.head("name") shouldBe "alice"
      rows.head("age")  shouldBe "30"
    }

    "loadRows: a stored CSV over the row cap fails with the limits message instead of materializing" in {
      val tmp = newTempFile("helio-csv-over-cap-", ".csv").toFile
      java.nio.file.Files.write(tmp.toPath, ("a\n" + "1\n" * (CsvLimits.maxRows.toInt + 1)).getBytes(StandardCharsets.UTF_8))
      val ds = CsvSource(
        id        = DataSourceId("ds-csv-over-cap"),
        name      = "tall-csv",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now(),
        config    = CsvSourceConfig(tmp.getAbsolutePath)
      )
      val ex = intercept[IllegalArgumentException](Await.result(engine.loadRows(ds, null), 10.seconds))
      ex.getMessage should include ("tall-csv")
      ex.getMessage should include (CsvLimits.maxRows.toString)
    }

    "loadRows: a stored CSV exactly at the row cap still loads" in {
      val tmp = newTempFile("helio-csv-at-cap-", ".csv").toFile
      java.nio.file.Files.write(tmp.toPath, ("a\n" + "1\n" * CsvLimits.maxRows.toInt).getBytes(StandardCharsets.UTF_8))
      val ds = CsvSource(
        id        = DataSourceId("ds-csv-at-cap"),
        name      = "at-cap-csv",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now(),
        config    = CsvSourceConfig(tmp.getAbsolutePath)
      )
      Await.result(engine.loadRows(ds, null), 10.seconds) should have size CsvLimits.maxRows.toInt
    }

    // Legacy 'filePath' tolerance lives at the row→domain boundary in
    // `DataSourceRepository` / `DataSourceConfigCodec`; once the typed
    // `CsvSourceConfig` is in the domain layer, the engine itself never sees
    // a JSON blob and the only path field that exists is `CsvSourceConfig.path`.
    // This is asserted by `DataSourceConfigCodec.decodeCsv` round-trip tests.

    "loadRows: CSV source with no path config raises a diagnostic error (no 'key not found')" in {
      val ds = CsvSource(
        id        = DataSourceId("ds-csv-bad"),
        name      = "broken-csv",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now(),
        config    = CsvSourceConfig("")
      )
      val ex = intercept[IllegalArgumentException](
        Await.result(engine.loadRows(ds, null), 5.seconds)
      )
      ex.getMessage                 should include ("broken-csv")
      ex.getMessage                 should include ("path")
      // Critically, it must NOT bubble up the raw Map lookup message.
      ex.getMessage                 should not include "key not found"
    }

    // HEL-893 tasks.md 6.1 — the central runtime-type proof this ticket demands: MEASURE the
    // runtime type of a materialized cell, in the SAME test that checks the declared schema, so
    // the invariant is what fails if either side drifts. A numeric-looking column ("count") is
    // used deliberately -- it's the shape that used to declare `integer` while materializing
    // `String`.
    "loadRows: a numeric-looking CSV column materializes as String, matching its declared schema (HEL-893)" in {
      val tmp = newTempFile("helio-csv-runtime-type-", ".csv").toFile
      val writer = new java.io.PrintWriter(tmp)
      try {
        writer.println("id,count")
        writer.println("1,10")
        writer.println("2,20")
      } finally writer.close()

      val csvContent = new String(java.nio.file.Files.readAllBytes(tmp.toPath), StandardCharsets.UTF_8)
      val declaredSchema = SchemaInferenceEngine.fromCsv(csvContent)

      val ds = CsvSource(
        id        = DataSourceId("ds-csv-runtime"),
        name      = "csv-runtime-src",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now(),
        config    = CsvSourceConfig(tmp.getAbsolutePath)
      )
      val rows = Await.result(engine.loadRows(ds, null), 5.seconds)
      rows should have size 2

      // Runtime measurement: every materialized "count" cell is a Scala String.
      rows.foreach { row =>
        row("count") shouldBe a[String]
        row("id")    shouldBe a[String]
      }

      // Declared measurement, in the SAME test: the inferred schema says "string" for both
      // columns -- if either side ever drifts (e.g. a future change re-adds numeric inference,
      // or the loader starts casting), this test breaks.
      declaredSchema.fields.find(_.name == "count").get.dataType shouldBe DataFieldType.StringType
      declaredSchema.fields.find(_.name == "id").get.dataType    shouldBe DataFieldType.StringType
    }

    // HEL-893 tasks.md 6.2 — the same runtime-type proof, for a static source: materialize its
    // rows and assert the runtime class of each cell matches its declared/registered type.
    "loadRows: a static source's numeric column materializes as Double, matching its registered `float` schema (HEL-893)" in {
      val payload = JsObject(
        "columns" -> JsArray(JsObject("name" -> JsString("count"), "type" -> JsString("integer"))),
        "rows"    -> JsArray(JsArray(JsNumber(10)), JsArray(JsNumber(20)))
      )
      val registeredType = PipelineRowJson.staticColumnRuntimeType(
        "integer",
        Vector(JsNumber(10), JsNumber(20))
      )
      registeredType shouldBe "float"

      val rows = PipelineRowJson.parseStaticRows(payload.compactPrint)
      rows should have size 2
      // Runtime measurement: every materialized "count" cell is a Scala Double, matching the
      // `float` type `staticColumnRuntimeType` registers for the same cells above.
      rows.foreach(row => row("count") shouldBe a[java.lang.Double])
    }

    // HEL-893 tasks.md 6.3 — pins the RETAINED JSON/REST/SQL divergence (design D5): an
    // `integer`-inferred JSON column still materializes as Double, so a future silent alignment
    // (making JSON match CSV/static's honesty) fails this test rather than passing unnoticed.
    "PipelineRowJson.jsValueToAny: a JSON integer-shaped number materializes as Double, not Int (retained divergence, HEL-893 D5)" in {
      val inferred = SchemaInferenceEngine.fromJson(JsArray(JsObject("n" -> JsNumber(7))))
      inferred.fields.head.dataType shouldBe DataFieldType.IntegerType // declared: integer

      val materialized = PipelineRowJson.jsValueToAny(JsNumber(7))
      materialized shouldBe a[java.lang.Double] // runtime: Double, not Int -- the divergence
    }

    // HEL-893 tasks.md 6.5 — the "by construction" no-runtime-value-move argument, demonstrated
    // rather than asserted: an `=` filter over string-valued CSV rows (the fact_issues shape,
    // `is_epic = "0"`/`"1"`) matches identically whether the column is declared `string` (after
    // this change) or would have been declared `integer` (before it) -- because FilterStep never
    // reads the declared type, only the materialized String value, which this change never
    // touches.
    "FilterStep: an `=` condition over string-valued CSV-shaped rows matches identically regardless of the column's declared type (HEL-893 6.5)" in {
      val rows = Seq(
        Map("is_epic" -> "0", "id" -> "1"),
        Map("is_epic" -> "1", "id" -> "2"),
        Map("is_epic" -> "0", "id" -> "3")
      )
      val cfg = FilterConfig(
        combinator = "AND",
        conditions = Vector(FilterCondition("is_epic", "=", Some("0")))
      )
      val matched = FilterStep.apply(rows, cfg)
      matched.map(_("id")) shouldBe Seq("1", "3")
    }

    // HEL-893 tasks.md 6.6 — check whether a pipeline Output rooted on a CSV source still
    // re-infers all-string in a way that CONTRADICTS its source-level schema. Under this change
    // both sides say "string" by construction (D1), so this proves agreement rather than
    // asserting it: infer a schema over the SAME rows the engine would load for a downstream
    // Output, and compare it to the source-level `fromCsv` schema.
    "loadRows + downstream Output re-inference: a CSV source's Output-level schema agrees with its source-level schema after HEL-893 (was a contradiction before)" in {
      val tmp = newTempFile("helio-csv-output-agreement-", ".csv").toFile
      val writer = new java.io.PrintWriter(tmp)
      try {
        writer.println("id,is_epic")
        writer.println("1,0")
        writer.println("2,1")
      } finally writer.close()

      val csvContent    = new String(java.nio.file.Files.readAllBytes(tmp.toPath), StandardCharsets.UTF_8)
      val sourceSchema  = SchemaInferenceEngine.fromCsv(csvContent)

      val ds = CsvSource(
        id        = DataSourceId("ds-csv-output-agree"),
        name      = "csv-output-agree-src",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now(),
        config    = CsvSourceConfig(tmp.getAbsolutePath)
      )
      val rows = Await.result(engine.loadRows(ds, null), 5.seconds)
      // Mirrors an Output re-inferring its own schema from the materialized rows it produced
      // (`inferShallowFromJsObjects`, the pipeline-output-row inference path), via the same
      // rowToJsMap projection the run service uses to publish Output rows.
      val outputSchema = SchemaInferenceEngine.inferShallowFromJsObjects(
        rows.map(r => JsObject(PipelineRowJson.rowToJsMap(r))).toVector
      )

      val sourceByName = sourceSchema.fields.map(f => f.name -> f.dataType).toMap
      val outputByName = outputSchema.map(f => f.name -> f.dataType).toMap
      // Both "id" and "is_epic" agree as StringType on both sides -- no contradiction survives,
      // matching ticket.md's "Out of scope... if so, say so and file nothing" expectation.
      sourceByName("id")       shouldBe DataFieldType.StringType
      outputByName("id")       shouldBe DataFieldType.StringType
      sourceByName("is_epic")  shouldBe DataFieldType.StringType
      outputByName("is_epic")  shouldBe DataFieldType.StringType
    }
  }
}
