package com.helio.api.routes.pipelines

import com.helio.testsupport.BilledReadsFixture
import org.apache.pekko.http.scaladsl.model.{HttpMethod, HttpMethods}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.nio.file.{Files, Paths}

/** HEL-2288: what the pipeline editor's requests cost on a source that is billed per read, counted on the stub behind a BigQuery source as
 *  a pipeline's root and as a joined source. The request lists are the shared fixture the browser walk (e2e) is held to. */
class BilledSourceEditorReadsSpec extends AnyWordSpec with Matchers with BilledReadsFixture {

  import HttpMethods.{GET, POST}

  private lazy val lists: Map[String, Vector[String]] = {
    val json = Files.readString(Paths.get("../shared-test-fixtures/billed-source-editor/requests.json")).parseJson.asJsObject
    Seq("sent", "refused").map(k => k -> json.fields(k).asInstanceOf[JsArray].elements.collect { case JsString(s) => s }).toMap
  }

  /** Not run here: none of these routes loads a source (`draft-preview` evaluates rows the client sends). */
  private val NotMounted = Set(
    "POST /api/pipelines/:pipelineId/draft-preview",
    "GET /api/pipelines/:pipelineId/run-events",
    "GET /api/pipelines/:pipelineId/schedule",
    "GET /api/pipelines/:pipelineId/permissions"
  )
  /** The two requests of `sent` by which a user asks for a read. */
  private val Run  = "POST /api/pipelines/:pipelineId/run"
  private val Load = "GET /api/data-sources/:sourceId/sample?load=true"

  /** One pipeline that has run once: an Output on `output`'s node `stepId`, and a step `bare` under it with no Output. */
  private final case class World(label: String, pipelineId: String, sourceId: String, stepId: String, bareStepId: String, outputId: String, runId: String)

  private def obj(fields: (String, JsValue)*): JsObject = JsObject(fields: _*)
  private def str(s: String): JsString                  = JsString(s)
  private val Limit: JsObject                           = obj("type" -> str("limit"), "config" -> obj("count" -> JsNumber(100)))

  private def addStep(pipelineId: String, step: JsObject): String = idOf(sendOk(POST, s"/api/pipelines/$pipelineId/steps", Some(step)))

  private def addOutput(pipelineId: String, stepId: String, name: String): String = {
    val id = idOf(sendOk(POST, s"/api/pipelines/$pipelineId/outputs", Some(obj("nodeStepId" -> str(stepId), "kind" -> str("table"), "name" -> str(name)))))
    awaitBackfill(id)
    id
  }

  private def world(label: String, rootSourceId: String, billedSourceId: String, firstStep: JsObject): World = {
    val pipelineId = idOf(sendOk(POST, "/api/pipelines", Some(obj("name" -> str(label), "roots" -> JsArray(obj("sourceId" -> str(rootSourceId)))))))
    val stepId     = addStep(pipelineId, firstStep)
    val bare       = addStep(pipelineId, Limit)
    val outputId   = addOutput(pipelineId, stepId, "shown")
    val run        = sendOk(POST, s"/api/pipelines/$pipelineId/run").asJsObject
    val runId      = run.fields.get("runId").collect { case JsString(id) => id }.getOrElse("unknown")
    World(label, pipelineId, billedSourceId, stepId, bare, outputId, runId)
  }

  private lazy val rootWorld: World = {
    val bq = bigQuerySource("events")
    world("billed root", bq, bq, Limit)
  }

  private lazy val joinWorld: World = {
    val bq   = bigQuerySource("lookup")
    val root = datasetSource("names")
    val join = obj("type" -> str("join"), "config" -> obj(
      "secondaryInput" -> obj("kind" -> str("source"), "dataSourceId" -> str(bq)), "joinKey" -> str("name"), "joinType" -> str("inner")))
    world("billed join", root, bq, join)
  }

  private lazy val joinRootId: String =
    sendOk(GET, s"/api/pipelines/${joinWorld.pipelineId}").asJsObject.fields("roots").asInstanceOf[JsArray].elements.head.asJsObject
      .fields("dataSourceId").asInstanceOf[JsString].value

  private def request(template: String, w: World): (HttpMethod, String) = {
    val Array(method, path) = template.split(" ", 2)
    val uri = path.replace(":pipelineId", w.pipelineId).replace(":stepId", w.stepId).replace(":outputId", w.outputId)
      .replace(":sourceId", w.sourceId).replace(":runId", w.runId)
    (HttpMethods.getForKey(method).get, uri)
  }

  private def report(label: String, status: Int): Unit = println(s"HEL2288-COUNT [$label] reads=$billedReads status=$status")

  private def assertRefused(template: String, w: World): Unit = {
    resetReads()
    val (method, uri) = request(template, w)
    val (status, body) = send(method, uri)
    report(s"${w.label}: $template", status)
    withClue(s"$template on the ${w.label} pipeline, reads of the billed source: ") { billedReads shouldBe 0 }
    withClue(s"$body: ") {
      status shouldBe 409
      body.parseJson.asJsObject.fields("code") shouldBe str("SOURCE_READ_BILLED")
    }
    billedRequests shouldBe 0
  }

  /** Every non-read request the editor may send, once, in the fixture's order. Returns each template's billed reads; for Snowflake
   *  any request at all counts, the free `EXPLAIN` included. */
  private def walk(w: World, pass: Int): Vector[(String, Int)] = {
    var freshStep = w.bareStepId
    lists("sent").filterNot(t => NotMounted(t) || t == Run || t == Load).map { template =>
      val (method, uri) = request(template, w)
      val body: Option[JsValue] = template match {
        case "PATCH /api/pipelines/:pipelineId"  => Some(obj("name" -> str(s"${w.label} renamed $pass")))
        case "POST /api/pipelines/:pipelineId/steps" => Some(Limit)
        case "PUT /api/pipelines/:pipelineId/steps/order" =>
          val ids = sendOk(GET, s"/api/pipelines/${w.pipelineId}/steps").asInstanceOf[JsArray].elements.map(e => e.asJsObject.fields("id"))
          Some(obj("stepIds" -> JsArray(ids)))
        case "POST /api/pipelines/analyze-proposal" =>
          Some(obj("pipelineName" -> str("p"), "roots" -> JsArray(obj("sourceId" -> str(w.sourceId))), "steps" -> JsArray()))
        case "POST /api/pipelines/:pipelineId/validate-expression" => Some(obj("expression" -> str("1 + 1")))
        case "POST /api/pipelines/:pipelineId/draft/save"          => Some(draftSaveBody(w, pass))
        case "POST /api/pipelines/:pipelineId/outputs" =>
          Some(obj("nodeStepId" -> str(freshStep), "kind" -> str("table"), "name" -> str(s"walk $pass")))
        case "PATCH /api/outputs/:outputId"      => Some(obj("name" -> str(s"shown $pass")))
        case "PATCH /api/data-sources/:sourceId" => Some(obj("name" -> str(s"source of ${w.label} $pass")))
        case _                                   => None
      }
      resetReads()
      val (status, text) = send(method, uri, body)
      require(status < 300 || status == 404, s"$template answered $status: $text")
      if (template == "POST /api/pipelines/:pipelineId/steps") freshStep = idOf(text.parseJson)
      if (template == "POST /api/pipelines/:pipelineId/outputs") awaitBackfill(idOf(text.parseJson))
      if (template == "PATCH /api/outputs/:outputId" || template.endsWith("/draft/save")) Thread.sleep(300)
      report(s"${w.label} pass $pass: $template", status)
      template -> (billedReads max snowflake.requests)
    }
  }

  /** The saved definition sent back with one step's config edited. */
  private def draftSaveBody(w: World, pass: Int): JsObject = {
    val read       = sendOk(GET, s"/api/pipelines/${w.pipelineId}?definition=true").asJsObject
    val definition = read.fields("definition").asJsObject
    def elements(key: String) = definition.fields(key).asInstanceOf[JsArray].elements.map(_.asJsObject)
    def pick(o: JsObject, keys: String*) = JsObject(o.fields.filter { case (k, _) => keys.contains(k) })
    val steps = elements("steps").map { s =>
      val kept = pick(s, "id", "type", "config", "enabled", "parentStepId", "rootId", "position")
      if (s.fields("id") == str(w.bareStepId)) JsObject(kept.fields.updated("config", obj("count" -> JsNumber(10 + pass)))) else kept
    }
    val outputs = elements("outputs").map(pick(_, "id", "name", "kind", "nodeStepId", "rootId", "config"))
    obj("baseFingerprint" -> read.fields("fingerprint"), "steps" -> JsArray(steps), "outputs" -> JsArray(outputs))
  }

  "the shared request lists" should {
    "name only requests this spec knows how to build (guard)" in {
      val placeholders = lists.values.flatten.flatMap(":[a-zA-Z]+".r.findAllIn).toSet
      placeholders shouldBe Set(":pipelineId", ":stepId", ":outputId", ":sourceId", ":runId")
      NotMounted.subsetOf(lists("sent").toSet) shouldBe true
      lists("sent") should contain allOf (Run, Load)
    }
  }

  for ((name, pick) <- Seq[(String, () => World)]("billed root" -> (() => rootWorld), "billed joined source" -> (() => joinWorld))) {
    s"a pipeline with a $name" should {
      for (template <- Seq(
          "GET /api/pipelines/:pipelineId/steps/:stepId/preview",
          "POST /api/pipelines/:pipelineId/preview",
          "POST /api/pipelines/:pipelineId/preview?outputId=:outputId",
          "GET /api/data-sources/:sourceId/sample"))
        s"refuse $template without a read" in {
          lists("refused") should contain(template)
          assertRefused(template, pick())
        }

      "create an Output on a node that has no rows yet without a read" in {
        val w = pick()
        val bare = addStep(w.pipelineId, Limit)
        resetReads()
        addOutput(w.pipelineId, bare, "new")
        report(s"${w.label}: Output create", 201)
        withClue("reads of the billed source after an Output create: ") { billedReads shouldBe 0 }
      }
    }
  }

  "a row written to the dataset of a pipeline that joins a billed source" should {
    "start no run and read nothing" in {
      val w = joinWorld
      val runsBefore = runCount(w.pipelineId)
      resetReads()
      sendOk(POST, s"/api/data-sources/$joinRootId/rows", Some(obj("rows" -> JsArray(JsArray(str("bob"))))))
      val runs = fireAutoRuns(w.pipelineId)
      report("billed join: dataset row write", 200)
      withClue("reads of the billed source after a dataset write: ") { billedReads shouldBe 0 }
      runs shouldBe runsBefore
      pendingAutoRun(w.pipelineId) shouldBe false
    }
  }

  "the requests the editor may send" should {
    for ((name, pick) <- Seq[(String, () => World)]("billed root" -> (() => rootWorld), "billed joined source" -> (() => joinWorld)))
      s"read a $name only when asked, once per sample load" in {
        val w = pick()
        val first = walk(w, pass = 1)
        withClue("reads per request before any load: ") { first.filter(_._2 > 0) shouldBe empty }

        resetReads()
        val (method, uri) = request(Load, w)
        val (status, body) = send(method, uri)
        report(s"${w.label}: $Load", status)
        withClue(s"$body: ") { status shouldBe 200 }
        billedReads shouldBe 1

        withClue("reads per request after the load: ") { walk(w, pass = 2).filter(_._2 > 0) shouldBe empty }

        resetReads()
        sendOk(POST, s"/api/pipelines/${w.pipelineId}/run")
        report(s"${w.label}: $Run", 200)
        billedReads shouldBe 1
      }
  }

  "a pipeline over a Snowflake source" should {
    "read it only when asked: nothing on open, step select, Output preview, save or joined use" in {
      val root   = snowflakeSource("sf events")
      val joined = snowflakeSource("sf lookup")
      val join   = obj("type" -> str("join"), "config" -> obj(
        "secondaryInput" -> obj("kind" -> str("source"), "dataSourceId" -> str(joined)), "joinKey" -> str("name"), "joinType" -> str("inner")))
      // Each build runs its pipeline once, a read the user asked for.
      val worlds = Seq(world("snowflake root", root, root, Limit), world("snowflake join", datasetSource("sf names"), joined, join))

      for (w <- worlds) {
        lists("refused").foreach(assertRefused(_, w))
        resetReads()
        addOutput(w.pipelineId, addStep(w.pipelineId, Limit), "sf new")
        withClue(s"${w.label}: an Output create: ") { snowflake.requests shouldBe 0 }
        withClue(s"${w.label}: reads before any load: ") { walk(w, pass = 1).filter(_._2 > 0) shouldBe empty }

        resetReads()
        val (method, uri)  = request(Load, w)
        val (status, body) = send(method, uri)
        report(s"${w.label}: $Load", status)
        withClue(s"$body: ") { status shouldBe 200 }
        billedReads shouldBe 1
        snowflake.problems shouldBe empty

        withClue(s"${w.label}: reads after the load: ") { walk(w, pass = 2).filter(_._2 > 0) shouldBe empty }

        resetReads()
        sendOk(POST, s"/api/pipelines/${w.pipelineId}/run")
        report(s"${w.label}: $Run", 200)
        billedReads shouldBe 1
      }
    }
  }

  "a pipeline over a REST source (control)" should {
    "be previewed, sampled and backfilled with the reads it had before" in {
      val rest = restSource("control")
      val w    = world("rest control", rest, rest, Limit)
      def counted(label: String)(call: => Unit): (String, Int) = {
        resetReads()
        call
        println(s"HEL2288-COUNT [rest control: $label] calls=${restCalls.get}")
        label -> restCalls.get
      }
      val counts = lists("refused").map(t => counted(t) { val (m, u) = request(t, w); sendOk(m, u); () }) :+
        counted("Output create") { addOutput(w.pipelineId, addStep(w.pipelineId, Limit), "new"); () }
      // Measured on unchanged code (red-run/backend.txt): one call each.
      counts.map(_._2) shouldBe Vector(1, 1, 1, 1, 1)
      billedReads shouldBe 0
    }
  }
}
