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
import java.sql.Connection
import java.time.Instant
import java.util.Locale
import scala.collection.mutable.ArrayBuffer
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-1963 against real embedded PostgreSQL with injected (small) limits: the fetch limit, the per-read budget, the connection after a
 *  refusal, the entry points' failure mapping (D5) and the whole-read deadline (D2a). The default limits are exercised once (W3, a 100 MiB
 *  value, on a pooled source through a registry built with its DEFAULT opener, which proves the pooled path carries `maxResultBuffer`). */
class SqlReadLimitSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private implicit val ec: ExecutionContext = ExecutionContext.global
  private var pg: EmbeddedPostgres = _
  private var locale: Locale       = _

  override def beforeAll(): Unit = {
    locale = Locale.getDefault; Locale.setDefault(Locale.ENGLISH) // pgjdbc translates its messages through GT.tr (design D5)
    pg = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder())
  }
  override def afterAll(): Unit = { pg.close(); Locale.setDefault(locale) }

  private val admitLocalhost: (String, InetAddress) => Boolean =
    (host, addr) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr)

  private def config(query: String) = SqlTestTls.insecure(SqlSourceConfig("postgresql", "localhost", pg.getPort, "postgres", "postgres", "postgres", query))
  private def source(query: String) =
    SqlSource(DataSourceId("s-hel1963"), "orders", UserId("u-hel1963"), Instant.now(), Instant.now(), config(query))
  private def await[T](f: Future[T]): T = Await.result(f, 60.seconds)

  private val MiB   = 1024L * 1024L
  private val small = SqlReadCaps.default.copy(fetchBufferBytes = MiB)

  /** A registry whose opener builds connections with the injected caps and remembers them, so a spec can see what became of each. */
  private final class Recording(caps: SqlReadCaps) {
    val made = ArrayBuffer.empty[Connection]
    val registry = new SqlPoolRegistry(opener = (c, r, b) => { val conn = SqlConnectorDriver.connect(c, r, b, caps = caps); made.synchronized(made += conn); conn })
  }

  private def pooled(q: String, caps: SqlReadCaps, rec: Recording, maxRows: Int = 100000) =
    await(SqlConnectorDriver.executePooled(source(q), maxRows, isBlocked = admitLocalhost, registry = rec.registry, caps = caps)).map(_.size)

  private def unpooled(q: String, caps: SqlReadCaps, maxRows: Int = 100000) =
    await(SqlConnectorDriver.execute(config(q), maxRows, isBlocked = admitLocalhost, caps = caps)).map(_.size)

  private val OneValue   = "select repeat('x', 2000000) as t"                                     // one 2 MB value over a 1 MiB fetch limit (W3, small)
  private val ManyMedium = "select g, repeat('y', 8192) as t from generate_series(1, 200) g order by g" // 1.6 MiB in one batch of 200 rows (W6, small)
  private val OverBudget = "select g, repeat('z', 1000) as t from generate_series(1, 10000) g order by g"
  private val Dropped   = "select g, case when g = 501 then (select pg_terminate_backend(pg_backend_pid())::text) else 'x' end as t from generate_series(1, 1000) g order by g"

  "The PostgreSQL fetch limit" should {
    "refuse a single value over the limit with the curated message and no driver text" in {
      val msg = SourceReadLimits.sqlPostgresFetchMessage(MiB)
      unpooled(OneValue, small) shouldBe Left(msg)
      msg should not include "maxResultBuffer"
      msg should not include "Received"
    }

    "refuse many medium rows over one batch with the batch message, which does not say a row" in {
      val Left(msg) = unpooled(ManyMedium, small)
      msg shouldBe SourceReadLimits.sqlPostgresFetchMessage(MiB)
      msg should not include "a row"
      unpooled("select g, repeat('y', 8192) as t from generate_series(1, 100) g order by g", small) shouldBe Right(100)
    }

    "not count a connection dropped mid-read as a limit refusal" in {
      unpooled(Dropped, SqlReadCaps.default) shouldBe Left("SQL execution failed")
      pooled(Dropped, SqlReadCaps.default, new Recording(SqlReadCaps.default)) shouldBe Left("SQL execution failed")
    }

    "refuse a 100 MiB value on a pooled source built with the default opener and the default limits (W3)" in {
      val failure = intercept[SourceReadLimitException] {
        await(SqlConnectorDriver.fetchPooled(source("select 1 as id, repeat(md5('w3'), 3276800) as t"), 10, isBlocked = admitLocalhost, registry = new SqlPoolRegistry()))
      }
      failure.getMessage shouldBe s"""Source "orders": ${SourceReadLimits.sqlPostgresFetchMessage(SourceReadLimits.SqlFetchBufferBytes)}"""
    }
  }

  "The per-read budget" should {
    "refuse a read whose estimate passes the budget with the curated budget message" in {
      val caps = SqlReadCaps.default.copy(fetchBufferBytes = MiB, budgetBytes = 3 * MiB)
      unpooled(OverBudget, caps) shouldBe Left(SourceReadLimits.sqlBudgetMessage(3 * MiB))
    }
  }

  "A pooled source after a refusal" should {
    val budgetCaps = SqlReadCaps.default.copy(fetchBufferBytes = MiB, budgetBytes = 3 * MiB)
    Seq(("the fetch limit", OneValue, small), ("the per-read budget", OverBudget, budgetCaps)).foreach { case (what, query, caps) =>
      s"close the refused connection after $what and read again on a fresh one" in {
        val rec = new Recording(caps)
        pooled(query, caps, rec).isLeft shouldBe true
        rec.made.size shouldBe 1
        rec.made.head.isClosed shouldBe true
        pooled("select 7 as v", caps, rec) shouldBe Right(1)
        rec.made.size shouldBe 2
        rec.made(1).isClosed shouldBe false
      }
    }
  }

  "The entry points (D5)" should {
    "fail fetchPooled with a SourceReadLimitException that names the source, and return Left from every other entry point" in {
      val msg = SourceReadLimits.sqlPostgresFetchMessage(MiB)
      val rec = new Recording(small)
      val failure = intercept[SourceReadLimitException](await(SqlConnectorDriver.fetchPooled(source(OneValue), 100, isBlocked = admitLocalhost, registry = rec.registry, caps = small)))
      failure.getMessage shouldBe s"""Source "orders": $msg"""
      pooled(OneValue, small, new Recording(small)) shouldBe Left(msg)
      // `fetch` and the config-based `inferSchema` override the connector trait and take no caps: they run on the default limits (a 100 MiB value).
      val huge = config("select repeat(md5('w3'), 3276800) as t")
      val hugeMsg = SourceReadLimits.sqlPostgresFetchMessage(SourceReadLimits.SqlFetchBufferBytes)
      await(SqlConnectorDriver.fetch(huge, 100, null, isBlocked = admitLocalhost)) shouldBe Left(hugeMsg)
      await(SqlConnectorDriver.inferSchema(huge, null, isBlocked = admitLocalhost)).left.map(identity) shouldBe Left(hugeMsg)
    }

    "poison a pooled connection for a limit refusal and for a deadline, and not for another failure" in {
      SqlPooledAccess.poisonsConnection(SqlReadLimitException("x")) shouldBe true
      SqlPooledAccess.poisonsConnection(SqlReadDeadlineException(30)) shouldBe true
      SqlPooledAccess.poisonsConnection(new RuntimeException("x")) shouldBe false
    }
  }

  "The whole-read deadline (D2a)" should {
    val deadline = SqlReadCaps.default.copy(deadline = 2.seconds)
    val Slow    = "select g, (select 1 from pg_sleep(0.001 + g * 0)) as s from generate_series(1, 6000) g"
    val Stalled = "select g, (select 1 from pg_sleep(case when g = 501 then 15 else 0 end)) as s from generate_series(1, 1000) g"

    "fail a slow stream whose every batch is inside the deadline at about the deadline, with the generic message, and discard the connection" in {
      val rec   = new Recording(deadline)
      val start = System.nanoTime()
      pooled(Slow, deadline, rec) shouldBe Left("SQL execution failed")
      ((System.nanoTime() - start) / 1e9) should (be >= 1.5 and be < 6.0)
      rec.made.head.isClosed shouldBe true
    }

    "fail a later fetch that stalls past the deadline at about the deadline through the scheduled abort" in {
      val rec   = new Recording(deadline)
      val start = System.nanoTime()
      pooled(Stalled, deadline, rec) shouldBe Left("SQL execution failed")
      ((System.nanoTime() - start) / 1e9) should (be >= 1.5 and be < 5.0)
      rec.made.head.isClosed shouldBe true
    }

    "return Left(\"SQL execution failed\") from fetchPooled for a deadline, never a SourceReadLimitException" in {
      val rec = new Recording(deadline)
      await(SqlConnectorDriver.fetchPooled(source(Stalled), 1000, isBlocked = admitLocalhost, registry = rec.registry, caps = deadline)) shouldBe Left("SQL execution failed")
    }
  }
}
