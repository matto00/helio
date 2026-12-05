package com.helio.domain.engine

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-1963 design D5: the three SQL limit messages are recognised by their fixed prefix (with or without a `Page n: ` prefix, which a SQL read
 *  never carries but the recogniser treats alike), `forSource` names the source in each, and the limits keep the relations the design relies on. */
class SqlReadLimitMessagesSpec extends AnyWordSpec with Matchers {

  private val messages = Seq(
    "PostgreSQL fetch" -> SourceReadLimits.sqlPostgresFetchMessage(SourceReadLimits.SqlFetchBufferBytes),
    "mysql fetch"      -> SourceReadLimits.sqlMysqlFetchMessage(SourceReadLimits.SqlMaxRowBytes),
    "per-read budget"  -> SourceReadLimits.sqlBudgetMessage(SourceReadLimits.SqlReadBudgetBytes)
  )

  "SourceReadLimits" should {
    messages.foreach { case (what, msg) =>
      s"recognise the $what message as a limit error and name the source in it" in {
        SourceReadLimits.isLimitError(msg) shouldBe true
        SourceReadLimits.forSource("orders-db", msg) shouldBe s"""Source "orders-db": $msg"""
      }
    }

    "recognise the messages for a limit other than the default (a smaller injected limit)" in {
      SourceReadLimits.isLimitError(SourceReadLimits.sqlPostgresFetchMessage(1024L * 1024L)) shouldBe true
      SourceReadLimits.isLimitError(SourceReadLimits.sqlBudgetMessage(512L * 1024L)) shouldBe true
    }

    "not name the source in an ordinary SQL failure" in {
      SourceReadLimits.forSource("orders-db", "SQL execution failed") shouldBe "SQL execution failed"
      SourceReadLimits.isLimitError("SQL execution failed") shouldBe false
    }

    "keep the mysql packet limit below 16 MiB - 1 so every oversized row is refused packet by packet" in {
      SourceReadLimits.SqlMaxRowBytes should be < (16L * 1024L * 1024L - 1L)
      SourceReadLimits.SqlMysqlStreamingFetchSize shouldBe Integer.MIN_VALUE
    }

    "state the limits the documentation names" in {
      SourceReadLimits.SqlFetchRows shouldBe 500
      SourceReadLimits.SqlFetchBufferBytes shouldBe 32L * 1024L * 1024L
      SourceReadLimits.SqlMaxRowBytes shouldBe 8L * 1024L * 1024L
      SourceReadLimits.SqlReadBudgetMb shouldBe 192L
      SourceReadLimits.SqlReadTimeoutSeconds shouldBe 30
    }
  }
}
