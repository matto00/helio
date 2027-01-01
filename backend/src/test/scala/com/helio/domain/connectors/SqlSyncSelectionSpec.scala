package com.helio.domain.connectors

import com.helio.domain.connectors.SqlSyncSelection.Kept
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.math.{BigDecimal => JBigDecimal}

/** HEL-2279 D4: the values are those of the rows asked for, oldest first; a read asks for `n + 2`. */
class SqlSyncSelectionSpec extends AnyWordSpec with Matchers {

  private def values(ns: Int*): Vector[SqlCursorValue] = ns.toVector.map(n => SqlCursorValue.number(new JBigDecimal(n)).get)

  private def kept(from: Int, until: Int, waiting: Boolean = false, older: Boolean = false) = Some(Kept(from, until, waiting, older))

  "a first sync" should {
    "keep the newest n and say that older rows were left, never that rows are waiting" in {
      SqlSyncSelection.first(values(), 3) shouldBe kept(0, 0)
      SqlSyncSelection.first(values(1, 2, 3), 3) shouldBe kept(0, 3)
      SqlSyncSelection.first(values(1, 2, 3, 4, 5), 3) shouldBe kept(2, 5, older = true)
      SqlSyncSelection.first(values(2, 3, 3, 3), 3) shouldBe kept(1, 4, older = true)
    }

    "be refused when the newest n + 1 rows have one value" in {
      SqlSyncSelection.first(values(3, 3, 3, 3), 3) shouldBe None
      SqlSyncSelection.first(values(1, 3, 3, 3, 3), 3) shouldBe None
    }
  }

  "a later sync" should {
    "keep what it read when that is at most n" in {
      SqlSyncSelection.later(values(), 3) shouldBe kept(0, 0)
      SqlSyncSelection.later(values(2, 3, 4), 3) shouldBe kept(0, 3)
    }

    "keep the oldest n and say that more are waiting" in {
      SqlSyncSelection.later(values(2, 3, 4, 5), 3) shouldBe kept(0, 3, waiting = true)
      SqlSyncSelection.later(values(1, 2, 2, 3), 3) shouldBe kept(0, 3, waiting = true)
    }

    "keep the row after n shared values too, so that the last value moves" in {
      SqlSyncSelection.later(values(2, 2, 2, 3), 3) shouldBe kept(0, 4)
      SqlSyncSelection.later(values(2, 2, 2, 3, 4), 3) shouldBe kept(0, 4, waiting = true)
      SqlSyncSelection.later(values(1, 2), 1) shouldBe kept(0, 2)
    }

    "be refused when n + 1 rows have one value" in {
      SqlSyncSelection.later(values(2, 2, 2, 2), 3) shouldBe None
      SqlSyncSelection.later(values(2, 2, 2, 2, 3), 3) shouldBe None
    }
  }
}
