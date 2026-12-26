package com.helio.api.routes.twitch

import com.helio.testsupport.twitch.TwitchFixture
import org.apache.pekko.http.scaladsl.model.HttpMethods
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.UUID

/** HEL-2257 design D8, second account-deletion guarantee: a real run saves follower names (snapshot, Output history, payload history); deleting the
 *  user's pipelines through `DELETE /api/pipelines/:id` (HEL-2265 takes the saved rows) and then the user row leaves nothing of theirs. */
class TwitchAccountDeletionSpec extends AnyWordSpec with Matchers with TwitchFixture {

  private val Saved  = Seq("node_snapshots", "output_snapshot_history", "node_payload_history")
  private val Owned  = Seq("data_sources", "twitch_grants", "twitch_grant_states", "connector_credentials")

  private def pipelineOver(sourceId: String): String = {
    val body = JsObject(
      "name" -> JsString("followers"), "roots" -> JsArray(JsObject("sourceId" -> JsString(sourceId))),
      "steps" -> JsArray(JsObject("clientId" -> JsString("s1"), "type" -> JsString("limit"), "config" -> JsObject("count" -> JsNumber(5)))),
      "outputs" -> JsArray(JsObject("nodeStepClientId" -> JsString("s1"), "kind" -> JsString("table"), "name" -> JsString("o"),
        "config" -> JsObject("historyPayloads" -> JsTrue)))
    )
    val answer = post("/api/pipelines", Some(body.compactPrint), "s-b")
    withClue(answer.body)(answer.status shouldBe 201)
    answer.json.fields("id").asInstanceOf[JsString].value
  }

  /** Saved rows that hold a follower's name. */
  private def holdingNames(table: String): Int =
    sql(sql"SELECT count(*) FROM #$table t WHERE row_to_json(t)::text LIKE '%Follower %'".as[Int].head)

  "deleting a user's pipelines and then the user" should {
    "leave no saved follower row, history, source, grant, state or credential" in {
      connect("s-b")
      val source    = createSource("recent_followers", "s-b")
      val pipelines = Vector(pipelineOver(source), pipelineOver(source))
      pipelines.foreach(id => rows(post(s"/api/pipelines/$id/run", session = "s-b")) should not be empty)
      startFlow("s-b")

      (Saved ++ Owned).foreach(table => withClue(s"$table before: ")(count(table) should be > 0))
      withClue("snapshot names: ")(holdingNames("node_snapshots") should be > 0)
      withClue("payload names: ")(holdingNames("node_payload_history") should be > 0)

      pipelines.foreach(id => send(request(HttpMethods.DELETE, s"/api/pipelines/$id", Some("s-b"))).status shouldBe 204)
      sql(sqlu"DELETE FROM users WHERE id = $ownerB::uuid")

      (Saved ++ Owned).map(table => table -> count(table)) shouldBe (Saved ++ Owned).map(_ -> 0)
      val email = UUID.randomUUID().toString + "@hel2257.test"
      sql(sqlu"INSERT INTO users (id, email, created_at, tier) VALUES ($ownerB::uuid, $email, now(), 'owner')")
    }
  }
}
