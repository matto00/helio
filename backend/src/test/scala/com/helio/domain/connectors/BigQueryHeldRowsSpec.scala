package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-2211: `BigQueryHeldRows` on its own: what a closed holder refuses, and which refusal wins when both limits are passed. */
class BigQueryHeldRowsSpec extends AnyWordSpec with Matchers {

  private val fields = Vector(BqField("a", "STRING", "NULLABLE", Vector.empty))
  private def raw(chars: Int): JsValue = JsObject("f" -> JsArray(JsObject("v" -> JsString("x" * chars))))
  private def account(poolBytes: Long): RowsAccount = new RowsHold(new WeightedReadPool(poolBytes), ClaimBudget.request()).open(0L)

  "a closed holder" should {
    "refuse a schema and rows, hold nothing and charge nothing more" in {
      val acct = account(1000000L)
      val held = new BigQueryHeldRows(acct, 1000000L, 10)
      held.useSchema(fields) shouldBe Right(())
      held.add(Vector(raw(10))) shouldBe Right(())
      held.size shouldBe 1
      val charged = acct.charged
      held.close()
      held.size shouldBe 0
      held.add(Vector(raw(10))) shouldBe Left(ReadReservations.ClosedMessage)
      new BigQueryHeldRows(acct, 1000000L, 10).tap(_.close()).useSchema(fields) shouldBe Left(ReadReservations.ClosedMessage)
      held.snapshot shouldBe empty
      acct.charged shouldBe charged
    }
  }

  "a row over both the total limit and the pool" should {
    "be refused with the total-size message, not the busy message" in {
      val held = new BigQueryHeldRows(account(1000L), 1000L, 10)
      held.useSchema(fields) shouldBe Right(()) // the schema (about 240 B) fits both
      held.add(Vector(raw(5000))) shouldBe Left(SourceReadLimits.BigQueryTotalMessage)
    }

    "be refused busy when only the pool is passed" in {
      val held = new BigQueryHeldRows(account(1000L), 1000000L, 10)
      held.useSchema(fields) shouldBe Right(())
      held.add(Vector(raw(5000))) shouldBe Left(SourceReadLimits.SourceRowsBusyMessage)
    }
  }

  private implicit class Tap[A](a: A) { def tap(f: A => Unit): A = { f(a); a } }
}
