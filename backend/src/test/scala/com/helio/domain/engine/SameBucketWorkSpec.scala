package com.helio.domain.engine

import com.helio.domain.history.OutputSummaryReducer
import com.helio.domain.insights.{InsightContextBuilder, InsightHead, InsightInputs, InsightLimits}
import com.helio.domain.model.OutputKind
import com.helio.domain.steps.{ConvertFormatConfig, ConvertFormatStep, JoinColumnNaming}
import com.helio.services.firstrun.ColumnClassifier
import com.helio.services.pipelines.RowColumnOrder
import com.helio.services.pipelines.draftpreview.DraftPreviewSchema
import com.helio.testsupport.{AllocationProbe, CountingJsObject, CpuTime, FieldCounter, SameHashNames}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.time.Instant
import scala.util.Try

/** HEL-2212 D5, D6, D8a, D8b: work that is done over column names that PASS the same-hash check (at most 2 per hash code) but whose hash codes all share one
 *  bucket of a Scala mutable hashed collection, or whose rows have no names in common. Counted in operations or bytes where that is possible; otherwise the CPU
 *  time of the thread is compared with the time of the same number of ordinary names (see [[CpuTime]]). Sizes are where today's code is at least 5 times too slow,
 *  and the whole red run is under a minute. */
class SameBucketWorkSpec extends AnyWordSpec with Matchers {

  import SameHashNames._

  private val bucket = sameBucket(32768)
  private val other  = plain(32768)

  "the same-bucket names themselves" should {
    "pass the same-hash check (guard: at most 2 per hash code)" in {
      bucket.groupBy(_.hashCode).values.map(_.size).max should be <= 2
      bucket.toSet should have size 32768
    }
  }

  "tooManySameHash" should {
    "take about the time of ordinary names for names whose hash codes share a bucket" in {
      CpuTime.aboutAsFastAs("tooManySameHash", floorMs = 60.0)(SourceReadLimits.tooManySameHash(other))(SourceReadLimits.tooManySameHash(bucket))
    }
  }

  "RowColumnOrder" should {
    "cost a row its own fields, not the schema's names, when ordering a page of narrow rows under a wide schema" in {
      val schema = plain(30000)
      val rows   = Vector.tabulate(100)(r => obj(Vector(schema(r), schema(r + 1), schema(r + 2), "extra")))
      RowColumnOrder.order(schema, rows.take(2))
      val (_, bytes) = AllocationProbe.onThisThread(RowColumnOrder.order(schema, rows))
      withClue(s"ordering a page of 100 rows of 4 fields under 30,000 names allocated $bytes bytes: ")(bytes should be < (16L * 1024L * 1024L))
    }

    "order one row under a schema of same-bucket names in about the time of ordinary names" in {
      val row = obj(bucket.take(5))
      CpuTime.aboutAsFastAs("orderRow")(RowColumnOrder.orderRow(other, obj(other.take(5))))(RowColumnOrder.orderRow(bucket, row))
    }

    "give the same order as before (guard)" in {
      val schema = Vector("b", "a", "c", "b")
      val row    = JsObject("z" -> JsNumber(1), "c" -> JsNumber(2), "a" -> JsNumber(3), "y" -> JsNumber(4))
      RowColumnOrder.orderRow(schema, row).fields.keys.toVector shouldBe Vector("a", "c", "y", "z")
      RowColumnOrder.columns(schema, Seq(row)) shouldBe Vector("a", "c", "y", "z")
      RowColumnOrder.columns(schema, Seq.empty) shouldBe Vector("b", "a", "c")
    }
  }

  "ColumnClassifier.classify" should {
    "take about the time of ordinary names for a header of same-bucket names (evaluation 1, request 1)" in {
      val rows = Vector(Vector.fill(1)("1"))
      CpuTime.aboutAsFastAs("ColumnClassifier.classify")(ColumnClassifier.classify(other, rows))(ColumnClassifier.classify(bucket, rows))
    }

    "keep the first of two equal header names and skip blank ones, in header order (guard)" in {
      ColumnClassifier.classify(Vector("b", "a", "b", " ", "c"), Vector(Vector("1", "2", "3", "4", "5"))).map(_.name) shouldBe Vector("b", "a", "c")
    }
  }

  "DraftPreviewSchema.of" should {
    "take about the time of ordinary names for rows of same-bucket names" in {
      def rows(names: Vector[String]): Seq[Map[String, Any]] = Seq.fill(2)(names.map(_ -> (1: Any)).toMap)
      CpuTime.aboutAsFastAs("DraftPreviewSchema.of")(DraftPreviewSchema.of(rows(other)))(DraftPreviewSchema.of(rows(bucket)))
    }
  }

  "JoinColumnNaming.resolveWithKey" should {
    "take about the time of ordinary names for right rows of same-bucket names" in {
      val left = Vector("id")
      CpuTime.aboutAsFastAs("resolveWithKey")(JoinColumnNaming.resolveWithKey(left, other ++ other, Some("id")))(
        JoinColumnNaming.resolveWithKey(left, bucket ++ bucket, Some("id"))
      )
    }
  }

  "OutputSummaryReducer.summarize" should {
    def touches(rows: Int): (Long, Int) = {
      val counter = new FieldCounter
      val batch   = Vector.tabulate(rows)(r => CountingJsObject.counting(counter, obj((0 until 5).map(i => s"r${r}_c$i"))))
      OutputSummaryReducer.summarize(batch, OutputKind.Table, JsObject())
      (counter.count, rows * 5)
    }

    "look at each field of each row a fixed number of times when no two rows share a name, at two sizes" in {
      val (small, smallFields) = touches(300)
      val (large, largeFields) = touches(600)
      withClue(s"300 rows: $small touches for $smallFields fields; 600 rows: $large for $largeFields: ") {
        small should be <= (8L * smallFields)
        large should be <= (8L * largeFields)
      }
    }

    "give the same summary as before (guard: sums in row order, negative zero, blanks, text)" in {
      val rows = Vector(
        JsObject("n" -> JsString("0.1"), "m" -> JsNumber(-0.0), "t" -> JsString("x")),
        JsObject("n" -> JsNumber(0.2), "m" -> JsNumber(0.0), "blank" -> JsString("  ")),
        JsObject("n" -> JsString("0.3"), "m" -> JsNull, "t" -> JsString("y"))
      )
      val columns = OutputSummaryReducer.summarize(rows, OutputKind.Table, JsObject()).fields("columns").asJsObject
      columns.fields.keySet shouldBe Set("n", "m")
      columns.fields("n").asJsObject.fields("sum") shouldBe JsNumber(0.1 + 0.2 + 0.3)
      columns.fields("m").asJsObject.fields("min") shouldBe JsNumber(-0.0)
    }
  }

  "InsightContextBuilder.pack" should {
    "order one head row of 32,000 columns in time in step with the columns, not their square (ordinary names too)" in {
      def pack(names: Vector[String]) = {
        val row  = JsObject(names.map(n => n -> (JsString("x"): JsValue)).toMap)
        val head = InsightHead("o1", Instant.parse("2026-01-01T00:00:00Z"), names, Vector(row))
        InsightContextBuilder.pack(InsightInputs(Some(head), Vector.empty, Vector.empty), 50, InsightLimits())
      }
      pack(other.take(1000))
      val (_, ms) = CpuTime.millis(pack(other))
      withClue(f"one row of ${other.size} columns took $ms%.0f ms of CPU (the row search made it about 2,000): ")(ms should be < 500.0)
    }
  }

  "ConvertFormatStep" should {
    val Pairs = 15
    val names = sameHash(1 << Pairs, Pairs)
    def run(field: String, from: String, to: String, text: String) =
      ConvertFormatStep.apply(Seq(Map[String, Any](field -> text)), ConvertFormatConfig(field, from, to, "out"), None)

    "convert a CSV cell whose header names share a hash code to JSON in about the time of ordinary names" in {
      def csv(header: Seq[String]) = header.mkString(",") + "\n" + header.map(_ => "1").mkString(",")
      CpuTime.aboutAsFastAs("csv to json")(run("c", "csv", "json", csv(other)))(run("c", "csv", "json", csv(names)))
    }

    "convert a JSON cell whose keys share a hash code to CSV in about the time of ordinary names" in {
      def json(keys: Seq[String]) = "[" + keys.map(k => "\"" + k + "\":\"v\"").mkString("{", ",", "}") + "]"
      // Jackson's FIRST parse of names that share a hash code in a JVM costs up to a second once (later sets of the same size take 30-45 ms, whatever the names:
      // measurement-runs/jackson2-output.txt). That is Jackson's warm-up, not this step's work, so it is paid on the very names measured, before the measured calls.
      run("c", "json", "csv", json(names))
      CpuTime.aboutAsFastAs("json to csv")(run("c", "json", "csv", json(other)))(run("c", "json", "csv", json(names)))
    }

    "still name a duplicate among clashing header names (guard)" in {
      val header = names.take(50) :+ names.head
      val e = Try(run("c", "csv", "json", header.mkString(",") + "\n" + header.map(_ => "1").mkString(","))).failed.get
      e.getMessage should include("csv-malformed")
      e.getMessage should include("duplicate column name")
    }
  }
}
