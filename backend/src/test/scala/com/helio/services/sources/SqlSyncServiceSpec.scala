package com.helio.services.sources

import com.helio.domain.connectors.SqlSyncMessages
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-2279 D3, D4, D6: one sync against a real PostgreSQL source. */
class SqlSyncServiceSpec extends AnyWordSpec with Matchers with SqlSyncServiceFixture {

  private def numbered(): String = newTable("id int, s text")

  private def add(table: String, ids: Int*): Unit = ids.foreach(i => exec(s"INSERT INTO $table (id) VALUES ($i)"))

  "a first sync" should {
    "store the newest rows up to the row cap and say that older ones were not read" in {
      val table  = numbered()
      add(table, 1 to 10: _*)
      val source = newSource(s"SELECT * FROM $table", rowCap = Some(4))
      sync(source)
      ids(source) shouldBe Vector(7, 8, 9, 10)
      column(source, "id") shouldBe Vector("7", "8", "9", "10")
      state(source).olderRowsUnread shouldBe true
      state(source).moreRowsWaiting shouldBe false
      state(source).cursor.map(_.text) shouldBe Some("10")
      state(source).cursorRows shouldBe 1
    }

    "of an empty table store nothing, and the next sync reads the newest rows" in {
      val table  = numbered()
      val source = newSource(s"SELECT * FROM $table", rowCap = Some(2))
      sync(source)
      stored(source) shouldBe empty
      state(source).lastSyncedAt should not be empty
      state(source).cursor shouldBe None
      add(table, 1, 2, 3)
      sync(source)
      ids(source) shouldBe Vector(2, 3)
      state(source).olderRowsUnread shouldBe true
    }
  }

  "a later sync" should {
    "read only from the last value on" in {
      val table  = numbered()
      add(table, 1, 2, 3)
      val source = newSource(s"SELECT * FROM $table")
      sync(source)
      exec(s"UPDATE $table SET s = 'changed' WHERE id < 3")
      add(table, 4, 5)
      sync(source)
      ids(source) shouldBe Vector(1, 2, 3, 4, 5)
      stored(source).map(_.fields("s").toString) shouldBe Vector.fill(5)("null")
    }

    "replace the rows at the last value: a changed one once, identical ones both, and nothing twice" in {
      val table  = numbered()
      add(table, 1, 2, 2)
      val source = newSource(s"SELECT * FROM $table")
      sync(source)
      ids(source) shouldBe Vector(1, 2, 2)
      val before = payloads(source)
      sync(source)
      payloads(source) shouldBe before
      add(table, 2)
      sync(source)
      ids(source) shouldBe Vector(1, 2, 2, 2)
      exec(s"UPDATE $table SET s = 'shipped' WHERE id = 2")
      sync(source)
      ids(source) shouldBe Vector(1, 2, 2, 2)
      column(source, "s").drop(1) shouldBe Vector.fill(3)("shipped")
    }

    "keep the stored rows when those at the last value were purged" in {
      val table  = numbered()
      add(table, 1, 2)
      val source = newSource(s"SELECT * FROM $table")
      sync(source)
      exec(s"DELETE FROM $table")
      sync(source)
      ids(source) shouldBe Vector(1, 2)
      add(table, 3)
      sync(source)
      ids(source) shouldBe Vector(1, 2, 3)
    }

    "catch up over several syncs, storing each row once and saying that more are waiting" in {
      val table  = numbered()
      add(table, 1, 2, 3)
      val source = newSource(s"SELECT * FROM $table", rowCap = Some(3))
      sync(source)
      add(table, 4, 4, 5, 6, 6, 7, 8)
      val waiting = Vector.newBuilder[Boolean]
      (1 to 6).foreach { _ =>
        sync(source)
        waiting += state(source).moreRowsWaiting
      }
      ids(source) shouldBe Vector(1, 2, 3, 4, 4, 5, 6, 6, 7, 8)
      val flags = waiting.result()
      flags.head shouldBe true
      flags.last shouldBe false
      flags.dropWhile(identity).forall(!_) shouldBe true
    }

    "stop saying that rows are waiting once they are gone" in {
      val table  = numbered()
      add(table, 1)
      val source = newSource(s"SELECT * FROM $table", rowCap = Some(2))
      sync(source)
      add(table, 2, 3, 4)
      sync(source)
      state(source).moreRowsWaiting shouldBe true
      exec(s"DELETE FROM $table WHERE id > 2")
      sync(source)
      state(source).moreRowsWaiting shouldBe false
    }

    "move past a value that fills a whole read, with a row cap of 1 too" in {
      val table  = numbered()
      add(table, 2)
      val source = newSource(s"SELECT * FROM $table", rowCap = Some(3))
      sync(source)
      add(table, 2, 2, 3)
      sync(source)
      ids(source) shouldBe Vector(2, 2, 2, 3)
      state(source).cursor.map(_.text) shouldBe Some("3")
      state(source).moreRowsWaiting shouldBe false

      val growing = numbered()
      add(growing, 1)
      val one = newSource(s"SELECT * FROM $growing", rowCap = Some(1))
      sync(one)
      add(growing, 2, 3, 4)
      (1 to 3).foreach(_ => sync(one))
      ids(one) shouldBe Vector(1, 2, 3, 4)
      state(one).moreRowsWaiting shouldBe false
    }

    "keep the store's row limit exact with the row kept beyond the cap" in {
      val table  = numbered()
      add(table, 2)
      val small  = otherRepo(Some(3))
      val source = newSource(s"SELECT * FROM $table", rowCap = Some(3))
      sync(source, service(small))
      add(table, 2, 2, 3)
      sync(source, service(small))
      payloads(source).last shouldBe 1
      ids(source) shouldBe Vector(2, 2, 3)
    }
  }

  "a value's full precision" should {
    "be kept and bound for time stamps, with and without a zone, dates and long numbers" in {
      Vector(
        ("timestamp", "'2026-01-01 10:00:00.123456'", "'2026-01-01 10:00:00.123457'", "2026-01-01T10:00:00.123456"),
        ("timestamptz", "'2026-01-01 12:00:00.123456+02'", "'2026-01-01 10:00:00.123457Z'", "2026-01-01T10:00:00.123456Z"),
        ("date", "'2026-01-01'", "'2026-01-02'", "2026-01-01"),
        ("numeric(30,6)", "100000000000000000000.000001", "100000000000000000000.000002", "100000000000000000000.000001"),
        ("bigint", "9223372036854775000", "9223372036854775001", "9223372036854775000")
      ).foreach { case (kind, first, second, text) =>
        withClue(s"$kind: ") {
          val table  = newTable(s"id int, at $kind")
          exec(s"INSERT INTO $table VALUES (1, $first)")
          val source = newSource(s"SELECT * FROM $table", column = "at")
          sync(source)
          state(source).cursor.map(_.text) shouldBe Some(text)
          exec(s"INSERT INTO $table VALUES (2, $second)", s"INSERT INTO $table VALUES (3, $first)")
          sync(source)
          ids(source) shouldBe Vector(1, 2, 3)
        }
      }
    }
  }

  "a column that cannot show which rows are new" should {
    "be refused with its own text, and nothing moves" in {
      def onTable(columns: String, row: String, column: String = "id", query: String = "SELECT * FROM %s"): String = {
        val table = newTable(columns)
        if (row.nonEmpty) exec(s"INSERT INTO $table VALUES ($row)")
        val source = newSource(query.format(table), column)
        val text   = refusal(source)
        stored(source) shouldBe empty
        state(source).lastSyncedAt shouldBe None
        text
      }
      onTable("id int", "1", column = "at") shouldBe named(SqlSyncMessages.columnMissing("at"))
      onTable("id text", "'a'") shouldBe named(SqlSyncMessages.typeNotAllowed("id"))
      onTable("id double precision", "1") shouldBe named(SqlSyncMessages.typeNotAllowed("id"))
      onTable("id int", "1", query = "SELECT id, id FROM %s") shouldBe named(SqlSyncMessages.DuplicateName)
      onTable("id numeric", "'NaN'") shouldBe named(SqlSyncMessages.notFinite("id"))
      onTable("id timestamp", "'infinity'") shouldBe named(SqlSyncMessages.notFinite("id"))
      onTable("id int", "NULL") shouldBe named(SqlSyncMessages.nullValues("id"))
      onTable("id int, s text", "1, chr(65535)") shouldBe named(SqlSyncMessages.Unstorable)
      onTable("id int", "1", query = "SELECT * FROM %s LIMIT 1") shouldBe named(SqlSyncMessages.Limited)
    }

    "leave the stored rows and the last value when it turns up later" in {
      val table  = newTable("at timestamp, n int")
      exec(s"INSERT INTO $table VALUES ('2026-01-01', 1)")
      val source = newSource(s"SELECT * FROM $table", column = "at")
      sync(source)
      val before = (stored(source), state(source).cursor, state(source).syncVersion)
      exec(s"INSERT INTO $table VALUES (NULL, 2)")
      refusal(source) shouldBe named(SqlSyncMessages.nullValues("at"))
      exec(s"DELETE FROM $table WHERE at IS NULL", s"ALTER TABLE $table ALTER COLUMN at TYPE date")
      refusal(source) shouldBe named(SqlSyncMessages.typeChanged("at"))
      (stored(source), state(source).cursor, state(source).syncVersion) shouldBe before
    }

    "be refused when one value is on more rows than a sync reads" in {
      val table  = numbered()
      add(table, 1, 1, 1, 1)
      val source = newSource(s"SELECT * FROM $table", rowCap = Some(3))
      refusal(source) shouldBe named(SqlSyncMessages.tooManyOneValue("id", 3, atLimit = false))
      stored(source) shouldBe empty

      exec(s"DELETE FROM $table")
      add(table, 1)
      sync(source)
      add(table, 1, 1, 1)
      refusal(source) shouldBe named(SqlSyncMessages.tooManyOneValue("id", 3, atLimit = false))
      ids(source) shouldBe Vector(1)

      refusal(newSource(s"SELECT * FROM $table", rowCap = Some(1))) shouldBe named(
        "More than 1 row has the same value in \"id\". Raise the row cap or choose a more exact column")
    }
  }
}
