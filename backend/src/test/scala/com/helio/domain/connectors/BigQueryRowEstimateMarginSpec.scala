package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-2218: the CI guards of the BigQuery row estimate. They need no `HELIO_MEASURE`: the retained heap of every shape is a recorded reading
 *  (`BigQueryMeasuredShapes.Readings`, from `BigQueryReadHeapSpec`), so lowering a price below the margin fails here.
 *
 *  GUARD (green on main before the refit): the margin test. RED on main: the budget-fit test for S8, whose estimate on main is 249.3 MiB. */
class BigQueryRowEstimateMarginSpec extends AnyWordSpec with Matchers {

  private val Budget = SourceReadLimits.BigQueryReadBudgetBytes
  private val Margin = 1.10

  private def estimate(shape: BigQueryMeasuredShapes.Shape): Long =
    BigQueryRowEstimate.schemaBytes(shape.fields) + shape.rawRows.map(BigQueryRowEstimate.rowBytes(shape.fields, _)).sum

  private def shape(key: String): BigQueryMeasuredShapes.Shape = BigQueryMeasuredShapes.all.find(_.key == key).get

  "the estimate of every measured shape (guard)" should {
    "have a recorded reading for every shape" in {
      BigQueryMeasuredShapes.all.map(_.key).filterNot(BigQueryMeasuredShapes.Readings.contains) shouldBe Nil
    }

    for (s <- BigQueryMeasuredShapes.all if BigQueryMeasuredShapes.Readings.contains(s.key))
      s"be at least 1.10 times the highest retained heap read: ${s.name}" in {
        val reading = BigQueryMeasuredShapes.Readings(s.key)
        val priced  = estimate(s)
        withClue(s"estimate $priced, highest retained reading $reading, ratio ${priced.toDouble / reading}: ") {
          priced.toDouble should be >= Margin * reading
        }
      }
  }

  "the 192 MB total limit" should {
    "hold 25,001 rows of 50 STRING columns of 8 characters (the 50 x 25,000 read, plus the row that proves truncation)" in {
      val priced = estimate(shape("S8"))
      withClue(s"priced $priced of $Budget (${priced * 100.0 / Budget}%): ") { priced should be < Budget }
    }

    "hold 25,001 rows of 50 null columns" in {
      estimate(shape("N50")) should be < Budget
    }

    "report the most rows of each 50-column shape it holds (the boundary the PR states)" in {
      for (key <- Seq("S8", "S9", "S12", "N50", "NUM50", "W8")) {
        val s = shape(key)
        var running = BigQueryRowEstimate.schemaBytes(s.fields)
        var fits    = 0
        val it      = s.rawRows
        var open    = true
        while (open && it.hasNext) {
          running += BigQueryRowEstimate.rowBytes(s.fields, it.next())
          if (running <= Budget) fits += 1 else open = false
        }
        println(s"MAXROWS $key: $fits rows fit 201326592 B (of ${s.count})")
        if (Seq("S8", "N50").contains(key)) fits shouldBe s.count else fits should be < s.count
      }
    }

    "refuse 25,001 rows of 50 STRING columns of 9 or 12 characters, of 8 characters beyond Latin-1, and of 25 INT64 + 25 FLOAT64 columns (owner ruling 2)" in {
      for (key <- Seq("S9", "S12", "W8", "NUM50")) withClue(s"$key: ") { estimate(shape(key)) should be > Budget }
    }
  }
}
