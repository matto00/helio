package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.BigQuerySourceConfig
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-2218: a wide but ordinary BigQuery read stays under the 8 MiB page limit and still meets the 192 MB total, in query mode and in table mode,
 *  against a stub that honours `maxResults` (`BigQueryPagedStub`). Each test prints its data-request count (`PAGES ...`), recorded in
 *  `measurements.md`.
 *
 *  RED on main: T1, T1b, T2, T3 and the 66-column read of T5 (main asks for 10,000-row pages whatever their width, so a page passes 8 MiB).
 *  GUARDS (green on main, labelled): T4, and the default-read request counts of T5. */
class BigQueryWideReadSpec extends AnyWordSpec with Matchers with BigQueryPagedStub {

  private val PageLimit = 8L * 1024 * 1024
  private val Budget    = SourceReadLimits.BigQueryReadBudgetBytes
  private val Rows      = 25001

  private val s8  = Table(50, Rows, (r, c) => f"r$r%05d$c%02d")
  private val s9  = Table(50, Rows, (r, c) => f"r$r%05dc$c%02d")
  private val w8  = Table(50, Rows, (r, c) => f"r$r%05dЖ${c % 10}%d")
  private val hundred =Table(50, Rows, (r, c) => f"r$r%05dc$c%02d".padTo(100, 'x'))
  private val longText = Table(1, Rows, (r, _) => f"r$r%05d".padTo(8000, 'x'))

  private val modes: Seq[(String, BigQuerySourceConfig, Table => Unit, (Table, Int, Int) => String)] = Seq(
    ("query", queryConfig, serveQuery(_), queryBody(_, _, _)),
    ("table", tableConfig, serveTable(_), tableBody(_, _, _))
  )

  private def fieldsOf(t: Table): Vector[BqField] = t.fieldNames.map(BqField(_, "STRING", "NULLABLE", Vector.empty)).toVector
  private def rawRow(t: Table, r: Int): JsValue   = rowsJson(t, r - 1, 1).parseJson.asInstanceOf[JsArray].elements.head
  private def priced(t: Table): Long = BigQueryRowEstimate.schemaBytes(fieldsOf(t)) + t.total * BigQueryRowEstimate.rowBytes(fieldsOf(t), rawRow(t, 1))

  private def refusedWith(out: Either[String, FetchOutcome], prefix: String): Unit = {
    withClue(s"the read returned ${out.toOption.map(_.rows.size)} rows instead of being refused: ") { out.isLeft shouldBe true }
    out.left.toOption.get should startWith(prefix)
  }

  private def noFurtherPageAfterRefusal(t: Table): Unit = {
    val requests = dataRequests
    Thread.sleep(300)
    withClue("a data request arrived after the read was refused: ") { dataRequests shouldBe requests }
    withClue("the stub served every row, so the read was never stopped early: ") { replies.map(r => r.offset + r.rows).max should be < t.total }
  }

  for ((mode, config, serve, body) <- modes) {
    s"a $mode-mode read of 50 STRING columns of 8 characters, 25,001 rows, row cap 25,000" should {
      "return 25,000 rows, truncated, with every reply under 8 MiB (T1)" in {
        withClue("the stub's 10,000-row page must be over the page limit for this test to mean anything: ") {
          body(s8, 0, 10000).getBytes("UTF-8").length.toLong should be > PageLimit
        }
        serve(s8)
        val out = readRows(config, 25000)
        println(s"PAGES S8 $mode mode, row cap 25000: $dataRequests data requests, asked ${replies.map(_.maxResults).mkString(",")}")
        withClue(s"read failed with ${out.left.toOption}: ") { out.isRight shouldBe true }
        out.toOption.get.rows should have size 25000
        out.toOption.get.truncated shouldBe true
        replies.map(_.bytes.toLong).max should be < PageLimit
        // The pages grow to the measured width after the first: a few requests, not twenty-five of the seed size.
        withClue(s"asked ${replies.map(_.maxResults)}: ") {
          replies.tail.map(_.maxResults).min should be > SourceReadLimits.DefaultRowCap + 1
          dataRequests should be <= 8
        }
      }
    }

    s"a $mode-mode read of 50 STRING columns of 9 characters, 25,001 rows, row cap 25,000" should {
      "stop with the total-size message, not the page-limit message (T1b, owner ruling 2)" in {
        serve(s9)
        val out = readRows(config, 25000)
        println(s"PAGES S9 $mode mode, row cap 25000: $dataRequests data requests")
        refusedWith(out, SourceReadLimits.BigQueryTotalPrefix)
        replies.map(_.bytes.toLong).max should be < PageLimit
      }
    }

    s"a $mode-mode read of 50 STRING columns of 8 characters beyond Latin-1, 25,001 rows, row cap 25,000" should {
      "stop with the total-size message: a UTF-16 cell is as heavy as a 9-character one (W8)" in {
        serve(w8)
        val out = readRows(config, 25000)
        println(s"PAGES W8 $mode mode, row cap 25000: $dataRequests data requests")
        refusedWith(out, SourceReadLimits.BigQueryTotalPrefix)
        replies.map(_.bytes.toLong).max should be < PageLimit
      }
    }

    s"a $mode-mode read of one column of 8,000 characters, 25,001 rows, row cap 25,000" should {
      "meet the 192 MB total across many small pages and request no further page (T2)" in {
        withClue("the first page must fit the page limit, or this test would be about the page limit: ") {
          body(longText, 0, SourceReadLimits.DefaultRowCap + 1).getBytes("UTF-8").length.toLong should be < PageLimit
        }
        withClue("the priced total must pass the budget, or this test would never reach it: ") { priced(longText) should be > Budget }
        serve(longText)
        val out = readRows(config, 25000)
        println(s"PAGES T2 $mode mode: $dataRequests data requests, last offset ${replies.last.offset}")
        refusedWith(out, SourceReadLimits.BigQueryTotalPrefix)
        replies.head.bytes.toLong should be < PageLimit
        replies.size should be > 1
        noFurtherPageAfterRefusal(longText)
      }
    }

    s"a $mode-mode read of 50 STRING columns of 100 characters, 25,001 rows, row cap 25,000" should {
      "stop with the total-size message (T3)" in {
        serve(hundred)
        val out = readRows(config, 25000)
        println(s"PAGES T3 $mode mode: $dataRequests data requests")
        refusedWith(out, SourceReadLimits.BigQueryTotalPrefix)
        noFurtherPageAfterRefusal(hundred)
      }
    }

    s"a $mode-mode read of rows that are wide, then narrow, then wide again" should {
      "keep every page under 8 MiB because the width it sized by never shrinks (T7)" in {
        val wideRow = "x" * 6000
        serve(Table(1, 6000, (r, _) => if (r <= 1001 || r > 1700) wideRow else "y" * 10))
        val out = readRows(config, 5000)
        withClue(s"read failed with ${out.left.toOption}; asked ${replies.map(_.maxResults)}: ") { out.isRight shouldBe true }
        out.toOption.get.rows should have size 5000
        replies.map(_.bytes.toLong).max should be < PageLimit
      }
    }

    s"a $mode-mode read whose one row is over 8 MiB" should {
      "be refused with the page-limit message after one data request, never retried smaller (T4, GUARD: green on main)" in {
        serve(Table(1, 1, (_, _) => "x" * 9000000))
        val out = readRows(config, 25000)
        refusedWith(out, SourceReadLimits.BodyTooLargePrefix)
        out.left.toOption.get shouldBe SourceReadLimits.BigQueryPageMessage
        dataRequests shouldBe 1
      }
    }

    s"a default $mode-mode read (row cap 1,000) of a table of more than 1,001 rows" should {
      "take one data request at 50 columns (T5 GUARD: green on main)" in {
        serve(Table(50, 2000, (r, c) => f"r$r%05d$c%02d"))
        val out = readRows(config, SourceReadLimits.DefaultRowCap)
        println(s"PAGES default $mode mode, 50 columns: $dataRequests data requests")
        out.toOption.map(_.rows.size) shouldBe Some(SourceReadLimits.DefaultRowCap)
        dataRequests shouldBe 1
      }
    }
  }

  "a default table-mode read at 66 columns" should {
    "take more than one data request: 66 columns of 64 B do not fit 1,001 rows in half the page limit (T5, stated)" in {
      serveTable(Table(66, 2000, (r, c) => f"r$r%05d$c%02d"))
      val out = readRows(tableConfig, SourceReadLimits.DefaultRowCap)
      println(s"PAGES default table mode, 66 columns: $dataRequests data requests, asked ${replies.map(_.maxResults).mkString(",")}")
      out.toOption.map(_.rows.size) shouldBe Some(SourceReadLimits.DefaultRowCap)
      dataRequests should be > 1
    }
  }
}
