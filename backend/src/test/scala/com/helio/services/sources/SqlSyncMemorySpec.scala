package com.helio.services.sources

import com.helio.domain.connectors._
import com.helio.domain.engine.{SourceReadLimitException, SourceReadLimits}
import com.helio.domain.model.SqlSource
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import scala.concurrent.Future
import scala.concurrent.duration._

/** HEL-2279: a sync counts everything it keeps, against its read's budget and the rows pool, before it keeps it, and a sync too
 *  large changes nothing. Every limit here is a few KiB or MiB. */
class SqlSyncMemorySpec extends AnyWordSpec with Matchers with SqlSyncServiceFixture {

  private val KiB = 1024L
  private val MiB = 1024L * 1024L

  private val WriteBytes = 10 * MiB

  /** A driver reserve of 64 KiB and `rows` bytes of budget beside it; the write's own bytes are far more than both, so what the
   *  pool holds while a sync writes is exactly what the sync charged. */
  private def caps(rows: Long): SqlReadCaps =
    SqlReadCaps.engine.copy(fetchBufferBytes = 64 * KiB, budgetBytes = 64 * KiB + rows, syncWriteBytes = WriteBytes)

  private def pooled(pool: WeightedReadPool): SqlRowsClaim = SqlRowsClaim(pool, () => ClaimBudget.requestDeadline(200.millis))

  private def newPool(bytes: Long = 64 * MiB) = new WeightedReadPool(bytes)

  private def texts(rows: Int, length: Int, from: Int = 1): String =
    s"INSERT INTO %s SELECT g, repeat('x', $length) FROM generate_series($from, ${from + rows - 1}) g"

  private def textTable(rows: Int, length: Int): String = {
    val table = newTable("id int, s text")
    exec(texts(rows, length).format(table))
    table
  }

  private def setRowCap(source: SqlSource, rowCap: Int): Unit = {
    await(helioDb.run(sqlu"""UPDATE data_sources SET config = jsonb_set(config, '{rowCap}', to_jsonb($rowCap))
                             WHERE id = ${source.id.value}"""))
    ()
  }

  private def columns(source: SqlSource): Vector[String] =
    await(helioDb.run(sql"SELECT inferred_schema::text FROM data_sources WHERE id = ${source.id.value}".as[String]))

  /** The stored rows, the last value and every counter, the columns and the payloads. The digest by value, not by reference. */
  private def everything(source: SqlSource) = {
    val now = state(source)
    (stored(source), now.copy(config = source.config, cursorDigest = None), now.cursorDigest.map(_.toVector), columns(source),
      payloads(source))
  }

  private def overBudget(bytes: Long): String = named(SourceReadLimits.sqlBudgetMessage(bytes))

  "a sync" should {
    // Per row: the row and its two cells (256 + 200 + 150), the cursor value (200 + its one byte), and the two texts of the row
    // (3 x 42 characters, and 64 for its number).
    val perRow = 256L + 200L + (144L + 2 * 3) + 201L + (3 * 42L + 64L)

    "charge exactly what it keeps and the write's own bytes, and hand all of it back" in {
      val pool   = newPool()
      val source = newSource(s"SELECT * FROM ${textTable(3, 3)}")
      var held   = 0L
      sync(source, service(caps = caps(32 * KiB), beforeWrite = () => { held = pool.inUse; Future.unit }), pooled(pool))
      held shouldBe WriteBytes + 3 * perRow
      pool.inUse shouldBe 0L
      ids(source) shouldBe Vector(1, 2, 3)
    }

    "hand all of it back when the write fails, and when another sync overtook it" in {
      val pool   = newPool()
      val source = newSource(s"SELECT * FROM ${textTable(3, 3)}")
      val claim  = pooled(pool)
      an[IllegalStateException] should be thrownBy
        sync(source, service(caps = caps(32 * KiB), beforeWrite = () => Future.failed(new IllegalStateException("no write"))), claim)
      pool.inUse shouldBe 0L

      var tries = 0
      sync(source, service(caps = caps(32 * KiB), beforeWrite = () => {
        tries += 1
        if (tries == 1) service().sync(source, SqlRowsClaim.default) else Future.unit
      }), claim)
      tries shouldBe 2
      pool.inUse shouldBe 0L
    }

    "not write at all when the pool cannot take the write's bytes" in {
      val pool   = newPool(WriteBytes)
      val source = newSource(s"SELECT * FROM ${textTable(3, 3)}")
      var wrote  = false
      val refused = intercept[SourceReadLimitException](
        sync(source, service(caps = caps(32 * KiB), beforeWrite = () => { wrote = true; Future.unit }), pooled(pool)))
      refused.getMessage shouldBe named(SourceReadLimits.SourceRowsBusyMessage)
      refused.busy shouldBe true
      wrote shouldBe false
      state(source).lastSyncedAt shouldBe None
      pool.inUse shouldBe 0L
    }

    "claim the write's bytes before it reads, where they are more than the driver's reserve" in {
      val pool = newPool(20 * MiB)
      pool.tryGrow(15 * MiB) shouldBe true
      // A table that is not there: a sync that got as far as reading would say so.
      val source = newSource("SELECT id FROM no_such_table")
      intercept[SourceReadLimitException](sync(source, service(caps = caps(32 * KiB)), pooled(pool))).getMessage shouldBe
        named(SourceReadLimits.SourceRowsBusyMessage)
      pool.inUse shouldBe 15 * MiB
    }

    "count a long cursor value at its own size" in {
      val table = newTable("id numeric, s int")
      exec(s"INSERT INTO $table SELECT ('0.' || repeat('1', 2000) || g::text)::numeric, g FROM generate_series(1, 5) g")
      val source = newSource(s"SELECT * FROM $table")
      val pool   = newPool()
      refusal(source, service(caps = caps(8 * KiB))) shouldBe overBudget(72 * KiB)
      state(source).lastSyncedAt shouldBe None
      sync(source, service(caps = caps(32 * KiB)), pooled(pool))
      stored(source) should have size 5
      pool.inUse shouldBe 0L
    }

    "refuse a sync too large for it, change nothing, and sync again once the row cap is lower" in {
      val table  = textTable(2, 1000)
      val source = newSource(s"SELECT * FROM $table", rowCap = Some(50))
      val pool   = newPool()
      val by     = service(caps = caps(24 * KiB))
      sync(source, by, pooled(pool))
      val before = everything(source)
      // The texts of these rows fit the budget only if what is written from them is not counted.
      exec(texts(5, 1000, from = 3).format(table))
      intercept[SourceReadLimitException](sync(source, by, pooled(pool))).getMessage shouldBe overBudget(88 * KiB)
      everything(source) shouldBe before
      pool.inUse shouldBe 0L

      setRowCap(source, 2)
      sync(source, by, pooled(pool))
      // Read on from the last value, two new rows at a time.
      ids(source) shouldBe Vector(1, 2, 3)
      state(source).syncVersion shouldBe before._2.syncVersion + 1
      pool.inUse shouldBe 0L
    }
  }
}
