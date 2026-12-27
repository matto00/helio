package com.helio.api.routes.sources

import com.helio.domain.engine.ColumnMerge
import com.helio.testsupport.WebhookIncrementalFixture
import org.apache.pekko.http.scaladsl.model.HttpMethods
import slick.jdbc.PostgresProfile.api._
import spray.json._

import scala.concurrent.Await
import scala.concurrent.duration._

/** HEL-606 review: names a sender chooses to share one hash code cost no more than any others, and a mode switch leaves alone a name it
 *  was not asked to write. */
class WebhookIncrementalGuardSpec extends WebhookIncrementalFixture {

  /** 16 two-character pieces per name: of "Aa" and "BB" every name has one hash code, of "Aa" and "Ab" they differ. */
  private def emptyObjects(count: Int, one: String): String =
    (0 until count).map { i =>
      val name = (0 until 16).map(bit => if ((i >> bit & 1) == 0) "Aa" else one).mkString
      s""""$name":{}"""
    }.mkString("[{", ",", "}]")

  private def refusedInMillis(body: String): Long = {
    val (id, token) = newIncremental()
    val started     = System.nanoTime()
    val reply       = post(id, token, body)
    val millis      = (System.nanoTime() - started) / 1000000L
    reply.status shouldBe 422
    reply.body should include(ColumnMerge.TooManyPathsMessage)
    millis
  }

  "a delivery of 50,000 empty objects in incremental mode" should {
    "be refused about as fast when their names share one hash code" in {
      ("Aa".hashCode, "Aa" * 16 == "BB" * 16) shouldBe (("BB".hashCode, false))
      refusedInMillis(emptyObjects(50000, "Ab")) // warms the path
      val different = refusedInMillis(emptyObjects(50000, "Ab"))
      val same      = refusedInMillis(emptyObjects(50000, "BB"))
      // A crowded hash bucket costs seconds here (over 20 times the other body); the margin is for a busy machine.
      withClue(s"different hashes ${different}ms, one hash ${same}ms: ")(same should be <= 3 * different + 2000)
    }
  }

  "a mode switch that names no name" should {
    "keep a rename committed while it was being made" in {
      val (id, _) = newHook()
      holding { c =>
        sqlOn(c, s"SELECT 1 FROM data_sources WHERE id = '$id' FOR UPDATE")
        val body    = JsObject("config" -> JsObject("syncMode" -> JsString("incremental"))).compactPrint
        val pending = sendF(req(HttpMethods.PATCH, s"/api/data-sources/$id", userA, Some(body)))
        eventually(lockWaiters() >= 1)
        sqlOn(c, s"UPDATE data_sources SET name = 'renamed meanwhile' WHERE id = '$id'")
        c.commit()
        val reply = Await.result(pending, 20.seconds)
        withClue(reply.body)(reply.status shouldBe 200)
        reply.json.fields("source").asJsObject.fields("name") shouldBe JsString("renamed meanwhile")
      }
      await(privilegedDb.run(sql"SELECT name FROM data_sources WHERE id = $id".as[String].head)) shouldBe "renamed meanwhile"
      storedConfig(id) shouldBe JsObject("syncMode" -> JsString("incremental"))
    }
  }
}
