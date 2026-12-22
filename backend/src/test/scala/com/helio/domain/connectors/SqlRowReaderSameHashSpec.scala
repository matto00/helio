package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.SqlSourceConfig
import com.helio.testsupport.SameHashNames
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json.JsValue

import scala.util.Try

/** HEL-2212 D5: the column labels of a SQL result are checked for names that share a hash code before the first row, so a result with no rows is refused too and
 *  no row map is built from them. */
class SqlRowReaderSameHashSpec extends AnyWordSpec with Matchers {

  private val cfg = SqlSourceConfig("postgresql", "localhost", 5432, "db", "u", "p", "select 1")

  private def read(fake: FakeStreamingJdbc): Try[Seq[Map[String, JsValue]]] = Try(SqlRowReader.read(fake.conn, cfg, 1000, SqlReadCaps.default))

  "SqlRowReader" should {
    "refuse nine labels that share a hash code before pulling a row" in {
      val fake   = new FakeStreamingJdbc(rows = 5, labels = SameHashNames.sameHash(9))
      val result = read(fake)
      result.failed.get shouldBe SqlReadLimitException(SourceReadLimits.HeaderSameHashMessage)
      fake.rowsPulled shouldBe 0
      fake.events should contain("abort")
    }

    "refuse them when the result has no rows" in {
      read(new FakeStreamingJdbc(rows = 0, labels = SameHashNames.sameHash(9))).failed.get shouldBe a[SqlReadLimitException]
    }

    "quote no label in the refusal" in {
      val message = read(new FakeStreamingJdbc(rows = 1, labels = SameHashNames.sameHash(9))).failed.get.getMessage
      SameHashNames.sameHash(9).foreach(n => message should not include n)
    }

    "read eight labels that share a hash code as before (the boundary: guard)" in {
      val rows = read(new FakeStreamingJdbc(rows = 3, labels = SameHashNames.sameHash(8))).get
      rows should have size 3
      rows.head.keySet shouldBe SameHashNames.sameHash(8).toSet
    }

    "read thousands of ordinary labels (guard)" in {
      read(new FakeStreamingJdbc(rows = 2, labels = SameHashNames.plain(3000))).get should have size 2
    }
  }
}
