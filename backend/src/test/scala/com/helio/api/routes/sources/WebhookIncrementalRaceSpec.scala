package com.helio.api.routes.sources

import com.helio.testsupport.WebhookIncrementalFixture
import org.apache.pekko.http.scaladsl.model.HttpMethods
import slick.jdbc.PostgresProfile.api._
import spray.json._

import scala.concurrent.Await
import scala.concurrent.duration._

/** HEL-606 task 3.3: what a run sees while rows are dropped, what a delete leaves, and who can reach the state. */
class WebhookIncrementalRaceSpec extends WebhookIncrementalFixture {

  "a run reading while a delivery drops rows" should {
    "see the state before the drop, whole" in {
      val (id, token) = newIncremental()
      accept(id, token, numbered(1, 6000))
      accept(id, token, numbered(6001, 4000))
      val pipeline = pipelineOver(id)
      // The delivery parks on the advisory lock right after it deleted the oldest delivery, before it commits.
      await(superDb.run(sqlu"""CREATE OR REPLACE FUNCTION hel606_park() RETURNS trigger AS $$$$
        BEGIN PERFORM pg_advisory_xact_lock(606); RETURN OLD; END $$$$ LANGUAGE plpgsql"""))
      await(superDb.run(sqlu"CREATE TRIGGER hel606_park AFTER DELETE ON webhook_payloads FOR EACH ROW EXECUTE FUNCTION hel606_park()"))
      try holding { c =>
        sqlOn(c, "SELECT pg_advisory_xact_lock(606)")
        val pending = sendF(delivery(id, Some(token), numbered(10001, 6000)))
        eventually(lockWaiters() >= 1)
        val during = runResult(pipeline)
        rowCountOf(during) shouldBe 10000
        during.fields("sourceTruncated") shouldBe JsBoolean(false)
        during.fields("rows").asInstanceOf[JsArray].elements.head.asJsObject.fields("n") shouldBe JsNumber(1)
        pending.isCompleted shouldBe false
        c.commit()
        Await.result(pending, 20.seconds).status shouldBe 200
      } finally await(superDb.run(sqlu"DROP TRIGGER hel606_park ON webhook_payloads"))
      val after = runResult(pipeline)
      rowCountOf(after) shouldBe 10000
      after.fields("rows").asInstanceOf[JsArray].elements.head.asJsObject.fields("n") shouldBe JsNumber(6001)
      after.fields("truncationNotice").asInstanceOf[JsString].value should include("6,000 older rows have been dropped")
    }
  }

  "deleting a source while a delivery waits to be written" should {
    "refuse the delivery and leave no row, payload or state" in {
      val (id, token) = newIncremental()
      accept(id, token, numbered(1, 2))
      holding { c =>
        sqlOn(c, s"SELECT 1 FROM data_sources WHERE id = '$id' FOR UPDATE")
        val pending = sendF(delivery(id, Some(token), numbered(3, 1)))
        eventually(lockWaiters() >= 1)
        sqlOn(c, s"DELETE FROM data_sources WHERE id = '$id'")
        c.commit()
        Await.result(pending, 20.seconds).status shouldBe 401
      }
      storedPayloads(id) shouldBe empty
      await(privilegedDb.run(sql"SELECT count(*) FROM source_row_state WHERE data_source_id = $id".as[Int].head)) shouldBe 0
    }

    "remove the state with the source when the owner deletes it" in {
      val (id, token) = newIncremental()
      accept(id, token, numbered(1, 2))
      send(req(HttpMethods.DELETE, s"/api/data-sources/$id", userA)).status shouldBe 204
      await(privilegedDb.run(sql"SELECT count(*) FROM source_row_state WHERE data_source_id = $id".as[Int].head)) shouldBe 0
      storedPayloads(id) shouldBe empty
    }
  }

  "the state of a source" should {
    "exist from create in incremental mode, and be hidden from another user under FORCE RLS" in {
      val (id, _) = newIncremental()
      val (rls, forced) = await(superDb.run(
        sql"SELECT relrowsecurity, relforcerowsecurity FROM pg_class WHERE relname = 'source_row_state'".as[(Boolean, Boolean)].head))
      (rls, forced) shouldBe ((true, true))
      def as[T](user: String)(action: DBIO[T]): T = await(ctx.withUserContext(user)(action))
      as(userA)(sql"SELECT count(*) FROM source_row_state WHERE data_source_id = $id".as[Int].head) shouldBe 1
      as(userB)(sql"SELECT count(*) FROM source_row_state WHERE data_source_id = $id".as[Int].head) shouldBe 0
      as(userB)(sqlu"UPDATE source_row_state SET dropped_rows = 5 WHERE data_source_id = $id") shouldBe 0
      as(userB)(sqlu"DELETE FROM source_row_state WHERE data_source_id = $id") shouldBe 0
      val (other, _) = newHook()
      an[Exception] should be thrownBy as(userB)(
        sqlu"""INSERT INTO source_row_state (data_source_id, shape) VALUES ($other, '{}'::jsonb)""")
    }
  }
}
