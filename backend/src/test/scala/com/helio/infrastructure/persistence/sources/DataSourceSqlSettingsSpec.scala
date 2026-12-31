package com.helio.infrastructure.persistence.sources

import com.helio.domain.engine.SchemaField
import com.helio.domain.model._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.time.Instant
import java.util.UUID
import scala.collection.immutable.TreeSet

/** HEL-2279 design D8: settings edits of a SQL source, which decide about stored rows, and the whole-config write, which must not. */
class DataSourceSqlSettingsSpec extends AnyWordSpec with Matchers with SqlSyncStoreFixture {

  import SqlSettingsResult._

  /** An incremental source with three rows, last value 3. */
  private def synced(): DataSourceId = {
    val id = newSource().id
    sync(id, Vector(Vector(row(1), row(2), row(3))), Some(3 -> Vector(row(3)))) shouldBe SqlSyncWriteResult.Written
    id
  }

  private def edit(id: DataSourceId, expected: SqlSourceConfig, config: SqlSourceConfig, clear: Boolean = false,
                   user: AuthenticatedUser = user1, rename: Option[String] = None): SqlSettingsResult =
    await(repo.writeSqlSettings(user, id, expected, SqlSettingsChange(config, rename, clear, Instant.now())))

  private def configOf(id: DataSourceId): SqlSourceConfig =
    await(repo.findByIdOwned(id, user1)).collect { case s: SqlSource => s.config }.getOrElse(fail("no source"))

  private def sourceAsRead(id: DataSourceId): SqlSource =
    await(repo.findByIdOwned(id, user1)).collect { case s: SqlSource => s }.getOrElse(fail("no source"))

  private def cleared(id: DataSourceId): Unit = {
    storedRows(id) shouldBe empty
    stateOf(id).cursor shouldBe None
    stateOf(id).lastSyncedAt shouldBe None
  }

  "a settings edit" should {
    "ask before another column or `replace` removes rows, and change nothing" in {
      val id     = synced()
      val before = (rawConfig(id), payloadIds(id), stateOf(id).syncVersion)
      edit(id, incrementalConfig, incrementalConfig.copy(cursorColumn = Some("at"))) shouldBe RowsWouldBeRemoved(3L)
      edit(id, incrementalConfig, replaceConfig, rename = Some("other")) shouldBe RowsWouldBeRemoved(3L)
      (rawConfig(id), payloadIds(id), stateOf(id).syncVersion) shouldBe before
    }

    "remove rows and last value once confirmed" in {
      Vector(incrementalConfig.copy(cursorColumn = Some("at")), replaceConfig).foreach { next =>
        val id = synced()
        edit(id, incrementalConfig, next, clear = true, rename = Some("renamed")) shouldBe Written
        configOf(id) shouldBe next
        cleared(id)
        stateOf(id).syncVersion shouldBe 2L
        await(repo.findByIdOwned(id, user1)).map(_.name) shouldBe Some("renamed")
      }
    }

    "drop the last value of a source that stores no row, without asking" in {
      val id = newSource().id
      sync(id, Vector.empty, None, older = Some(false))
      edit(id, incrementalConfig, incrementalConfig.copy(cursorColumn = Some("at"))) shouldBe Written
      stateOf(id).lastSyncedAt shouldBe None
    }

    "keep rows and last value on a query edit, or clear them when asked" in {
      val next = incrementalConfig.copy(query = "SELECT * FROM u")
      val kept = synced()
      edit(kept, incrementalConfig, next) shouldBe Written
      configOf(kept) shouldBe next
      storedRows(kept).size shouldBe 3
      stateOf(kept).cursor shouldBe Some(number(3))

      val gone = synced()
      edit(gone, incrementalConfig, next, clear = true) shouldBe Written
      cleared(gone)
    }

    "clear whatever an older backend left when a source becomes incremental" in {
      val id = synced()
      overwriteConfig(id, replaceConfig)
      edit(id, replaceConfig, incrementalConfig) shouldBe Written
      cleared(id)
    }

    "refuse an edit decided on another config than the stored one, but not one a sync came in between" in {
      val id = newSource().id
      overwriteConfig(id, incrementalConfig.copy(rowCap = Some(7)))
      edit(id, incrementalConfig, replaceConfig, clear = true) shouldBe Moved
      val current = configOf(id)
      sync(id, Vector(Vector(row(1))), Some(1 -> Vector(row(1))))
      edit(id, current, current.copy(query = "SELECT * FROM u")) shouldBe Written
    }

    "be the owner's only" in {
      val id = synced()
      edit(id, incrementalConfig, replaceConfig, clear = true, user = user2) shouldBe NotFound
      storedRows(id).size shouldBe 3
    }

    "not let an access token weaken TLS, judged on the stored config" in {
      val id     = synced()
      val token  = AuthenticatedUser(owner1, tokenId = Some(ApiTokenId(UUID.randomUUID().toString)))
      val before = rawConfig(id)
      edit(id, incrementalConfig, incrementalConfig.copy(tlsMode = SqlTlsMode.Insecure, query = "SELECT * FROM u"), clear = true, user = token) shouldBe
        TlsWeakenedByToken
      // Also when the stored mode was strengthened after the edit was decided.
      edit(id, incrementalConfig.copy(tlsMode = SqlTlsMode.Insecure), incrementalConfig.copy(tlsMode = SqlTlsMode.Insecure), user = token) shouldBe
        TlsWeakenedByToken
      rawConfig(id) shouldBe before
      storedRows(id).size shouldBe 3
    }
  }

  "the columns of a create or a query edit" should {
    def save(id: DataSourceId, readWith: SqlSourceConfig): Either[String, ColumnsWrite] =
      await(repo.saveSqlColumns(user1, id, readWith, Vector(SchemaField("other", "string")), TreeSet.empty[String], Instant.now()))

    "not be written when query, mode or column changed after they were read" in {
      val id     = synced()
      val before = storedColumns(id)
      Vector(incrementalConfig.copy(query = "SELECT * FROM u"), incrementalConfig.copy(cursorColumn = Some("at")), replaceConfig)
        .foreach(readWith => save(id, readWith).map(_.isInstanceOf[ColumnsWrite.SettingsChanged]) shouldBe Right(true))
      storedColumns(id) shouldBe before
    }

    "be merged into the stored rows' columns when the settings are still those read" in {
      val id = synced()
      save(id, incrementalConfig.copy(rowCap = Some(9))).map(_.isInstanceOf[ColumnsWrite.Stored]) shouldBe Right(true)
      storedColumns(id).map(_._1).toSet shouldBe Set("id", "other")
    }
  }

  "the whole-config write" should {
    "not put an old mode back when it read the source before a switch" in {
      val source = newSource(replaceConfig)
      val stale  = sourceAsRead(source.id)
      overwriteConfig(source.id, incrementalConfig)
      await(repo.update(stale.copy(config = stale.config.copy(rowCap = Some(5))), user1)).isRight shouldBe true
      configOf(source.id) shouldBe incrementalConfig.copy(rowCap = Some(5))
    }

    "not put an old query back on an incremental source" in {
      val id    = synced()
      val stale = sourceAsRead(id)
      overwriteConfig(id, incrementalConfig.copy(query = "SELECT * FROM u"))
      await(repo.update(stale.copy(config = stale.config.copy(rowCap = Some(5))), user1)).isRight shouldBe true
      configOf(id).query shouldBe "SELECT * FROM u"
      configOf(id).rowCap shouldBe Some(5)
      storedRows(id).size shouldBe 3
    }

    "refuse a query edit that meets another mode than it read, instead of losing it" in {
      val source = newSource(replaceConfig)
      val stale  = sourceAsRead(source.id)
      overwriteConfig(source.id, incrementalConfig)
      val edited = stale.copy(name = "new", config = stale.config.copy(query = "SELECT * FROM u"))
      await(repo.update(edited, user1)) shouldBe Left(DataSourceUpdateRefusal.SyncSettingsMoved)
      configOf(source.id) shouldBe incrementalConfig
      await(repo.findByIdOwned(source.id, user1)).map(_.name) shouldBe Some("s")
    }

    "still write the query of a `replace` source" in {
      val source = newSource(replaceConfig)
      val read   = sourceAsRead(source.id)
      await(repo.update(read.copy(config = read.config.copy(query = "SELECT * FROM u")), user1)).isRight shouldBe true
      configOf(source.id).query shouldBe "SELECT * FROM u"
    }
  }
}
