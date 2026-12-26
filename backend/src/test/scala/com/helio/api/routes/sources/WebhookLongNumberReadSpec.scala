package com.helio.api.routes.sources

import com.helio.domain.insights.{InsightStatus, InsightTrigger, OutputInsightInsert, StoredInsightCitation}
import com.helio.domain.model.{AlertRule, AlertRuleId, AuthenticatedUser, OutputId, Severity, UserId}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.alerts.{AlertEventRepository, AlertRuleRepository}
import com.helio.infrastructure.persistence.pipelines.{OutputInsightRepository, PipelineRunRepository}
import com.helio.services.pipelines.PipelineRunGuardConfig
import com.helio.testsupport.WebhookIngestFixture
import org.apache.pekko.http.scaladsl.model.HttpMethods
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.time.Instant
import java.util.UUID
import scala.concurrent.ExecutionContext

/** HEL-604: `jsonb` writes a number out in full (`1e150` is 151 characters), past the default parser's 100. Every reader of values a run
 *  stored must still read them. Each case goes through a run over `1e150` and `1e-150`, then reads what it left behind. */
class WebhookLongNumberReadSpec extends WebhookIngestFixture {

  override protected def pipelineRunRepoFor(ctx: DbContext)(implicit ec: ExecutionContext): PipelineRunRepository = new PipelineRunRepository(ctx)(ec)
  override protected def pipelineRunGuardConfig: PipelineRunGuardConfig =
    PipelineRunGuardConfig.fromEnv().copy(sourceFetchRateLimitPerWindow = 100000)

  private val Large = 1.0e150
  private val Small = 1.0e-150

  private def created(path: String, body: JsObject): JsObject = {
    val reply = send(req(HttpMethods.POST, path, userA, Some(body.compactPrint)))
    assert(reply.status == 201, s"POST $path answered ${reply.status}: ${reply.body}")
    reply.json
  }

  private def idOf(o: JsObject): String = o.fields("id").asInstanceOf[JsString].value

  private def pipelineOver(sourceId: String): String =
    idOf(created("/api/pipelines", JsObject("name" -> JsString("p"), "roots" -> JsArray(JsObject("sourceId" -> JsString(sourceId))))))

  private def step(pipeline: String, kind: String, config: JsObject): String =
    idOf(created(s"/api/pipelines/$pipeline/steps", JsObject("type" -> JsString(kind), "config" -> config)))

  /** A table Output that also stores each run's rows. */
  private def output(pipeline: String, stepId: Option[String] = None): String = {
    val fields = Map[String, JsValue]("kind" -> JsString("table"), "name" -> JsString("t"), "config" -> JsObject("historyPayloads" -> JsTrue))
    idOf(created(s"/api/pipelines/$pipeline/outputs", JsObject(fields ++ stepId.map(s => "nodeStepId" -> JsString(s)))))
  }

  private def run(pipeline: String): Unit = {
    val reply = send(req(HttpMethods.POST, s"/api/pipelines/$pipeline/run", userA))
    withClue(reply.body.take(300))(reply.status shouldBe 200)
    ()
  }

  /** A `200` GET, read with room for long numbers (the default parser's limit is what is under test). */
  private def get(path: String): JsValue = {
    val reply = send(req(HttpMethods.GET, path, userA))
    withClue(s"GET $path ${reply.body.take(300)}: ")(reply.status shouldBe 200)
    JsonParser(ParserInput(reply.body), JsonParserSettings.default.withMaxNumberCharacters(2000))
  }

  private def numbers(value: JsValue): Set[Double] = value match {
    case JsNumber(n)  => Set(n.toDouble)
    case JsObject(fs) => fs.values.flatMap(numbers).toSet
    case JsArray(es)  => es.flatMap(numbers).toSet
    case _            => Set.empty
  }

  /** The Output's history, and the stored rows of its newest point. */
  private def assertHistory(outputId: String): Unit = {
    val history = get(s"/api/outputs/$outputId/history")
    numbers(history) should contain allOf (Large, Small)
    val points = history.asJsObject.fields("points").asInstanceOf[JsArray].elements.map(_.asJsObject)
    val point  = idOf(points.head)
    numbers(get(s"/api/outputs/$outputId/history/$point/rows")) should contain allOf (Large, Small)
    ()
  }

  private def webhookRun(): (String, String) = {
    val (id, token) = newHook()
    val pipeline    = pipelineOver(id)
    post(id, token, """[{"v":1e150,"w":1e-150}]""").status shouldBe 200
    pipeline -> id
  }

  "after a run over very large and very small numbers" should {
    "answer the Output's history and its stored rows, from a webhook source" in {
      val (pipeline, _) = webhookRun()
      val out           = output(pipeline)
      run(pipeline)
      assertHistory(out)
    }

    "answer them for a dataset source with a compute step too" in {
      val dataset = created("/api/data-sources", JsObject(
        "name"    -> JsString("numbers"),
        "type"    -> JsString("static"),
        "columns" -> JsArray(JsObject("name" -> JsString("v"), "type" -> JsString("float"))),
        "rows"    -> JsArray(JsArray(JsNumber(BigDecimal("1e75"))))
      ))
      val pipeline = pipelineOver(idOf(dataset))
      step(pipeline, "compute", JsObject("column" -> JsString("big"), "expression" -> JsString("v * v")))
      val inverted = step(pipeline, "compute", JsObject("column" -> JsString("small"), "expression" -> JsString("1 / big")))
      val out      = output(pipeline, Some(inverted))
      run(pipeline)
      val history = get(s"/api/outputs/$out/history")
      numbers(history).exists(_ > 1.0e149) shouldBe true
      numbers(history).exists(n => n > 0 && n < 1.0e-149) shouldBe true
    }

    "read the dataset a run wrote them into, and run over it" in {
      val (pipeline, _) = webhookRun()
      step(pipeline, "upsertsource",
        JsObject("target" -> JsObject("kind" -> JsString("newSource"), "name" -> JsString("kept-numbers")), "mode" -> JsString("replace")))
      run(pipeline)
      val kept = await(privilegedDb.run(sql"SELECT id FROM data_sources WHERE name = 'kept-numbers'".as[String].head))
      numbers(get(s"/api/data-sources/$kept/rows")) should contain allOf (Large, Small)
      // Appending reads the rows already there.
      val appended = send(req(HttpMethods.POST, s"/api/data-sources/$kept/rows", userA, Some("""{"rows":[[1e150,1e-150]]}""")))
      withClue(appended.body.take(300))(Set(200, 201) should contain(appended.status))
      run(pipelineOver(kept))
    }

    "read back an alert rule with such a threshold, and an event holding such a value" in {
      val (pipeline, _) = webhookRun()
      val out           = OutputId(output(pipeline))
      val now           = Instant.now()
      val rule          = AlertRule(
        AlertRuleId(UUID.randomUUID().toString), UserId(userA), "v",
        JsObject("comparator" -> JsString("gt"), "threshold" -> JsNumber(BigDecimal("1e-150"))), "big", enabled = true, Severity.Warning, now, now, out
      )
      val rules         = new AlertRuleRepository(ctx)(system.dispatcher)
      val events        = new AlertEventRepository(ctx)(system.dispatcher)
      await(rules.insert(rule, AuthenticatedUser(UserId(userA))))
      await(rules.findAll(UserId(userA))).flatMap(r => numbers(r.condition)) should contain(Small)
      await(events.upsertFiringInternal(rule.id, UserId(userA), out, JsNumber(BigDecimal("1e150")), None, Severity.Warning))
      await(events.findAll(UserId(userA), None)).flatMap(e => numbers(e.value)) should contain(Large)
    }

    "read back an insight citation of such a value" in {
      val (pipeline, _) = webhookRun()
      val out           = output(pipeline)
      val repo          = new OutputInsightRepository(ctx)(system.dispatcher)
      val citation      = StoredInsightCitation("c1", out, "v", Some(Large), None, None, isPct = false)
      await(repo.insertReturningId(OutputInsightInsert(out, pipeline, None, InsightTrigger.Manual, InsightStatus.Ok, Some("text"), Vector(citation))))
      await(repo.latestOk(out)).map(_.citations.flatMap(_.number)) shouldBe Some(Vector(Large))
    }
  }
}
