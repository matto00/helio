package com.helio.api.routes.sources

import com.helio.domain.model.DataSourceId
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.{PipelineAutoRunDebounceRepository, PipelineRunRepository}
import com.helio.services.sources.WebhookIngestSettings
import com.helio.testsupport.WebhookSigningFixture
import org.apache.pekko.http.scaladsl.model.HttpMethods
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.ExecutionContext

/** HEL-2271 with HEL-606: a verified signed delivery follows the source's sync mode through the same write path as a token's, and the
 *  signing secret is re-checked on every try of that write. Every delivery answered 200 is waited for until it has armed its auto-run,
 *  so that no late step writes under an assertion. */
class WebhookSignedSyncModeSpec extends WebhookSigningFixture {

  @volatile private var between: DataSourceId => Unit = _ => ()
  private val parses                                  = new AtomicInteger()

  override protected def pipelineRunRepoFor(ctx: DbContext)(implicit ec: ExecutionContext): PipelineRunRepository = new PipelineRunRepository(ctx)(ec)
  override protected def autoRunDebounceRepoFor(ctx: DbContext)(implicit ec: ExecutionContext): PipelineAutoRunDebounceRepository =
    new PipelineAutoRunDebounceRepository(ctx)(ec)

  override protected def webhookIngestSettings: Option[WebhookIngestSettings] =
    super.webhookIngestSettings.map(_.copy(beforeDeliveryWrite = id => { parses.incrementAndGet(); between(id) }))

  private def during(change: DataSourceId => Unit)(body: => Unit): Unit = {
    parses.set(0)
    between = change
    try body finally between = _ => ()
  }

  private def eventually(check: => Boolean): Unit = {
    val deadline = Instant.now().plusSeconds(15)
    while (!check && Instant.now().isBefore(deadline)) Thread.sleep(20)
    check shouldBe true
  }

  private def create(service: String, syncMode: String): (String, String) = {
    val config = JsObject("service" -> JsString(service), "syncMode" -> JsString(syncMode))
    val body   = JsObject("name" -> JsString(s"$service hook"), "type" -> JsString("webhook"), "config" -> config).compactPrint
    val reply  = send(req(HttpMethods.POST, "/api/sources", userA, Some(body)))
    assert(reply.status == 201, s"create answered ${reply.status}: ${reply.body}")
    val id     = reply.json.fields("source").asJsObject.fields("id").asInstanceOf[JsString].value
    val pasted = Option.when(service == "stripe")(stripeSecret())
    val made   = secretReply(id, pasted)
    assert(made.status == 201, s"secret create answered ${made.status}: ${made.body}")
    id -> pasted.getOrElse(made.json.fields("secret").asInstanceOf[JsString].value)
  }

  private def accept(service: String, id: String, secret: String, body: String): Unit = {
    val reply = postSigned(service, id, secret, body)
    assert(reply.status == 200, s"delivery answered ${reply.status}: ${reply.body.take(300)}")
    eventually(privileged(sql"SELECT count(*) FROM webhook_payloads WHERE data_source_id = $id AND NOT run_armed".as[Int].head) == 0)
  }

  private def config(id: String): JsObject =
    privileged(sql"SELECT config::text FROM data_sources WHERE id = $id".as[String].head).parseJson.asJsObject

  private def rows(id: String): Vector[JsObject] =
    storedPayloads(id).flatMap(_.parseJson.asInstanceOf[JsArray].elements.map(_.asJsObject))

  private def numbers(id: String): Vector[Int] = rows(id).map(_.fields("n").asInstanceOf[JsNumber].value.toIntExact)

  private def pipelineOver(id: String): String = {
    val body  = JsObject("name" -> JsString("p"), "roots" -> JsArray(JsObject("sourceId" -> JsString(id)))).compactPrint
    val reply = send(req(HttpMethods.POST, "/api/pipelines", userA, Some(body)))
    assert(reply.status == 201, s"pipeline create answered ${reply.status}: ${reply.body}")
    reply.json.fields("id").asInstanceOf[JsString].value
  }

  /** Everything a delivery could change: rows, columns, row state, the secret's row and the pipeline's pending run. */
  private def everything(id: String, pipeline: String): (Vector[String], String, Vector[String], Vector[String], Vector[String]) = (
    storedPayloads(id),
    storedSchema(id),
    privileged(sql"SELECT to_jsonb(s)::text FROM source_row_state s WHERE data_source_id = $id".as[String]),
    privileged(sql"SELECT to_jsonb(s)::text FROM webhook_signing_secrets s WHERE data_source_id = $id".as[String]),
    privileged(sql"SELECT to_jsonb(d)::text FROM pipeline_auto_run_debounce d WHERE pipeline_id = $pipeline".as[String])
  )

  private def result(id: String): (String, Option[String]) = {
    val last = statusOf(id).fields("lastResult").asJsObject
    (last.fields("result").asInstanceOf[JsString].value, last.fields.get("reason").map(_.asInstanceOf[JsString].value))
  }

  "a signed source in incremental mode" should {
    "add the rows of each delivery, for either service" in {
      Vector("github", "stripe").foreach { service =>
        val (id, secret) = create(service, "incremental")
        accept(service, id, secret, """{"n":1}""")
        accept(service, id, secret, """{"n":2,"extra":"x"}""")
        numbers(id) shouldBe Vector(1, 2)
        previewRows(id) should have size 2
        statusOf(id).fields("stored").asJsObject.fields("rowCount") shouldBe JsNumber(2)
        result(id)._1 shouldBe "stored"
      }
    }

    "change nothing for a wrong signature" in {
      val (id, secret) = create("github", "incremental")
      val pipeline     = pipelineOver(id)
      accept("github", id, secret, """{"n":1}""")
      val before = everything(id, pipeline)
      before._5 should not be empty
      postSigned("github", id, secret + "x", """{"n":2,"other":true}""").status shouldBe 401
      everything(id, pipeline) shouldBe before
    }

    "change nothing for a ping" in {
      val (id, secret) = create("github", "incremental")
      val pipeline     = pipelineOver(id)
      accept("github", id, secret, """{"n":1}""")
      val before = everything(id, pipeline)
      val reply  = send(signed(id, githubHeaders(secret, """{"zen":"x"}""", event = "ping"), """{"zen":"x"}"""))
      reply.status shouldBe 200
      reply.json.fields("rowCount") shouldBe JsNumber(0)
      val after = everything(id, pipeline)
      (after._1, after._2, after._3, after._5) shouldBe ((before._1, before._2, before._3, before._5))
      result(id)._1 shouldBe "setup_check"
    }

    "answer an empty delivery without storing rows or arming a run" in {
      val (id, secret) = create("github", "incremental")
      val pipeline     = pipelineOver(id)
      accept("github", id, secret, """{"n":1}""")
      // The page tells a delivery that stored rows from an empty one by these two times.
      def times = (statusOf(id).fields("lastResult").asJsObject.fields("at"), statusOf(id).fields("lastDelivery").asJsObject.fields("receivedAt"))
      times._1 shouldBe times._2
      val before = everything(id, pipeline)
      accept("github", id, secret, "[]")
      val after = everything(id, pipeline)
      (after._1, after._2, after._3, after._5) shouldBe ((before._1, before._2, before._3, before._5))
      result(id)._1 shouldBe "stored"
      times._1 should not be times._2
    }

    "note a delivery refused for its merged columns, storing nothing of it" in {
      val (id, secret) = create("github", "incremental")
      def wide(prefix: String) = (1 to 600).map(i => s""""$prefix$i":1""").mkString("{", ",", "}")
      accept("github", id, secret, wide("a"))
      val before = (storedPayloads(id), storedSchema(id))
      val reply  = postSigned("github", id, secret, wide("b"))
      reply.status shouldBe 422
      (storedPayloads(id), storedSchema(id)) shouldBe before
      result(id) shouldBe (("refused", Some(reply.json.fields("message").asInstanceOf[JsString].value)))
    }

    "answer 503 after three tries and note it" in {
      val (id, secret) = create("github", "incremental")
      accept("github", id, secret, """{"n":1}""")
      val before = storedPayloads(id)
      during { source =>
        val shape = s"""{"structPaths":[],"mapPaths":["moved${parses.get}"],"untyped":[]}"""
        await(superDb.run(sqlu"UPDATE source_row_state SET shape = $shape::jsonb WHERE data_source_id = ${source.value}"))
        ()
      } {
        val reply = postSigned("github", id, secret, """{"n":2}""")
        reply.status shouldBe 503
        reply.headers.map(_._1) should contain("Retry-After")
      }
      parses.get shouldBe 3
      storedPayloads(id) shouldBe before
      result(id)._1 shouldBe "refused"
    }

    "answer 401 when its secret is replaced between two tries of the write" in {
      val (id, secret) = create("github", "incremental")
      accept("github", id, secret, """{"n":1}""")
      val before = (storedPayloads(id), storedSchema(id))
      during { source =>
        if (parses.get == 1) {
          await(superDb.run(sqlu"""UPDATE source_row_state SET shape = '{"structPaths":[],"mapPaths":["m"],"untyped":[]}'::jsonb
                                   WHERE data_source_id = ${source.value}"""))
        } else secretReply(source.value, None).status shouldBe 201
        ()
      } {
        postSigned("github", id, secret, """{"n":2}""").status shouldBe 401
      }
      parses.get shouldBe 2
      (storedPayloads(id), storedSchema(id)) shouldBe before
      statusOf(id).fields.get("lastResult") shouldBe None
    }
  }

  "a signed source in replace mode" should {
    "replace the rows with each delivery" in {
      val (id, secret) = newSigned("stripe")
      accept("stripe", id, secret, """[{"n":1},{"n":2}]""")
      accept("stripe", id, secret, """{"n":3}""")
      numbers(id) shouldBe Vector(3)
    }
  }

  "the service of a signed source" should {
    "be accepted with a sync mode, and survive a mode switch and a rename" in {
      val (made, _) = create("stripe", "incremental")
      config(made) shouldBe JsObject("service" -> JsString("stripe"), "syncMode" -> JsString("incremental"))

      val (id, secret) = newSigned("github")
      def patch(body: String) = send(req(HttpMethods.PATCH, s"/api/data-sources/$id", userA, Some(body)))
      accept("github", id, secret, """{"n":1}""")
      patch("""{"config":{"syncMode":"incremental"}}""").status shouldBe 200
      config(id) shouldBe JsObject("service" -> JsString("github"), "syncMode" -> JsString("incremental"))
      patch("""{"name":"renamed"}""").status shouldBe 200
      config(id).fields("service") shouldBe JsString("github")
      accept("github", id, secret, """{"n":2}""")
      numbers(id) shouldBe Vector(1, 2)
      patch("""{"name":"again","config":{"syncMode":"replace"}}""").status shouldBe 200
      config(id) shouldBe JsObject("service" -> JsString("github"))
      accept("github", id, secret, """{"n":3}""")
      numbers(id) shouldBe Vector(3)
    }

    "not be editable" in {
      val (id, _) = newSigned("github")
      val before  = config(id)
      Vector("""{"service":"stripe"}""", """{"syncMode":"incremental","service":"stripe"}""", """{"service":null}""").foreach { edit =>
        send(req(HttpMethods.PATCH, s"/api/data-sources/$id", userA, Some(s"""{"config":$edit}"""))).status shouldBe 400
      }
      config(id) shouldBe before
    }
  }
}
