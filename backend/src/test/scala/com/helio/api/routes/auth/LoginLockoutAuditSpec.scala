package com.helio.api.routes.auth

import com.helio.api._
import com.helio.services.auth.LoginThrottle
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.{AuditRowAssertions, JsonLogCapture}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._

/** HEL-499 D5 (4.5): `auth.login.failed` per failure, exactly one `auth.lockout`, and logs that mask the address.
 *  HEL-562 D17: no stored row holds the typed address, its parts or a hash of it. Every case types its own address. */
class LoginLockoutAuditSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with LoginLockoutRoutesSupport
    with AuditRowAssertions {

  private def userId(email: String): String =
    await(db.run(sql"SELECT id::text FROM users WHERE lower(email) = lower($email)".as[String].head))

  /** The rows of `attempts` wrong passwords on `typed`. */
  private def failing(typed: String, attempts: Int, expected: Int) =
    auditRowsWrittenBy(db, expected)((1 to attempts).foreach(_ => login(typed, "wrong-password")._1 shouldBe 401))

  /** `body`, during which the account's password changes: the row is held `FOR UPDATE` (as a password reset holds it), and
   *  the hash is replaced only once the sign-in, its password already verified, is waiting for that row. */
  private def whilePasswordChanges(id: String)(body: => Unit): Unit = {
    val reset = db.source.createConnection()
    reset.setAutoCommit(false)
    val statement = reset.createStatement()
    statement.execute(s"SELECT 1 FROM users WHERE id = '$id' FOR UPDATE")
    val change = new Thread(() => {
      val deadline = System.nanoTime() + 5000000000L
      while (await(db.run(sql"SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'".as[Int].head)) == 0 && System.nanoTime() < deadline)
        Thread.sleep(10)
      statement.execute(s"UPDATE users SET password_hash = 'changed' WHERE id = '$id'")
      reset.commit()
    })
    change.start()
    try body
    finally { change.join(); reset.close() }
  }

  "a failed password sign-in" should {

    "record the account and wrong_password, and no address" in {
      cleanDb()
      registerAndLogin("zylka@qorvex-one.test")
      val id   = userId("zylka@qorvex-one.test")
      val rows = failing("  Zylka@Qorvex-One.test ", 1, 1)
      rows.map(outcome) shouldBe Vector(s"auth.login.failed wrong_password $id")
      holdNothingOfAddress(rows, "  Zylka@Qorvex-One.test ")
    }

    "record not_completed when the password was right but no session could be made" in {
      cleanDb()
      registerAndLogin("racer@qorvex-seven.test")
      val id   = userId("racer@qorvex-seven.test")
      val rows = auditRowsWrittenBy(db, 1)(whilePasswordChanges(id)(login("racer@qorvex-seven.test", "password123")._1 shouldBe 401))
      rows.map(outcome) shouldBe Vector(s"auth.login.failed not_completed $id")
      holdNothingOfAddress(rows, "racer@qorvex-seven.test")
    }

    "record no_password for a Google-only account" in {
      cleanDb()
      await(db.run(sqlu"INSERT INTO users (id, email, google_id) VALUES (gen_random_uuid(), 'mxbrt@qorvex-two.test', 'sub-mxbrt')"))
      val id   = userId("mxbrt@qorvex-two.test")
      val rows = failing("mxbrt@qorvex-two.test", 1, 1)
      rows.map(outcome) shouldBe Vector(s"auth.login.failed no_password $id")
      holdNothingOfAddress(rows, "mxbrt@qorvex-two.test")
    }

    "record unknown_address and nobody for an address without an account" in {
      cleanDb()
      val rows = failing("vkzpo@qorvex-three.test", 1, 1)
      rows.map(outcome) shouldBe Vector("auth.login.failed unknown_address -")
      holdNothingOfAddress(rows, "vkzpo@qorvex-three.test")
    }
  }

  "the 5th failed login for an email" should {

    "write one auth.lockout audit event for the account, after 5 auth.login.failed, and a masked WARN" in {
      cleanDb()
      registerAndLogin("qwyjibo@qorvex-four.test")
      val id = userId("qwyjibo@qorvex-four.test")
      JsonLogCapture.withCapture(classOf[LoginThrottle].getName) { captured =>
        val rows = failing("qwyjibo@qorvex-four.test", 5, 6)
        // a refused attempt writes no audit row
        auditRowsWrittenBy(db, 0)(login("qwyjibo@qorvex-four.test", "wrong-password")._1 shouldBe 429) shouldBe empty
        rows.map(outcome).sorted shouldBe
          s"auth.lockout wrong_password $id" +: Vector.fill(5)(s"auth.login.failed wrong_password $id")
        holdNothingOfAddress(rows, "qwyjibo@qorvex-four.test")

        val out = captured()
        out should include("q***@qorvex-four.test")
        out should not include "qwyjibo@qorvex-four.test"
        out should not include "wrong-password"
      }
    }

    "write the lockout for an unknown email too" in {
      cleanDb()
      val rows = failing("ghost@qorvex-five.test", 5, 6)
      rows.map(outcome).sorted shouldBe
        "auth.lockout unknown_address -" +: Vector.fill(5)("auth.login.failed unknown_address -")
      holdNothingOfAddress(rows, "ghost@qorvex-five.test")
    }

    "write the lockout for the account when failed mfa/verify codes reach the maximum" in {
      cleanDb()
      val token = registerAndLogin("factor@qorvex-six.test")
      enableMfa(token)
      val id        = userId("factor@qorvex-six.test")
      val challenge = challengeFor("factor@qorvex-six.test")
      val rows      = auditRowsWrittenBy(db, 6)((1 to 5).foreach(_ => verify(challenge, "000000")._1 shouldBe 401))
      // The MFA failure rows say why as well.
      rows.map(outcome).sorted shouldBe s"auth.lockout wrong_code $id" +: Vector.fill(5)(s"auth.login.failed wrong_code $id")
      holdNothingOfAddress(rows, "factor@qorvex-six.test")
    }
  }
}
