package com.helio.domain.connectors

import com.helio.domain.engine.{SourceReadLimitException, SourceReadLimits}
import com.helio.domain.model.{DataSourceId, SqlSource, SqlSourceConfig, UserId}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.time.Instant
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext}
import scala.util.Try

/** HEL-2122: the read-only query guard decides BEFORE any rows-pool claim. Every case builds its own small pool held full by a filler claim, so a read that
 *  claims waits (and is observable as `waiting == 1` / a busy refusal after the budget). A guard-refused query must return the guard's own message at
 *  once, with no waiter ever queued on the pool; an accepted query keeps today's claim-then-busy behaviour. No case connects: the host is never reached. */
class SqlGuardBeforeClaimSpec extends AnyWordSpec with Matchers {

  private implicit val ec: ExecutionContext = ExecutionContext.global
  private val KiB     = 1024L
  private val Budget  = 4.seconds
  private val Busy    = SourceReadLimits.SourceRowsBusyMessage
  private val Refused = "DELETE FROM t"
  private val Accepted = "SELECT 1"

  private def cfg(query: String): SqlSourceConfig = SqlSourceConfig("postgresql", "localhost", 1, "db", "u", "p", query)
  private def source(query: String): SqlSource =
    SqlSource(DataSourceId("s"), "orders", UserId("00000000-0000-0000-0000-000000000001"), Instant.now(), Instant.now(), cfg(query))

  private final class Full {
    val pool: WeightedReadPool = new WeightedReadPool(64 * KiB)
    private val filler          = new RowsHold(pool, ClaimBudget.perClaim(30.seconds))
    require(Await.result(filler.claim(64 * KiB), 5.seconds), "the filler could not take the pool")
    def claim: SqlRowsClaim = SqlRowsClaim(pool, () => ClaimBudget.requestDeadline(Budget))
    def release(): Unit     = filler.close()
    def assertUntouched(): Unit = { pool.waiting shouldBe 0; pool.inUse shouldBe 64 * KiB }
  }

  private def guardMessage(query: String): String = ReadOnlySqlGuard.check(query, "postgresql").left.getOrElse(fail(s"expected the guard to refuse: $query"))

  private def timed[T](body: => T): (T, Double) = { val t0 = System.nanoTime(); val r = body; (r, (System.nanoTime() - t0) / 1e6) }

  "A guard-refused query against a full rows pool" should {
    "(a) execute: return the guard's message promptly and take no claim" in {
      val full = new Full
      try {
        val (r, ms) = timed(Await.result(SqlConnectorDriver.execute(cfg(Refused), 10, claim = full.claim), 10.seconds))
        r shouldBe Left(guardMessage(Refused))
        r should not be Left(Busy)
        ms should be < Budget.toMillis / 2.0
        full.assertUntouched()
      } finally full.release()
    }

    "(b) executePooled (postgresql): return the guard's message promptly and take no claim" in {
      val full = new Full
      try {
        val (r, ms) = timed(Await.result(SqlConnectorDriver.executePooled(source(Refused), 10, claim = full.claim), 10.seconds))
        r shouldBe Left(guardMessage(Refused))
        ms should be < Budget.toMillis / 2.0
        full.assertUntouched()
      } finally full.release()
    }

    "(c) fetchPooled on an UNCLAIMED hold (sample / secondary): return the guard's message, not a busy failure, hold nothing" in {
      val full = new Full
      val hold = new RowsHold(full.pool, ClaimBudget.requestDeadline(Budget))
      try {
        val (r, ms) = timed(Try(Await.result(SqlConnectorDriver.fetchPooled(source(Refused), 10, rowsHold = hold), 10.seconds)))
        r.recover { case e: SourceReadLimitException => fail(s"a busy refusal (busy=${e.busy}): ${e.getMessage}") }.get shouldBe Left(guardMessage(Refused))
        ms should be < Budget.toMillis / 2.0
        hold.heldBytes shouldBe 0L
        full.assertUntouched()
      } finally { hold.close(); full.release() }
    }

    "(f) a throwing guard (null query): answer the generic failure promptly and take no claim" in {
      val full = new Full
      try {
        val (r, ms) = timed(Await.result(SqlConnectorDriver.execute(cfg(null), 10, claim = full.claim), 10.seconds))
        r shouldBe Left("SQL execution failed")
        ms should be < Budget.toMillis / 2.0
        full.assertUntouched()
      } finally full.release()
    }
  }

  "CONTROL: an accepted query against a full rows pool" should {
    "(d) still wait out the budget and end with the busy message" in {
      val full = new Full
      try {
        val (r, ms) = timed(Await.result(SqlConnectorDriver.execute(cfg(Accepted), 10, claim = SqlRowsClaim(full.pool, () => ClaimBudget.requestDeadline(1.second))), 10.seconds))
        r shouldBe Left(Busy)
        ms should be >= 900.0
        full.assertUntouched()
      } finally full.release()
    }
  }

  "PARITY: the same refused query against an EMPTY pool" should {
    "(e) return the same Left as against a full pool" in {
      val empty = SqlRowsClaim(new WeightedReadPool(64 * KiB), () => ClaimBudget.requestDeadline(Budget))
      val onEmpty = Await.result(SqlConnectorDriver.execute(cfg(Refused), 10, claim = empty), 10.seconds)
      val full    = new Full
      try Await.result(SqlConnectorDriver.execute(cfg(Refused), 10, claim = full.claim), 10.seconds) shouldBe onEmpty
      finally full.release()
      onEmpty shouldBe Left(guardMessage(Refused))
    }
  }
}
