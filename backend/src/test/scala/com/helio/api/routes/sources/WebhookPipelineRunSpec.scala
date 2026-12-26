package com.helio.api.routes.sources

import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.PipelineRunRepository
import com.helio.testsupport.WebhookIngestFixture
import org.apache.pekko.http.scaladsl.model.HttpMethods
import slick.jdbc.PostgresProfile.api._
import spray.json._

import scala.concurrent.{Await, ExecutionContext}
import scala.concurrent.duration._

/** HEL-604 tasks 2.9 and 4.3: a pipeline over a webhook source reads the stored rows, whole, and its cost is known from their count. */
class WebhookPipelineRunSpec extends WebhookIngestFixture {

  override protected def pipelineRunRepoFor(ctx: DbContext)(implicit ec: ExecutionContext): PipelineRunRepository = new PipelineRunRepository(ctx)(ec)

  private def pipelineOver(sourceId: String): String = {
    val body  = JsObject("name" -> JsString("p"), "roots" -> JsArray(JsObject("sourceId" -> JsString(sourceId)))).compactPrint
    val reply = send(req(HttpMethods.POST, "/api/pipelines", userA, Some(body)))
    assert(reply.status == 201, s"pipeline create answered ${reply.status}: ${reply.body}")
    reply.json.fields("id").asInstanceOf[JsString].value
  }

  private def run(pipelineId: String): Vector[JsObject] = {
    val reply = send(req(HttpMethods.POST, s"/api/pipelines/$pipelineId/run", userA))
    assert(reply.status == 200, s"run answered ${reply.status}: ${reply.body}")
    reply.json.fields("rows").asInstanceOf[JsArray].elements.map(_.asJsObject)
  }

  private def verdict(pipelineId: String): JsObject = {
    val reply = send(req(HttpMethods.GET, s"/api/pipelines/$pipelineId/analyze", userA))
    assert(reply.status == 200, s"analyze answered ${reply.status}: ${reply.body}")
    reply.json.fields("costVerdict").asJsObject
  }

  "a run over a webhook source" should {
    "read exactly the latest delivery, flattened" in {
      val (id, token) = newHook()
      post(id, token, """[{"o":{"n":1}},{"o":{"n":2}},{"o":{"n":3}}]""").status shouldBe 200
      val pipeline = pipelineOver(id)
      run(pipeline).map(_.fields("o.n")) shouldBe Vector(JsNumber(1), JsNumber(2), JsNumber(3))
      post(id, token, """[{"o":{"n":9}}]""").status shouldBe 200
      run(pipeline).map(_.fields("o.n")) shouldBe Vector(JsNumber(9))
    }

    "read no rows, not fail, before the first delivery" in {
      val (id, _) = newHook()
      run(pipelineOver(id)) shouldBe empty
    }

    "see one delivery whole while another is being written" in {
      val (id, token) = newHook()
      post(id, token, """[{"v":"old"},{"v":"old"}]""").status shouldBe 200
      val pipeline = pipelineOver(id)
      // The delivery sleeps between its delete and its commit, so the run reads in the middle of it.
      await(superDb.run(sqlu"CREATE OR REPLACE FUNCTION hel604_run_slow() RETURNS trigger AS $$$$ BEGIN PERFORM pg_sleep(4); RETURN NEW; END $$$$ LANGUAGE plpgsql"))
      await(superDb.run(sqlu"CREATE TRIGGER hel604_run_slow BEFORE INSERT ON webhook_payloads FOR EACH ROW EXECUTE FUNCTION hel604_run_slow()"))
      try {
        val pending = sendF(delivery(id, Some(token), """[{"v":"new"}]"""))
        Thread.sleep(1000)
        val during = run(pipeline)
        pending.isCompleted shouldBe false
        during.map(_.fields("v")) shouldBe Vector(JsString("old"), JsString("old"))
        Await.result(pending, 20.seconds).status shouldBe 200
      } finally await(superDb.run(sqlu"DROP TRIGGER hel604_run_slow ON webhook_payloads"))
      run(pipeline).map(_.fields("v")) shouldBe Vector(JsString("new"))
    }
  }

  // A stored source row carries no column list (HEL-2239): analyze reads the list separately and attaches it to the webhook source.
  "analyze of a pipeline over a webhook source" should {
    "carry the delivered columns as the source schema" in {
      val (id, token) = newHook()
      post(id, token, """[{"a":1,"b":"x"}]""").status shouldBe 200
      val reply = send(req(HttpMethods.GET, s"/api/pipelines/${pipelineOver(id)}/analyze", userA))
      withClue(reply.body)(reply.status shouldBe 200)
      val names = reply.json.fields("sourceSchemas").asInstanceOf[JsArray].elements.flatMap { entry =>
        entry.asJsObject.fields("sourceSchema").asInstanceOf[JsArray].elements.map(_.asJsObject.fields("name"))
      }
      names shouldBe Vector(JsString("a"), JsString("b"))
    }
  }

  "the auto-run cost verdict of a pipeline over a webhook source" should {
    "be eligible, with the stored row count as its estimate" in {
      val (id, token) = newHook()
      val pipeline    = pipelineOver(id)
      val empty       = verdict(pipeline)
      empty.fields("autoRunnable") shouldBe JsBoolean(true)
      empty.fields("estimatedRows") shouldBe JsNumber(0)
      post(id, token, """[{"a":1},{"a":2}]""").status shouldBe 200
      val stored = verdict(pipeline)
      stored.fields("autoRunnable") shouldBe JsBoolean(true)
      stored.fields("estimatedRows") shouldBe JsNumber(2)
    }
  }
}
