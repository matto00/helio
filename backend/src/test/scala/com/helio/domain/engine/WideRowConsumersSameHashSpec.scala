package com.helio.domain.engine

import com.helio.domain.history.OutputSummaryReducer
import com.helio.domain.insights.{InsightContextBuilder, InsightHead, InsightInputs, InsightLimits}
import com.helio.domain.steps.{PivotConfig, PivotStep}
import com.helio.services.sources.SampleRowJson
import com.helio.testsupport.{RequestCpu, SameHashNames}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.time.Instant
import scala.collection.immutable.HashMap

/** HEL-2234 probes P1, P2, P3, P5, P6, P7: each consumer of a wide pipeline row costs less process CPU, at 16,000 column names (or cell texts) that share one hash code,
 *  than building one immutable `HashMap` of the same names in the same run (HEL-2248's measure, never a fixed number of milliseconds). Every probe has an ordinary-names control
 *  measured against the same baseline, so a red probe is the consumer's fault and not the harness's. P4 (`RowColumnOrder`) is in `RowColumnOrderSameHashSpec`. */
class WideRowConsumersSameHashSpec extends AnyWordSpec with Matchers {

  private val Allowance = 0.25
  private val same      = SameHashNames.sameHash(RequestCpu.Probe)
  private val plain     = SameHashNames.plain(RequestCpu.Probe)
  private val colNames  = same.map(n => s"v_$n")

  private def crowdedRow(names: Seq[String]): Map[String, Any] = HashMap.from(names.iterator.map(n => n -> (1.5: Any)))

  /** The long rows a pivot over `values` (empty index, column `k`, values `v`) turns into one 16,000-column row. */
  private def longRows(values: Seq[String]): Seq[Map[String, Any]] = values.map(k => Map[String, Any]("k" -> k, "v" -> 1L))

  private val config = PivotConfig(Vector.empty, "k", "v", "sum")

  "PivotStep (P1)" should {
    "build one row of 16,000 same-hash value columns in a fraction of a hashed map of those names" in {
      val rows = longRows(same)
      PivotStep(longRows(same.take(2000)), config) // warm-up on the crowded branch itself, at 2,000 names
      RequestCpu.belowHashedMap("P1 pivot row build, 16,000 same-hash value columns", colNames, Allowance) {
        val out = PivotStep(rows, config)
        out should have size 1
        out.head should have size RequestCpu.Probe
      }
    }
    "control: the same pivot over 16,000 ordinary values stays far below the same baseline" in {
      val rows = longRows(plain)
      RequestCpu.belowHashedMap("P1 control, pivot over 16,000 ordinary values", colNames)(PivotStep(rows, config).head.size shouldBe RequestCpu.Probe)
    }
  }

  "JsonTextLength.ofRow (P2)" should {
    "measure a 16,000-column same-hash row in a fraction of a hashed map of its names" in {
      val row = crowdedRow(colNames)
      JsonTextLength.ofRow(crowdedRow(same.take(2000)))
      RequestCpu.belowHashedMap("P2 ofRow, 16,000 same-hash columns", colNames, Allowance)(JsonTextLength.ofRow(row) should be > 0L)
    }
    "control: an ordinary row" in {
      val row = crowdedRow(plain)
      RequestCpu.belowHashedMap("P2 control, 16,000 ordinary columns", colNames)(JsonTextLength.ofRow(row) should be > 0L)
    }
  }

  "PipelineRowJson.rowToJsMap (P3)" should {
    "convert a 16,000-column same-hash row in a fraction of a hashed map of its names" in {
      val row = crowdedRow(colNames)
      PipelineRowJson.rowToJsMap(crowdedRow(same.take(2000)))
      RequestCpu.belowHashedMap("P3 rowToJsMap, 16,000 same-hash columns", colNames, Allowance)(PipelineRowJson.rowToJsMap(row) should have size RequestCpu.Probe)
    }
    "control: an ordinary row" in {
      val row = crowdedRow(plain)
      RequestCpu.belowHashedMap("P3 control, 16,000 ordinary columns", colNames)(PipelineRowJson.rowToJsMap(row) should have size RequestCpu.Probe)
    }
  }

  private def summaryRows(texts: Seq[String]): Vector[JsObject] = texts.map(t => JsObject("g" -> JsString(t), "y" -> JsNumber(1))).toVector

  "OutputSummaryReducer.groupAndAggregate (P5)" should {
    "group 16,000 rows whose cell texts share one hash code in a fraction of a hashed map of those texts" in {
      val rows = summaryRows(same)
      OutputSummaryReducer.groupAndAggregate(summaryRows(same.take(2000)), "g", "sum", "y")
      RequestCpu.belowHashedMap("P5 groupAndAggregate, 16,000 same-hash cell texts", same, Allowance)(OutputSummaryReducer.groupAndAggregate(rows, "g", "sum", "y")._1 should have size RequestCpu.Probe)
    }
    "control: ordinary cell texts" in {
      val rows = summaryRows(plain)
      RequestCpu.belowHashedMap("P5 control, 16,000 ordinary cell texts", same)(OutputSummaryReducer.groupAndAggregate(rows, "g", "sum", "y")._1 should have size RequestCpu.Probe)
    }
  }

  private def insightPack(names: Seq[String]): Unit = {
    val row    = RequestCpu.jsonObject(names.map(n => n -> (JsNumber(1): JsValue)))
    val inputs = InsightInputs(Some(InsightHead("o1", Instant.parse("2026-11-14T10:00:00Z"), Vector.empty, Vector(row))), Vector.empty, Vector.empty)
    InsightContextBuilder.pack(inputs, 1, InsightLimits()).citations.size should be > names.size
  }

  "InsightContextBuilder.pack (P6)" should {
    "build a head row of 16,000 same-hash columns in a fraction of a hashed map of those names" in {
      insightPack(same.take(2000))
      RequestCpu.belowHashedMap("P6 insight head row, 16,000 same-hash columns", same, Allowance)(insightPack(same))
    }
    "control: ordinary column names" in {
      RequestCpu.belowHashedMap("P6 control, 16,000 ordinary columns", same)(insightPack(plain))
    }
  }

  "SampleRowJson.encode (P7)" should {
    "encode a 16,000-column same-hash row in a fraction of a hashed map of its names" in {
      val row = crowdedRow(colNames)
      SampleRowJson.encode(crowdedRow(same.take(2000)))
      RequestCpu.belowHashedMap("P7 SampleRowJson.encode, 16,000 same-hash columns", colNames, Allowance)(SampleRowJson.encode(row).fields should have size RequestCpu.Probe)
    }
    "control: an ordinary row" in {
      val row = crowdedRow(plain)
      RequestCpu.belowHashedMap("P7 control, 16,000 ordinary columns", colNames)(SampleRowJson.encode(row).fields should have size RequestCpu.Probe)
    }
  }
}
