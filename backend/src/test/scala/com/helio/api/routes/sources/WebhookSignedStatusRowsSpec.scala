package com.helio.api.routes.sources

import com.helio.domain.connectors.{DefaultReadPools, PrincipalSlots, WeightedReadPool}
import com.helio.domain.model.{DataSourceId, UserId}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.PipelineRunRepository
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, WebhookCredential, WebhookDelivery, WebhookPlan, WebhookStoreResult}
import com.helio.services.sources.WebhookIngestSettings
import com.helio.testsupport.WebhookSigningFixture
import org.apache.pekko.http.scaladsl.model.HttpMethods
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.nio.charset.StandardCharsets.UTF_8
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext}

/** HEL-2271 task 4.5: what the owner sees of verified deliveries, GitHub's ping, and the documented bodies as rows. */
class WebhookSignedStatusRowsSpec extends WebhookSigningFixture {

  private val body      = new WeightedReadPool(8L * 1024 * 1024)
  private val parse     = new WeightedReadPool(64L * 1024 * 1024)
  private val committed = new AtomicInteger(0)

  override protected def webhookIngestSettings: Option[WebhookIngestSettings] = Some(WebhookIngestSettings(
    deliveriesPerMinute = 3, readPools = new DefaultReadPools(body, parse, new PrincipalSlots()), masterKeys = masterKeys,
    afterDeliveryCommitted = (_, _, _) => { committed.incrementAndGet(); () }))

  override protected def pipelineRunRepoFor(ctx: DbContext)(implicit ec: ExecutionContext): PipelineRunRepository = new PipelineRunRepository(ctx)(ec)

  private val Good = """{"items":[{"a":1}]}"""

  private def field(o: JsObject, name: String): String = o.fields(name).asInstanceOf[JsString].value

  private def lastResult(id: String): JsObject = statusOf(id).fields("lastResult").asJsObject

  private def limitedAt(id: String): Option[String] = statusOf(id).fields.get("lastLimitedAt").map(_.asInstanceOf[JsString].value)

  "the status of a signed source" should {
    "show the last verified delivery as stored, then as refused with the sender's reason, keeping the stored one" in {
      val (id, secret) = newSigned("github", Some("items"))
      statusOf(id).fields.keySet shouldBe Set("active", "createdAt", "stored")
      postSigned("github", id, secret, Good).status shouldBe 200
      field(lastResult(id), "result") shouldBe "stored"
      val delivered = statusOf(id).fields("lastDelivery")
      val refused   = postSigned("github", id, secret, """{"other":1}""")
      refused.status shouldBe 422
      field(lastResult(id), "result") shouldBe "refused"
      lastResult(id).fields("reason") shouldBe refused.json.fields("message")
      statusOf(id).fields("lastDelivery") shouldBe delivered
    }

    "show a busy refusal" in {
      val (id, secret) = newSigned("github")
      Await.result(parse.acquire(parse.capacity, 1.second).future, 2.seconds) shouldBe true
      try postSigned("github", id, secret, Good).status shouldBe 503 finally parse.release(parse.capacity)
      field(lastResult(id), "reason") should include("busy")
    }

    "keep a limit refusal apart, past a later stored delivery, and write it at most once a minute" in {
      val (id, secret) = newSigned("github")
      (1 to 3).foreach(_ => postSigned("github", id, secret, Good).status shouldBe 200)
      limitedAt(id) shouldBe None
      postSigned("github", id, secret, Good).status shouldBe 429
      val first = limitedAt(id)
      first should not be None
      field(lastResult(id), "result") shouldBe "stored"
      postSigned("github", id, secret, Good).status shouldBe 429
      limitedAt(id) shouldBe first

      // The write a later delivery makes (the limit's window is a minute, so it is made at the repository).
      val credential = privileged(sql"SELECT credential_id::text FROM webhook_signing_secrets WHERE data_source_id = $id".as[String].head)
      val repo       = new DataSourceRepository(ctx)(ExecutionContext.global)
      await(repo.storeWebhookDelivery(UserId(userA), DataSourceId(id), WebhookCredential.SigningSecret(UUID.fromString(credential)),
        WebhookDelivery("[]", 0, 2, None, Instant.now()), WebhookPlan(false, Set.empty, Set.empty))) shouldBe WebhookStoreResult.Stored(true)
      limitedAt(id) shouldBe first

      // Within the minute no statement is sent at all, whatever the row says.
      privileged(sqlu"UPDATE webhook_signing_secrets SET last_limited_at = now() - interval '2 minutes' WHERE data_source_id = $id")
      val setBack = limitedAt(id)
      postSigned("github", id, secret, Good).status shouldBe 429
      limitedAt(id) shouldBe setBack
      // The statement keeps its own once-a-minute condition, for a second instance that has sent nothing yet.
      val when = Instant.now()
      await(repo.noteWebhookLimited(UserId(userA), DataSourceId(id), UUID.fromString(credential), when))
      val moved = limitedAt(id)
      moved should not be setBack
      await(repo.noteWebhookLimited(UserId(userA), DataSourceId(id), UUID.fromString(credential), when.plusSeconds(1)))
      limitedAt(id) shouldBe moved
    }

    "show the limit refusal of a replaced secret, though the old one's was noted within the minute" in {
      val (id, secret) = newSigned("github")
      (1 to 3).foreach(_ => postSigned("github", id, secret, Good).status shouldBe 200)
      postSigned("github", id, secret, Good).status shouldBe 429
      limitedAt(id) should not be None
      val replaced = field(secretReply(id, None).json, "secret")
      limitedAt(id) shouldBe None
      // The limit is the source's, so the new secret's delivery is still over it.
      postSigned("github", id, replaced, Good).status shouldBe 429
      limitedAt(id) should not be None
    }

    "record nothing of a request that was not verified" in {
      val (id, _) = newSigned("github")
      send(signed(id, githubHeaders("wrong", Good), Good)).status shouldBe 401
      statusOf(id).fields.keySet shouldBe Set("active", "createdAt", "stored")
    }
  }

  "a verified GitHub ping" should {
    "answer 200 with no rows, change no rows or columns, start no run and show in the status" in {
      val (id, secret) = newSigned("github")
      postSigned("github", id, secret, Good).status shouldBe 200
      val before = (storedPayloads(id), storedSchema(id), committed.get)
      val ping   = """{"zen":"Design for failure.","hook_id":1}"""
      val reply  = send(signed(id, githubHeaders(secret, ping, "ping"), ping))
      reply.status shouldBe 200
      reply.json.fields("rowCount") shouldBe JsNumber(0)
      (storedPayloads(id), storedSchema(id), committed.get) shouldBe before
      field(lastResult(id), "result") shouldBe "setup_check"
    }

    "be the 401 when it is not verified, and change nothing" in {
      val (id, _) = newSigned("github")
      send(signed(id, githubHeaders("wrong", "{}", "ping"), "{}")).status shouldBe 401
      statusOf(id).fields.keySet shouldBe Set("active", "createdAt", "stored")
    }
  }

  private def documented(name: String): String = {
    val in = getClass.getResourceAsStream(s"/webhook-signing/$name")
    try new String(in.readAllBytes(), UTF_8) finally in.close()
  }

  private def run(sourceId: String): Vector[JsObject] = {
    val create  = JsObject("name" -> JsString("p"), "roots" -> JsArray(JsObject("sourceId" -> JsString(sourceId)))).compactPrint
    val created = send(req(HttpMethods.POST, "/api/pipelines", userA, Some(create)))
    assert(created.status == 201, s"pipeline create answered ${created.status}: ${created.body}")
    val reply = send(req(HttpMethods.POST, s"/api/pipelines/${field(created.json, "id")}/run", userA))
    assert(reply.status == 200, s"run answered ${reply.status}: ${reply.body}")
    reply.json.fields("rows").asInstanceOf[JsArray].elements.map(_.asJsObject)
  }

  private def columns(sourceId: String): Int = storedSchema(sourceId).parseJson.asInstanceOf[JsArray].elements.size

  "the services' documented example bodies" should {
    // Fixture, service, row path, rows expected, a column expected in every row.
    val cases = Vector(
      ("github-example-delivery.json", "github", None, 1, "issue.number"),
      ("github-issue-full.json", "github", None, 1, "issue.user.login"),
      ("github-issue-full.json", "github", Some("issue"), 1, "user.login"),
      ("github-push-commits.json", "github", None, 1, "ref"),
      ("github-push-commits.json", "github", Some("commits"), 1, "commit.message"),
      ("stripe-event.body", "stripe", None, 1, "data.object.status"),
      ("stripe-event.body", "stripe", Some("data.object"), 1, "status")
    )

    for ((fixture, service, path, rows, column) <- cases) {
      s"be stored, previewed and run: $fixture with row path ${path.getOrElse("(none)")}" in {
        val (id, secret) = newSigned(service, path)
        val reply        = postSigned(service, id, secret, documented(fixture))
        reply.status shouldBe 200
        reply.json.fields("rowCount") shouldBe JsNumber(rows)
        previewRows(id) should have size rows.toLong
        val ran = run(id)
        ran should have size rows.toLong
        ran.head.fields.keySet should contain(column)
        columns(id) should be <= 1000
        info(s"columns: ${columns(id)} of 1000")
      }
    }
  }
}
