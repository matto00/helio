package com.helio.domain.steps

import com.helio.domain.engine.{InProcessPipelineEngine, StepExecutionException}
import com.helio.domain.model.{PipelineId, PipelineStepId}
import com.helio.domain.steps.ConvertFormatTestSupport.cfg
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.testsupport.CsvLoadSupport
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.nio.file.Paths
import java.time.Instant
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext}

/** Failure reasons, row shape and the engine surface of the `convertformat` op (split out of ConvertFormatStepSpec). */
class ConvertFormatStepFailureSpec extends AnyWordSpec with Matchers with CsvLoadSupport {

  // ── D3: named failure reasons, one test per code (task 4.2) ──────────────
  // Each arm's failability-by-mutation is recorded in files-modified.md (C6).

  "ConvertFormatStep.apply failure reasons" should {

    def failWith(code: String, rows: Seq[Map[String, Any]], c: ConvertFormatConfig): Unit = {
      val ex = intercept[IllegalArgumentException] { ConvertFormatStep.apply(rows, c) }
      ex.getMessage should include(s"convertformat $code")
    }

    "field-missing when the field is absent" in {
      failWith("field-missing", Seq(Map[String, Any]("other" -> "x")), cfg("content", "csv", "json"))
    }

    // HEL-1408 design D4: a CSV blank is null and is treated as the empty text a blank used to be,
    // so it flows the same path as before (json -> csv of a blank still fails json-malformed).
    "a CSV-loaded blank (null) is treated as empty text, not field-missing" in {
      val blankRows = loadCsv("content,id\n,1\n")
      (blankRows.head("content") == null) shouldBe true
      failWith("json-malformed", blankRows, cfg("content", "json", "csv"))
    }

    "field-not-string when the field holds a non-string value" in {
      failWith("field-not-string", Seq(Map[String, Any]("content" -> 42)), cfg("content", "csv", "json"))
    }

    "csv-malformed on an unterminated quoted field" in {
      // Single-column CSV so an unterminated quote does NOT also trip the ragged-row check --
      // this isolates the unterminated-quote check itself (a mutation removing ONLY that check
      // would otherwise still be masked by the ragged-row fallback and this test would stay
      // green, which is exactly the vacuous-pass C6 exists to catch).
      failWith("csv-malformed", Seq(Map[String, Any]("content" -> "a\n\"unterminated")), cfg("content", "csv", "json"))
    }

    "csv-malformed on a ragged row (column count mismatch)" in {
      failWith("csv-malformed", Seq(Map[String, Any]("content" -> "a,b\n1,2,3")), cfg("content", "csv", "json"))
    }

    "csv-malformed on a duplicate header name" in {
      failWith("csv-malformed", Seq(Map[String, Any]("content" -> "a,a\n1,2")), cfg("content", "csv", "json"))
    }

    "csv-malformed on an empty header name" in {
      failWith("csv-malformed", Seq(Map[String, Any]("content" -> "a,\n1,2")), cfg("content", "csv", "json"))
    }

    "json-malformed on unparseable JSON" in {
      failWith("json-malformed", Seq(Map[String, Any]("content" -> "not json")), cfg("content", "json", "csv"))
    }

    // HEL-1105 evaluation-3.md CR1: `ObjectMapper.readTree(String)` (the cycle-3 fix) parses only
    // the first JSON value and silently ignores trailing content -- spray-json's `JsonParser`
    // (`value ~ EOI`), which cycle-3 replaced, correctly rejected all of these as json-malformed.
    "json-malformed on trailing garbage after an otherwise-valid array" in {
      failWith("json-malformed", Seq(Map[String, Any]("content" -> """[{"a":"1"}] garbage""")), cfg("content", "json", "csv"))
    }

    "json-malformed on an extra trailing closing bracket" in {
      failWith("json-malformed", Seq(Map[String, Any]("content" -> "[] ]")), cfg("content", "json", "csv"))
    }

    "json-malformed on a trailing comment after an otherwise-valid array" in {
      failWith("json-malformed", Seq(Map[String, Any]("content" -> """[{"a":"1"}] // comment""")), cfg("content", "json", "csv"))
    }

    "json-malformed on an empty string" in {
      failWith("json-malformed", Seq(Map[String, Any]("content" -> "")), cfg("content", "json", "csv"))
    }

    "json-malformed on a whitespace-only string" in {
      failWith("json-malformed", Seq(Map[String, Any]("content" -> "   ")), cfg("content", "json", "csv"))
    }

    "json-not-array-of-objects when the top-level value is not an array" in {
      failWith("json-not-array-of-objects", Seq(Map[String, Any]("content" -> """{"a":"1"}""")), cfg("content", "json", "csv"))
    }

    "json-not-array-of-objects when an array element is not an object" in {
      failWith("json-not-array-of-objects", Seq(Map[String, Any]("content" -> """["not-an-object"]""")), cfg("content", "json", "csv"))
    }

    "json-nested-value when a cell holds an object" in {
      failWith("json-nested-value", Seq(Map[String, Any]("content" -> """[{"a":{"nested":true}}]""")), cfg("content", "json", "csv"))
    }

    "json-nested-value when a cell holds an array" in {
      failWith("json-nested-value", Seq(Map[String, Any]("content" -> """[{"a":[1,2]}]""")), cfg("content", "json", "csv"))
    }

    "json-non-string-value when a cell holds a number" in {
      failWith("json-non-string-value", Seq(Map[String, Any]("content" -> """[{"a":1}]""")), cfg("content", "json", "csv"))
    }

    "json-non-string-value when a cell holds a boolean" in {
      failWith("json-non-string-value", Seq(Map[String, Any]("content" -> """[{"a":true}]""")), cfg("content", "json", "csv"))
    }

    "json-non-string-value when a cell holds null" in {
      failWith("json-non-string-value", Seq(Map[String, Any]("content" -> """[{"a":null}]""")), cfg("content", "json", "csv"))
    }

    "json-inconsistent-keys when objects do not share the same key set" in {
      failWith("json-inconsistent-keys", Seq(Map[String, Any]("content" -> """[{"a":"1"},{"b":"2"}]""")), cfg("content", "json", "csv"))
    }

    "no rows are emitted on failure -- the whole run fails on the first bad row" in {
      val ex = intercept[IllegalArgumentException] {
        ConvertFormatStep.apply(Seq(Map[String, Any]("content" -> "not json")), cfg("content", "json", "csv"))
      }
      ex.getMessage should include("json-malformed")
    }
  }

  // ── Row-level shape (D2: 1:1, other fields passthrough) ──────────────────

  "ConvertFormatStep.apply row shape" should {

    "passes through other row fields unchanged and writes to outputField" in {
      val rows = Seq(Map[String, Any]("content" -> "a,b\n1,2", "filename" -> "doc.csv"))
      val result = ConvertFormatStep.apply(rows, cfg("content", "csv", "json", "contentJson"))
      result.head("filename") shouldBe "doc.csv"
      result.head("content") shouldBe "a,b\n1,2"
      result.head("contentJson") shouldBe """[{"a":"1","b":"2"}]"""
    }

    "outputField defaults to field, overwriting it in place" in {
      val rows = Seq(Map[String, Any]("content" -> "a,b\n1,2"))
      val result = ConvertFormatStep.apply(rows, cfg("content", "csv", "json"))
      result.head("content") shouldBe """[{"a":"1","b":"2"}]"""
    }

    "each input row yields exactly one output row (three in, three out)" in {
      val rows = (1 to 3).map(i => Map[String, Any]("content" -> s"a\n$i"))
      val result = ConvertFormatStep.apply(rows, cfg("content", "csv", "json"))
      result should have size 3
    }
  }

  // ── Task 4.3: engine surfaces the failure through StepExecutionException ─

  "the engine" should {
    "surface a convertformat failure through StepExecutionException carrying the named reason, not the opaque fallback" in {
      implicit val ec: ExecutionContext = ExecutionContext.global
      val engine = new InProcessPipelineEngine(new LocalFileSystem(Paths.get("/tmp")))(ec)
      val now    = Instant.now()
      val step = ConvertFormatStep(
        PipelineStepId("step-cf"), PipelineId("pipe-cf"), 0,
        cfg("content", "json", "csv"), now, now
      )
      val rows: Seq[Map[String, Any]] = Seq(Map("content" -> "not json"))

      val ex = intercept[StepExecutionException] {
        Await.result(engine.execute(rows, Seq(step), null), 5.seconds)
      }
      ex.reason should include("json-malformed")
      ex.reason should not include "step execution failed"
    }
  }
}
