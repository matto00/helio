package com.helio.api

import com.helio.testkit.HelioRouteTest
import org.apache.pekko.http.scaladsl.model._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import scala.concurrent.Await
import scala.concurrent.duration.DurationInt

/** HEL-2281: the token's request reads a source that is still `insecure`, then waits for the row while the owner's switch to
 *  `verify` commits. A separate superuser connection holds the row lock, so each overlap is exact. */
class SqlTlsTokenEditRaceSpec extends AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with SqlTlsTokenEditSupport {

  private def awaitLockWaiter(): Boolean = {
    val probe = embeddedPostgres.getPostgresDatabase.getConnection
    try {
      val stmt     = probe.prepareStatement("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND query ~* 'data_sources'")
      val deadline = System.nanoTime() + 10.seconds.toNanos
      var blocked  = false
      while (!blocked && System.nanoTime() < deadline) {
        val rs = stmt.executeQuery()
        rs.next()
        blocked = rs.getInt(1) >= 1
        rs.close()
        if (!blocked) Thread.onSpinWait()
      }
      blocked
    } finally probe.close()
  }

  private def overlappingSwitchToVerify(id: String, body: String): (StatusCode, String) = {
    val holder = embeddedPostgres.getPostgresDatabase.getConnection
    try {
      holder.setAutoCommit(false)
      val update = holder.prepareStatement("""UPDATE data_sources SET config = jsonb_set(config::jsonb, '{tlsMode}', '"verify"') WHERE id = ?""")
      update.setString(1, id)
      update.executeUpdate() shouldBe 1
      val pending = send(HttpMethods.PATCH, s"/api/data-sources/$id", body, asToken(token))
      withClue("the request never waited for the row lock: ")(awaitLockWaiter() shouldBe true)
      holder.commit()
      Await.result(pending, 30.seconds)
    } finally holder.close()
  }

  "a token's rename that overlaps the switch to verify" should {
    "keep the new name and the verify mode" in {
      val id = seedSql(Some("insecure"))
      overlappingSwitchToVerify(id, """{"name":"renamed"}""")._1 shouldBe StatusCodes.OK
      (name(id), mode(id)) shouldBe (("renamed", Some("verify")))
    }
  }

  "a token's rowCap edit that overlaps the switch to verify" should {
    "answer 409 and keep the verify mode" in {
      val id = seedSql(Some("insecure"))
      val (status, body) = overlappingSwitchToVerify(id, """{"config":{"rowCap":2000}}""")
      status shouldBe StatusCodes.Conflict
      messageOf(body) shouldBe MovedRow
      (mode(id), config(id).fields("rowCap")) shouldBe ((Some("verify"), JsNumber(2500)))
    }
  }

  "a token's switch to reading only new rows that overlaps the switch to verify" should {
    "answer 409, keep the verify mode and store no sync setting" in {
      val id = seedSql(Some("insecure"))
      val (status, body) =
        overlappingSwitchToVerify(id, """{"config":{"tlsMode":"insecure","syncMode":"incremental","cursorColumn":"id"}}""")
      status shouldBe StatusCodes.Conflict
      messageOf(body) shouldBe MovedRow
      (mode(id), config(id).fields.get("syncMode")) shouldBe ((Some("verify"), None))
    }
  }

  "a token re-sending insecure while the source switches to verify" should {
    "be answered 403, because the request names tlsMode" in {
      val id = seedSql(Some("insecure"))
      val (status, body) = overlappingSwitchToVerify(id, """{"config":{"tlsMode":"insecure","rowCap":2000}}""")
      status shouldBe StatusCodes.Forbidden
      messageOf(body) shouldBe TurnOffRefusal
      (mode(id), config(id).fields("rowCap")) shouldBe ((Some("verify"), JsNumber(2500)))
    }
  }
}
