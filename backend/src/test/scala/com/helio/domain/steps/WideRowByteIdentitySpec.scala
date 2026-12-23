package com.helio.domain.steps

import com.helio.domain.engine.PipelineRowJson.Row
import com.helio.domain.engine.{ColumnPositions, JsonTextLength, LinkedNameMap, PipelineRowJson}
import com.helio.domain.history.OutputSummaryReducer
import com.helio.domain.history.JsSemantics.jsString
import com.helio.domain.insights.{InsightContextBuilder, InsightHead, InsightInputs, InsightLimits}
import com.helio.services.pipelines.RowColumnOrder
import com.helio.services.sources.SampleRowJson
import com.helio.testsupport.SameHashNames
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.time.Instant
import scala.collection.immutable.{HashMap, VectorMap}

/** HEL-2234 task 3.2 (design D9): on ORDINARY data every changed path prints the same text, field order and row order included, as the code it replaced, which is copied here
 *  verbatim as `old...`. Each comparison is on the printed text or the field sequence, never on Map equality (which ignores order), so a changed order fails it. */
class WideRowByteIdentitySpec extends AnyWordSpec with Matchers {

  private def cell(i: Int): Any = i % 7 match {
    case 0 => i
    case 1 => i.toLong * 3
    case 2 => i * 0.25
    case 3 => s"text \"$i\"\n"
    case 4 => null
    case 5 => i % 2 == 0
    case _ => Map[String, Any]("inner" + i -> i, "z" -> "x", "a" -> null, "m" -> 1.5, "q" -> 2L, "b" -> "y")
  }

  private def rowOf(n: Int): Row = (1 to n).map(i => s"col$i" -> cell(i)).toMap

  private val widths = Seq(1, 4, 5, 40)

  "an ordinary row" should {
    "print the same text through rowToJsMap, SampleRowJson.encode and ofRow as the code they replaced" in {
      widths.foreach { n =>
        val row = rowOf(n)
        val old = JsObject(row.map { case (k, v) => k -> PipelineRowJson.anyToJsValue(v) })
        JsObject(PipelineRowJson.rowToJsMap(row)).compactPrint shouldBe old.compactPrint
        JsonTextLength.ofRow(row) shouldBe old.compactPrint.length
      }
      val sample = Map[String, Any]("i" -> 1, "l" -> 2L, "s" -> "t", "d" -> 0.5, "n" -> null, "b" -> true, "z" -> -0.0, "k" -> Double.NaN)
      SampleRowJson.encode(sample).compactPrint shouldBe JsObject(sample.map { case (k, v) => k -> SampleRowJson.encodeValue(v) }).compactPrint
    }
    "be ordered by RowColumnOrder exactly as the VectorMap it replaced" in {
      widths.foreach { n =>
        val row    = JsObject(rowOf(n).map { case (k, v) => k -> PipelineRowJson.anyToJsValue(v) })
        val schema = (1 to n by 2).map(i => s"col$i").toVector
        val old    = JsObject(VectorMap[String, JsValue](new ColumnPositions(schema).order(row.fields): _*))
        RowColumnOrder.orderRow(schema, row).compactPrint shouldBe old.compactPrint
        RowColumnOrder.order(schema, Vector(row, row))._1.map(_.compactPrint) shouldBe Vector(old.compactPrint, old.compactPrint)
      }
    }
    "keep its fields in the order the previous insight pack printed them" in {
      widths.foreach { n =>
        val row    = JsObject(rowOf(n).collect { case (k, v) if !v.isInstanceOf[Map[_, _]] => k -> PipelineRowJson.anyToJsValue(v) })
        val inputs = InsightInputs(Some(InsightHead("o1", Instant.parse("2026-11-14T10:00:00Z"), row.fields.keys.toVector, Vector(row))), Vector.empty, Vector.empty)
        val data   = InsightContextBuilder.pack(inputs, 1, InsightLimits()).json.fields("head").asJsObject.fields("rows").asInstanceOf[JsArray].elements.head.asJsObject.fields("data").asJsObject
        // At widths 1 and 4 the previous map is a Map1..Map4, which keeps insertion order, so this comparison cannot see a reorder there; widths 5 and 40 are the ones that can.
        // The previous code ended in `.toMap`: a HashMap (or Map1..4) of the pairs, so the pack printed them in that map's order.
        data.fields.toSeq shouldBe data.fields.toSeq.toMap.toSeq
      }
    }
  }

  private val oldGroupAndAggregate: (Vector[JsObject], String, String, String) => (Vector[String], Vector[Double]) = { (rows, groupBy, agg, yField) =>
    val groups     = rows.groupBy(r => jsString(r.fields.get(groupBy)))
    val categories = groups.keys.toVector.sorted
    (categories, categories.map(k => OutputSummaryReducer.computeAggregate(groups(k), yField, agg).getOrElse(0.0)))
  }

  "an ordinary summary" should {
    "group exactly as groupBy did: category order, and rows in input order within a group (a float sum is order-sensitive)" in {
      // 0.1 + 0.2 + 0.3 is 0.6000000000000001 in this row order and 0.6 reversed, so a changed in-group order shows in the number.
      (0.1 + 0.2 + 0.3) should not be (0.3 + 0.2 + 0.1)
      val ys   = Seq(0.1, 0.2, 0.3)
      val rows = (ys.map("a" -> _) ++ Seq("b" -> 1.5, "Z" -> 2.0, "é" -> 3.0, "" -> 4.0) ++ Seq("a" -> 0.0)).map { case (g, y) => JsObject("g" -> JsString(g), "y" -> JsNumber(y)) }.toVector
      Seq("sum", "avg", "min", "max", "count").foreach { agg =>
        OutputSummaryReducer.groupAndAggregate(rows, "g", agg, "y") shouldBe oldGroupAndAggregate(rows, "g", agg, "y")
      }
      OutputSummaryReducer.groupAndAggregate(rows, "g", "sum", "y")._2 should contain(0.1 + 0.2 + 0.3 + 0.0)
    }
  }

  private def oldPivot(rows: Seq[Row], cfg: PivotConfig): Seq[Row] = {
    val grouped = ValueGroups(rows)(row => cfg.index.map(name => row.getOrElse(name, null)))
    grouped.inGroupByOrder.map { group =>
      val indexMap: Row = cfg.index.zip(group.key.asInstanceOf[Seq[Any]]).toMap
      val byPivot       = ValueGroups(group.rows.filter(_.getOrElse(cfg.column, null) != null))(_.getOrElse(cfg.column, null)).inGroupByOrder
      val valueColumns: Row = if (byPivot.isEmpty) Map.empty else HashMap.from(byPivot.map { g =>
        s"${cfg.values}_${g.key}" -> (g.rows.flatMap(r => PipelineRowJson.toDouble(r.getOrElse(cfg.values, null))).sum: Any)
      })
      indexMap ++ valueColumns
    }.toSeq
  }

  private def longRows(pivotValues: Seq[String], regions: Seq[String]): Seq[Row] =
    for (r <- regions; (p, i) <- pivotValues.zipWithIndex; rep <- 1 to 2) yield Map[String, Any]("region" -> r, "k" -> p, "v" -> (i + rep).toDouble)

  "an ordinary pivot" should {
    "build the same rows, field order included, as the code it replaced (empty index: the value-column map's own order shows)" in {
      widths.foreach { n =>
        val values = (1 to n).map(i => s"p$i")
        Seq(Vector.empty[String], Vector("region")).foreach { index =>
          val cfg  = PivotConfig(index, "k", "v", "sum")
          val rows = longRows(values, Seq("east", "west", "north"))
          val got  = PivotStep(rows, cfg)
          val want = oldPivot(rows, cfg)
          got.map(_.toSeq) shouldBe want.map(_.toSeq)
          got.map(r => JsObject(PipelineRowJson.rowToJsMap(r)).compactPrint) shouldBe want.map(r => JsObject(PipelineRowJson.rowToJsMap(r)).compactPrint)
        }
      }
      (PivotStep(longRows((1 to 40).map(i => s"p$i"), Seq("a")), PivotConfig(Vector.empty, "k", "v", "sum")).head.keys.toSeq) should not be (1 to 40).map(i => s"v_p$i")
    }
  }

  "a pivot with crowded same-hash names" should {
    "build a row equal to the one the previous code builds, a value column winning over an index field of its name" in {
      val same   = SameHashNames.sameHash(30)
      val clash  = s"v_${same.head}" // an index field with the name of the first value column
      val rows   = same.zipWithIndex.map { case (p, i) => Map[String, Any](clash -> "idx", "k" -> p, "v" -> (i + 1).toDouble) }
      val cfg    = PivotConfig(Vector(clash), "k", "v", "sum")
      val got    = PivotStep(rows, cfg)
      val want   = oldPivot(rows, cfg)
      got should have size 1
      got.head shouldBe a[LinkedNameMap[_, _]]
      got shouldBe want
      got.head(clash) shouldBe 1.0
      got.head should have size 30
      got.head.keySet shouldBe same.map(p => s"v_$p").toSet
    }
  }
}
