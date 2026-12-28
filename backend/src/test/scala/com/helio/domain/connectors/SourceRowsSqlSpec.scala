package com.helio.domain.connectors

import com.helio.domain.engine.{SourceReadLimitException, SourceReadLimits}
import com.helio.domain.model.{DataSourceId, SqlSource, SqlSourceConfig, UserId}
import com.helio.services.sources.ContentSourceSupport
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.SqlTestTls
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.InetAddress
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.util.{Failure, Success, Try}

/** HEL-1987 task 2.3: a SQL read against the rows pool (design D2, D3, standing constraint C1), on real embedded PostgreSQL with an injected small
 *  pool and small caps. */
class SourceRowsSqlSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private implicit val ec: ExecutionContext = ExecutionContext.global
  private var pg: EmbeddedPostgres          = _
  override def beforeAll(): Unit = pg = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder())
  override def afterAll(): Unit  = pg.close()

  private val admitLocalhost: (String, InetAddress) => Boolean =
    (host, addr) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr)

  private def config(q: String) = SqlTestTls.insecure(SqlSourceConfig("postgresql", "localhost", pg.getPort, "postgres", "postgres", "postgres", q))
  private def source(q: String)  = SqlSource(DataSourceId("s-hel1987"), "orders", UserId("u"), Instant.now(), Instant.now(), config(q))
  private def await[T](f: Future[T]): T = Await.result(f, 60.seconds)

  private val KiB   = 1024L
  /** A 256 KiB driver reserve, 10-row batches and a 1,000 KiB budget keep every figure small. */
  private val caps  = SqlReadCaps.default.copy(fetchRows = 10, fetchBufferBytes = 256 * KiB, budgetBytes = 1000 * KiB)
  private val Wide  = "select g, repeat('y', 4000) as t from generate_series(1, 20) g order by g" // est about 8.4 KiB per row: over the 7.1 KiB claim per row
  private val Narrow = "select g from generate_series(1, 5) g order by g"

  private def hold(capacity: Long, wait: FiniteDuration = 400.millis) = {
    val pool = new WeightedReadPool(capacity)
    (pool, new RowsHold(pool, ClaimBudget.perClaim(wait)))
  }

  "A SQL read against the rows pool" should {
    "take its claim before it acquires a connection, and wait then fail busy holding none when the pool is full" in {
      val pool   = new WeightedReadPool(200 * KiB)
      val filler = new RowsHold(pool, ClaimBudget.perClaim(5.seconds))
      Await.result(filler.claim(200 * KiB), 3.seconds) shouldBe true
      val resolves = new AtomicInteger(0)
      val resolve  = (h: String) => { resolves.incrementAndGet(); ContentSourceSupport.defaultResolveHost(h) }
      val t0       = System.nanoTime()
      val r        = await(SqlConnectorDriver.execute(config(Narrow), 5, resolve, admitLocalhost, caps, new RowsHold(pool, ClaimBudget.perClaim(400.millis))))
      r shouldBe Left(SourceReadLimits.SourceRowsBusyMessage)
      ((System.nanoTime() - t0) / 1e6) should be >= 300.0
      resolves.get shouldBe 0 // the egress check of a connection attempt never ran: no connection was acquired while waiting
      filler.close(); pool.inUse shouldBe 0L
    }

    "make growth past the claim non-waiting: a refused grow fails busy at once and the pool is clean" in {
      // claim = 256 KiB reserve + 20 rows x 7.1 KiB = about 398 KiB; the wide rows need about 256 + 168 = 424 KiB: a 410 KiB pool grants the claim but not the growth
      val (pool, h) = hold(410 * KiB)
      val t0        = System.nanoTime()
      val r         = await(SqlConnectorDriver.execute(config(Wide), 20, resolveHost = ContentSourceSupport.defaultResolveHost, isBlocked = admitLocalhost, caps = caps.copy(budgetBytes = 4000 * KiB), rows = h))
      r shouldBe Left(SourceReadLimits.SourceRowsBusyMessage)
      ((System.nanoTime() - t0) / 1e6) should be < 5000.0
      h.close(); pool.inUse shouldBe 0L; pool.waiting shouldBe 0
    }

    "report a refused grow of a saved source as a busy SourceReadLimitException naming the source" in {
      val (pool, h) = hold(410 * KiB)
      val reg      = new SqlPoolRegistry(opener = (c, r, b) => SqlConnectorDriver.connect(c, r, b, caps = caps))
      val outcome   = Try(await(SqlConnectorDriver.fetchPooled(source(Wide), 20, isBlocked = admitLocalhost, registry = reg, caps = caps.copy(budgetBytes = 4000 * KiB), rowsHold = h)))
      outcome match {
        case Failure(e: SourceReadLimitException) =>
          e.busy shouldBe true
          e.getMessage should include(SourceReadLimits.SourceRowsBusyMessage)
          e.getMessage should include("orders")
        case other => fail(s"expected a busy SourceReadLimitException, got $other")
      }
      h.close(); pool.inUse shouldBe 0L
    }

    "still refuse over the per-read budget with the budget message, never busy" in {
      val (pool, h) = hold(10000 * KiB)
      // 200 rows of about 8.4 KiB are about 1,680 KiB of estimate: over the 1,000 KiB budget while the pool (10,000 KiB) has room: the budget message wins
      val over = await(SqlConnectorDriver.execute(config("select g, repeat('y', 4000) as t from generate_series(1, 200) g order by g"), 200, isBlocked = admitLocalhost, caps = caps, rows = h))
      over shouldBe Left(SourceReadLimits.sqlBudgetMessage(caps.budgetBytes))
      h.close(); pool.inUse shouldBe 0L
    }

    "shrink its claim to the estimate at the end of the read and hold it until the unit closes" in {
      val (pool, h) = hold(10000 * KiB)
      val rows      = await(SqlConnectorDriver.execute(config(Narrow), 5, isBlocked = admitLocalhost, caps = caps, rows = h)).getOrElse(fail("read failed"))
      rows.size shouldBe 5
      val held = pool.inUse
      held should be > 0L
      held should be < 64 * KiB // the 64 KiB reserve and the unused claim are gone, only the estimate of five narrow rows remains
      h.close(); pool.inUse shouldBe 0L
    }

    "release a standalone unit's rows when the read ends" in {
      val before = SourceRowsPool.shared.inUse
      await(SqlConnectorDriver.execute(config(Narrow), 5, isBlocked = admitLocalhost)).isRight shouldBe true
      SourceRowsPool.shared.inUse shouldBe before
    }
  }

  private def unused(t: Try[_]): Unit = t match { case Success(_) | Failure(_) => () }
}
