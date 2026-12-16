package com.helio.api.routes.auth

import com.helio.api._
import com.helio.testkit.{HelioRouteTest, RecordingEmailSender}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._

import java.sql.Connection

/** HEL-1716 D13 (AC2): the request's answer waits for nothing about the account. Every stage that depends on the account is held
 *  while the five kinds of address are requested: the database (a second connection holds `LOCK TABLE users IN ACCESS EXCLUSIVE
 *  MODE`, which blocks every read of `users`, so the lookup, the branch choice and the token issue all stall), and the sender (it
 *  never answers). The answers must still arrive, promptly and alike.
 *
 *  Recorded mutations (each makes this spec red; see the evidence directory): await the lookup only; await the issue only; await
 *  the send only. */
class PasswordResetTimingSpec extends AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with PasswordResetRoutesSupport {

  private val Addresses = Seq("t-known@example.test", "t-unverified@example.test", "t-google@example.test", "t-limited@example.test", "t-nobody@example.test")
  private val Bound     = 3000L

  /** Longer than `Bound`, so a route that waited for the send (until its own deadline) would be caught by the bound. */
  override protected def deadlineMillis: Long = 8000L

  private def seedFiveKinds(): Unit = {
    resetCleanDb()
    verifiedAccount("t-known@example.test")
    register("t-unverified@example.test"); settle()
    googleAccount("t-google@example.test")
    verifiedAccount("t-limited@example.test")
    requestReset("t-limited@example.test"); settle() // the account is now inside its 60 s gap
    sender.reset()
  }

  private def timedAnswers(): Seq[(Answer, Long)] =
    Addresses.map { a =>
      val t0 = System.nanoTime()
      val r  = requestReset(a)
      (r, (System.nanoTime() - t0) / 1000000L)
    }

  private def assertAlikeAndPrompt(results: Seq[(Answer, Long)]): Unit = {
    results.map(_._1.status).distinct shouldBe Seq(202)
    results.map(_._1).distinct should have size 1
    results.foreach { case (_, ms) => ms should be < Bound }
  }

  "A reset request" should {
    "be answered alike and promptly for all five kinds of address while every read of the accounts table is blocked" in {
      seedFiveKinds()
      val holder: Connection = embeddedPostgres.getPostgresDatabase.getConnection
      try {
        holder.setAutoCommit(false)
        holder.createStatement().execute("LOCK TABLE users IN ACCESS EXCLUSIVE MODE")
        assertAlikeAndPrompt(timedAnswers())
      } finally {
        holder.rollback()
        holder.close()
      }
      Thread.sleep(1500) // let the stalled jobs finish before the next case truncates
    }

    "be answered alike and promptly for all five kinds of address while the sender never answers" in {
      seedFiveKinds()
      await(db.run(sqlu"UPDATE email_link_tokens SET created_at = created_at - interval '2 minutes' WHERE purpose = 'verify_email'"))
      sender.behavior = RecordingEmailSender.Never
      assertAlikeAndPrompt(timedAnswers())
      settle()
      sender.behavior = RecordingEmailSender.Accept
    }
  }
}
