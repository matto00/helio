package com.helio.infrastructure.persistence.sources

import com.helio.domain.connectors.SqlSyncMessages
import com.helio.domain.engine.{ColumnMerge, SchemaField}
import com.helio.domain.model.{AuthenticatedUser, DataSourceId, StoredShape}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._

import java.util.UUID
import scala.collection.immutable.TreeSet

/** HEL-2279 design D3.4, D6, D8: what a sync writes, and clearing. */
class DataSourceSqlSyncSpec extends AnyWordSpec with Matchers with SqlSyncStoreFixture {

  import SqlSyncWriteResult._

  private val atA = row(3, ""","s":"a"""")
  private val atB = row(3, ""","s":"b"""")
  private val atC = row(3, ""","s":"c"""")

  /** Rows 1, 2 and three rows at 3, in three payloads. */
  private def synced(): DataSourceId = {
    val id = newSource().id
    sync(id, Vector(Vector(row(1), row(2), atA), Vector(atB), Vector(atC)), Some(3 -> Vector(atA, atB, atC)), older = Some(true)) shouldBe Written
    id
  }

  "a first sync" should {
    "save the rows, the columns and the last value together, arming no run" in {
      val id    = synced()
      val state = stateOf(id)
      storedRows(id) shouldBe json(row(1), row(2), atA, atB, atC)
      state.cursor shouldBe Some(number(3))
      state.cursorRows shouldBe 3
      state.syncVersion shouldBe 1L
      state.storedRows shouldBe 5L
      state.lastSyncedAt should not be empty
      state.olderRowsUnread shouldBe true
      state.moreRowsWaiting shouldBe false
      storedColumns(id) shouldBe Vector("id" -> "integer")
      await(db.run(sql"SELECT bool_and(run_armed) FROM webhook_payloads WHERE data_source_id = ${id.value}".as[Boolean].head)) shouldBe true
    }

    "of an empty table save that it synced and no last value" in {
      val id = newSource().id
      sync(id, Vector.empty, None, older = Some(false)) shouldBe Written
      val state = stateOf(id)
      state.lastSyncedAt should not be empty
      state.cursor shouldBe None
      state.syncVersion shouldBe 1L
      storedRows(id) shouldBe empty
    }
  }

  "a later sync" should {
    "replace the rows at the last value, over several payloads, with the ones read" in {
      val id      = synced()
      val changed = row(3, ""","s":"b2"""")
      // `atC` was deleted in the database and `atB` changed; row 4 is new.
      sync(id, Vector(Vector(atA, changed), Vector(row(4))), Some(4 -> Vector(row(4))), readAtLast = true) shouldBe Written
      storedRows(id) shouldBe json(row(1), row(2), atA, changed, row(4))
      stateOf(id).cursor shouldBe Some(number(4))
      stateOf(id).cursorRows shouldBe 1
      // The next one finds the newest row only, not the rows of value 3 below it.
      sync(id, Vector(Vector(row(4, ""","s":"new""""))), Some(4 -> Vector(row(4, ""","s":"new""""))), readAtLast = true) shouldBe Written
      storedRows(id) shouldBe json(row(1), row(2), atA, changed, row(4, ""","s":"new""""))
      stateOf(id).olderRowsUnread shouldBe true
    }

    "write no payload when the rows at the last value are the stored ones, in any order" in {
      val id     = synced()
      val before = payloadIds(id)
      val synced0 = stateOf(id)
      sync(id, Vector(Vector(atC, atA, atB)), Some(3 -> Vector(atC, atA, atB)), readAtLast = true, more = true) shouldBe Written
      payloadIds(id) shouldBe before
      val state = stateOf(id)
      state.syncVersion shouldBe 2L
      state.moreRowsWaiting shouldBe true
      state.cursorRows shouldBe 3
      state.lastSyncedAt.get.isAfter(synced0.lastSyncedAt.get) shouldBe true
    }

    "keep two identical rows at the last value" in {
      val id = newSource().id
      sync(id, Vector(Vector(atA, atA)), Some(3 -> Vector(atA, atA))) shouldBe Written
      sync(id, Vector(Vector(atA, atA, atA)), Some(3 -> Vector(atA, atA, atA)), readAtLast = true) shouldBe Written
      storedRows(id) shouldBe json(atA, atA, atA)
    }

    "keep the stored rows when the database has none at the last value any more" in {
      val id = synced()
      sync(id, Vector(Vector(row(4))), Some(4 -> Vector(row(4)))) shouldBe Written
      storedRows(id).size shouldBe rowLimit
      storedRows(id) shouldBe json(row(2), atA, atB, atC, row(4))
      stateOf(id).cursorRows shouldBe 1
    }

    "keep the last value and the rows when it read no row at all" in {
      val id = synced()
      sync(id, Vector.empty, None) shouldBe Written
      storedRows(id) shouldBe json(row(1), row(2), atA, atB, atC)
      stateOf(id).cursor shouldBe Some(number(3))
      stateOf(id).cursorRows shouldBe 3
    }

    "count the rows the limit dropped, and never say more rows at the last value than are stored" in {
      val id    = newSource().id
      val nines = (1 to 6).toVector.map(n => row(9, s""","n":$n"""))
      sync(id, Vector(nines.take(4), nines.drop(4)), Some(9 -> nines)) shouldBe Written
      val state = stateOf(id)
      state.storedRows shouldBe rowLimit.toLong
      state.cursorRows shouldBe rowLimit
      state.droppedRows shouldBe 1L
      state.lastDroppedAt should not be empty
      // The same six rows again change nothing, although one of them is no longer stored.
      val before = payloadIds(id)
      sync(id, Vector(nines), Some(9 -> nines), readAtLast = true) shouldBe Written
      payloadIds(id) shouldBe before
    }

    // HEL-2320: the append reads the stored shape once and hands it on, also where rows make way for the ones read again.
    "keep the stored shape when the rows at the last value are replaced, and hold no key columns" in {
      val id     = newSource().id
      val first  = row(1, ""","address":{"city":"a"}""")
      val again  = row(1, ""","address":{"city":"b"}""")
      val fields = Vector(SchemaField("id", "integer"), SchemaField("note", "string"))
      val nested = batch(Vector(first), fields, Set("note"))
      val facts  = nested.facts.copy(structPaths = TreeSet("address"), mapPaths = TreeSet("tags"))
      await(repo.writeSqlSync(owner1, id, write(stateOf(id), Vector(nested.copy(facts = facts)), Some(1 -> Vector(first))))) shouldBe Written
      sync(id, Vector(Vector(again)), Some(1 -> Vector(again)), readAtLast = true) shouldBe Written
      storedRows(id) shouldBe json(again)
      await(repo.readStoredWebhookRows(id)).shape shouldBe
        Some(StoredShape(structPaths = TreeSet("address"), mapPaths = TreeSet("tags"), untyped = TreeSet("note")))
    }

    "keep the columns' types when every stored row is replaced" in {
      val id = newSource().id
      def amount(kind: String) = Vector(SchemaField("amount", kind))
      val first = row(1, ""","amount":1.5""")
      await(repo.writeSqlSync(owner1, id, write(stateOf(id), Vector(batch(Vector(first), amount("float"))), Some(1 -> Vector(first))))) shouldBe Written
      val empty = row(1, ""","amount":null""")
      await(repo.writeSqlSync(owner1, id, write(stateOf(id), Vector(batch(Vector(empty), amount("string"), Set("amount"))), Some(1 -> Vector(empty)),
        readAtLast = true))) shouldBe Written
      storedRows(id) shouldBe json(empty)
      storedColumns(id) shouldBe Vector("amount" -> "float")
    }

    "write nothing at all when the columns pass a limit part of the way through" in {
      val id     = synced()
      val before = (payloadIds(id), stateOf(id).syncVersion)
      val wide   = Vector.tabulate(ColumnMerge.MaxColumns + 1)(i => SchemaField(s"c$i", "string"))
      val write0 = write(stateOf(id), Vector(batch(Vector(atA)), batch(Vector(row(4)), wide)), Some(4 -> Vector(row(4))), readAtLast = true)
      await(repo.writeSqlSync(owner1, id, write0)) shouldBe Refused(SqlSyncMessages.TooManyColumns)
      (payloadIds(id), stateOf(id).syncVersion) shouldBe before
    }
  }

  "a write" should {
    "be refused as overtaken when another write came since its read" in {
      val id    = synced()
      val stale = stateOf(id)
      sync(id, Vector(Vector(row(4))), Some(4 -> Vector(row(4)))) shouldBe Written
      val before = payloadIds(id)
      await(repo.writeSqlSync(owner1, id, write(stale, Vector(batch(Vector(row(5)))), Some(5 -> Vector(row(5)))))) shouldBe Overtaken
      payloadIds(id) shouldBe before
    }

    "be refused as changed when the query, the column or the mode differ, or the source is gone or another's" in {
      Vector(incrementalConfig.copy(query = "SELECT * FROM u"), incrementalConfig.copy(cursorColumn = Some("at")), replaceConfig).foreach { other =>
        val id    = newSource().id
        val stale = stateOf(id)
        overwriteConfig(id, other)
        await(repo.writeSqlSync(owner1, id, write(stale, Vector(batch(Vector(row(1)))), Some(1 -> Vector(row(1)))))) shouldBe Changed
        payloadIds(id) shouldBe empty
      }
      val id    = newSource().id
      val stale = stateOf(id)
      await(repo.writeSqlSync(owner2, id, write(stale, Vector(batch(Vector(row(1)))), Some(1 -> Vector(row(1)))))) shouldBe Changed
      payloadIds(id) shouldBe empty
      await(repo.delete(id, user1)) shouldBe true
      await(repo.writeSqlSync(owner1, id, write(stale, Vector.empty, None))) shouldBe Changed
    }

    "go on after a row cap edit" in {
      val id    = newSource().id
      val stale = stateOf(id)
      overwriteConfig(id, incrementalConfig.copy(rowCap = Some(10)))
      await(repo.writeSqlSync(owner1, id, write(stale, Vector(batch(Vector(row(1)))), Some(1 -> Vector(row(1)))))) shouldBe Written
    }
  }

  "starting over" should {
    "remove the rows and empty every field of the state but its number, which goes up" in {
      val id = synced()
      await(db.run(sqlu"""UPDATE source_row_state SET dropped_rows = 2, last_dropped_at = now(), more_rows_waiting = true
                          WHERE data_source_id = ${id.value}"""))
      val stale = stateOf(id)
      await(repo.startSqlSourceOver(user1, id)) shouldBe Some(5L)
      payloadIds(id) shouldBe empty
      def stateRow(source: DataSourceId): String =
        await(db.run(sql"""SELECT (to_jsonb(s) - 'data_source_id' - 'sync_version')::text FROM source_row_state s
                           WHERE data_source_id = ${source.value}""".as[String].head))
      val fresh = newSource().id
      await(db.run(sqlu"""INSERT INTO source_row_state (data_source_id, shape)
                          SELECT ${fresh.value}, shape FROM source_row_state WHERE data_source_id = ${id.value}"""))
      stateRow(id) shouldBe stateRow(fresh)
      stateOf(id).syncVersion shouldBe 2L
      await(repo.writeSqlSync(owner1, id, write(stale, Vector(batch(Vector(row(4)))), Some(4 -> Vector(row(4)))))) shouldBe Overtaken
    }

    "count from one on a source that never synced, so a sync that read before it is not written" in {
      val id    = newSource().id
      val stale = stateOf(id)
      stale.syncVersion shouldBe 0L
      await(repo.startSqlSourceOver(user1, id)) shouldBe Some(0L)
      stateOf(id).syncVersion shouldBe 1L
      await(repo.writeSqlSync(owner1, id, write(stale, Vector(batch(Vector(row(1)))), Some(1 -> Vector(row(1)))))) shouldBe Overtaken
    }

    "be the owner's only, and read no other user's state" in {
      val id = synced()
      await(repo.startSqlSourceOver(user2, id)) shouldBe None
      await(repo.startSqlSourceOver(user1, DataSourceId(UUID.randomUUID().toString))) shouldBe None
      await(repo.sqlSyncState(owner2, id)) shouldBe None
      storedRows(id).size shouldBe 5
    }
  }
}
