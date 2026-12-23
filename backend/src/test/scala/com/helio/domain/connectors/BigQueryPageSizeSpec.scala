package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-2218: the page-size rule, with exact sizes. The page limit is the issuer's 8 MiB, so a page is sized to 4,194,304 bytes. */
class BigQueryPageSizeSpec extends AnyWordSpec with Matchers {

  private val PageLimit = 8L * 1024 * 1024
  private def rows(perRow: Long, remaining: Int, tableCols: Option[Int] = None): Int = BigQueryPageSize.rows(PageLimit, perRow, remaining, tableCols)

  "the target" should {
    "be half the page limit it is given, never a second hardcoded 8 MiB" in {
      BigQueryPageSize.targetBytes(PageLimit) shouldBe 4194304L
      BigQueryPageSize.targetBytes(1000L) shouldBe 500L
    }
  }

  "a request before any reply with rows" should {
    "ask for the default row cap plus one rows in query mode, and fewer when fewer are wanted" in {
      BigQueryPageSize.SeedCap shouldBe 1001
      rows(0, 25001) shouldBe 1001
      rows(0, 1001) shouldBe 1001
      rows(0, 500) shouldBe 500
    }

    "ask for at least one row, whatever is left" in {
      rows(0, 0) shouldBe 1
      rows(0, -3) shouldBe 1
    }

    "size a table-mode first page from its top-level column count at 64 B a cell, never above the seed cap" in {
      rows(0, 25001, Some(50)) shouldBe 1001 // 4,194,304 / 3,200 = 1,310
      rows(0, 25001, Some(65)) shouldBe 1001 // 4,194,304 / 4,160 = 1,008
      rows(0, 25001, Some(66)) shouldBe 992  // 4,194,304 / 4,224
      rows(0, 25001, Some(100)) shouldBe 655 // 4,194,304 / 6,400
      rows(0, 100, Some(100)) shouldBe 100
    }

    "treat a zero-field schema as one column, and a schema too wide for one row as one row" in {
      rows(0, 25001, Some(0)) shouldBe 1001
      rows(0, 25001, Some(1000000)) shouldBe 1
    }
  }

  "a request after a reply with rows" should {
    "ask for the rows that fit half the page limit at the running bytes a row" in {
      rows(858, 25001) shouldBe 4888 // 4,194,304 / 858
      rows(8016, 25001) shouldBe 523 // 4,194,304 / 8,016
    }

    "not ask for more rows than are still wanted, or than BigQuery returns for one request" in {
      rows(858, 100) shouldBe 100
      rows(1, 25001) shouldBe 10000
      rows(400, 25001) shouldBe 10000 // 10,486 would fit
    }

    "ask for one row when a row is as wide as the target or wider" in {
      rows(4194304L, 25001) shouldBe 1
      rows(4194305L, 25001) shouldBe 1
      rows(9000000L, 25001) shouldBe 1
    }

    "ignore the table's column count once a width is known" in {
      rows(858, 25001, Some(1000000)) shouldBe 4888
    }
  }

  "the running bytes a row" should {
    "be the reply's body over its rows, rounded up" in {
      BigQueryPageSize.widest(0, 858000L, 1000) shouldBe 858L
      BigQueryPageSize.widest(0, 1001L, 1000) shouldBe 2L
    }

    "only grow: a narrower reply leaves it, a wider one raises it" in {
      BigQueryPageSize.widest(858L, 100L, 10) shouldBe 858L
      BigQueryPageSize.widest(858L, 2000L, 1) shouldBe 2000L
    }

    "ignore a reply with no rows, and one whose size is unknown" in {
      BigQueryPageSize.widest(858L, 500L, 0) shouldBe 858L
      BigQueryPageSize.widest(0L, 500L, 0) shouldBe 0L
      BigQueryPageSize.widest(858L, -1L, 100) shouldBe 858L
      BigQueryPageSize.widest(0L, -1L, 100) shouldBe 0L
    }
  }
}
