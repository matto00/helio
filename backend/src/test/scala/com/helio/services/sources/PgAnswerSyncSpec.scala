package com.helio.services.sources

import com.helio.domain.connectors._
import com.helio.domain.engine.{SourceReadLimitException, SourceReadLimits}
import com.helio.domain.model.SqlSource
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.InetAddress
import scala.concurrent.Future
import scala.concurrent.duration._
import scala.util.{Failure, Success, Try}

/** HEL-2346: a sync of a PostgreSQL source runs each statement under the read's limits and counts in the rows pool what its driver
 *  holds. The small limits are production's divided by 32. */
class PgAnswerSyncSpec extends AnyWordSpec with Matchers with SqlSyncServiceFixture {

  private val KiB = 1024L
  private val MiB = 1024L * KiB

  private val small = SqlReadCaps.engine.copy(fetchRows = 16, fetchBufferBytes = MiB, budgetBytes = 6 * MiB,
    syncPayloadChars = 64 * KiB, syncWriteBytes = MiB)
  private val PoolOf = 11 * MiB

  private def pooled(pool: WeightedReadPool): SqlRowsClaim = SqlRowsClaim(pool, () => ClaimBudget.requestDeadline(200.millis))

  /** A service whose connections are opened with the limits it reads under, as production's are. */
  private def syncing(caps: SqlReadCaps): SqlSyncService = {
    val registry = new SqlPoolRegistry(opener = (c, r, b) => SqlConnectorDriver.connect(c, r, b, caps = caps))
    new SqlSyncService(repo, resolve, (_, _) => false, registry, caps, () => Future.unit)
  }

  private def textTable(rows: Int, value: String): String = {
    val table = newTable("id int, s text")
    exec(s"INSERT INTO $table SELECT g, $value FROM generate_series(1, $rows) g")
    table
  }

  "A sync without room for what its driver holds" should {

    "answer busy and leave nothing charged" in {
      val pool   = new WeightedReadPool(2 * MiB)
      val filler = new RowsHold(pool, ClaimBudget.perClaim(5.seconds))
      await(filler.claim(512 * KiB)) shouldBe true
      // 16 rows of 60 KiB a batch, within the fetch limit; two batches are held at once, above the reserve.
      val source  = newSource(s"SELECT * FROM ${textTable(30, "repeat('x', 61440)")}", rowCap = Some(30))
      val failure = intercept[SourceReadLimitException](sync(source, syncing(small), pooled(pool)))
      failure.getMessage shouldBe named(SourceReadLimits.SourceRowsBusyMessage)
      failure.busy shouldBe true
      pool.inUse shouldBe 512 * KiB
      stored(source) shouldBe empty
      filler.close()
    }

    "answer busy for what the driver holds alone, when the kept rows and the write would fit" in {
      // One cell of 600,000 characters: about 3.5 MiB kept (the row and the texts the write will make), about 3.5 MiB held by the
      // driver. Of the pool's 11 MiB, 5.5 are left: the reserve with either fits, with both it does not.
      val caps   = small.copy(syncPayloadChars = 2 * MiB)
      val pool   = new WeightedReadPool(PoolOf)
      val filler = new RowsHold(pool, ClaimBudget.perClaim(5.seconds))
      await(filler.claim(11 * MiB / 2)) shouldBe true
      val source  = newSource("SELECT 1 AS id, repeat('x', 600000) || chr(20013) AS s", rowCap = Some(1))
      val failure = intercept[SourceReadLimitException](sync(source, syncing(caps), pooled(pool)))
      failure.getMessage shouldBe named(SourceReadLimits.SourceRowsBusyMessage)
      pool.inUse shouldBe 11 * MiB / 2
      stored(source) shouldBe empty
      filler.close()
    }

    "answer busy before it connects when the reserve itself cannot be held" in {
      val pool     = new WeightedReadPool(512 * KiB)
      val source   = newSource(s"SELECT * FROM ${textTable(1, "'a'")}")
      var resolved = 0
      val by = new SqlSyncService(repo, h => { resolved += 1; resolve(h) }, (_, _) => false, new SqlPoolRegistry(), small,
        () => Future.unit)
      intercept[SourceReadLimitException](sync(source, by, pooled(pool))).busy shouldBe true
      resolved shouldBe 0
      pool.inUse shouldBe 0L
    }
  }

  "A sync that reads on from a bound value" should {
    "read a batch larger than the driver's own lookups may return" in {
      // 500 rows of 3,000 characters a batch: over 1 MiB, which only the read's own statement may return.
      val table  = textTable(600, "repeat('x', 3000)")
      val source = newSource(s"SELECT * FROM $table", rowCap = Some(2000))
      val by     = syncing(SqlReadCaps.engine)
      sync(source, by)
      exec(s"INSERT INTO $table SELECT g, repeat('y', 3000) FROM generate_series(601, 1300) g")
      sync(source, by)
      ids(source).size shouldBe 1300
      state(source).cursor.map(_.text) shouldBe Some("1300")
    }
  }

  "The save-time probe" should {
    def probe(source: SqlSource, pool: WeightedReadPool, asked: String => Unit = _ => ()) =
      await(SqlSyncProbe(source.config, None, h => { asked(h); resolve(h) }, (_, _: InetAddress) => false, pooled(pool)))

    "pass a source that has room, and leave nothing charged" in {
      val pool = new WeightedReadPool(64 * MiB)
      probe(newSource(s"SELECT * FROM ${textTable(3, "'a'")}"), pool) shouldBe SqlSyncProbe.Passed
      pool.inUse shouldBe 0L
    }

    "answer busy before it connects when the reserve cannot be held" in {
      val pool     = new WeightedReadPool(16 * MiB)
      var resolved = 0
      probe(newSource(s"SELECT * FROM ${textTable(1, "'a'")}"), pool, _ => resolved += 1) shouldBe
        SqlSyncProbe.Unreadable(SourceReadLimits.SourceRowsBusyMessage)
      resolved shouldBe 0
      pool.inUse shouldBe 0L
    }
  }

  "The largest sync the read budget accepts" should {

    /** One sync of `query` on a new source that keeps up to `rows` rows, against a pool of `capacity`. */
    def outcome(query: String, rows: Int, capacity: Long): Try[Unit] = {
      val pool = new WeightedReadPool(capacity)
      val done = Try(sync(newSource(query, rowCap = Some(rows)), syncing(small), pooled(pool)))
      pool.inUse shouldBe 0L
      done
    }

    val budget = named(SourceReadLimits.sqlBudgetMessage(small.budgetBytes))

    /** The largest `size` up to `most` that an unbounded pool accepts: only the budget refuses it, as before this change. */
    def largest(most: Int)(query: Int => String, rows: Int => Int): Int = {
      def accepted(size: Int) = outcome(query(size), rows(size), 1024 * MiB) match {
        case Success(_)                                       => true
        case Failure(e: SourceReadLimitException) if !e.busy => e.getMessage shouldBe budget; false
        case Failure(other)                                   => throw other
      }
      var (low, high) = (1, most)
      accepted(most) shouldBe false
      while (high - low > 1) {
        val middle = (low + high) / 2
        if (accepted(middle)) low = middle else high = middle
      }
      low
    }

    def check(name: String, most: Int)(query: Int => String, rows: Int => Int) =
      s"run alone in a pool of production's share, for $name" in {
        val size = largest(most)(query, rows)
        size should be > 1
        info(s"$name: the largest accepted is $size")
        outcome(query(size), rows(size), PoolOf) shouldBe Success(())
      }

    lazy val narrow = textTable(4000, "repeat('x', 200)")
    lazy val medium = textTable(1000, "repeat('x', 20000)")
    lazy val wide = {
      val table = newTable(s"id int, ${(1 to 60).map(i => s"c$i bigint").mkString(", ")}")
      exec(s"INSERT INTO $table SELECT g, ${(1 to 60).map(i => s"g * $i").mkString(", ")} FROM generate_series(1, 2000) g")
      table
    }
    def first(table: => String): Int => String = k => s"SELECT * FROM $table WHERE id <= $k"
    def one(value: Int => String): Int => String = n => s"SELECT 1 AS id, ${value(n)} AS s"

    check("many narrow rows", 4000)(first(narrow), identity)
    check("rows of 20,000 characters", 1000)(first(medium), identity)
    check("rows of 61 number columns", 2000)(first(wide), identity)
    check("one large ASCII value", 1000000)(one(n => s"repeat('x', $n)"), _ => 1)
    check("one large value with a wide character", 1000000)(one(n => s"repeat('x', $n) || chr(20013)"), _ => 1)

    "run alone in a pool of production's share, for the largest value of wide characters the fetch limit accepts" in {
      // Three bytes a character: here the fetch limit, not the budget, is what ends the accepted sizes.
      val query = one(n => s"repeat(chr(20013), $n)")(349525)
      outcome(query, 1, 1024 * MiB) shouldBe Success(())
      outcome(query, 1, PoolOf) shouldBe Success(())
    }
  }
}
