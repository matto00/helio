package com.helio.api.routes.pipelines

import com.helio.domain.{RenameConfig, SelectConfig}
import com.helio.domain.connectors.SchemaUnits
import com.helio.domain.engine.{SchemaReadLimits, SourceReadLimits}
import com.helio.domain.model.{AuthenticatedUser, UserId, WorkspaceResourceType}
import com.helio.domain.steps.LimitConfig
import com.helio.infrastructure.persistence.sources.DataSourceRepository.SchemaParseCounters
import com.helio.services.pipelines.ContextSteps
import com.helio.testsupport.RecordingRowsPool
import org.apache.pekko.http.scaladsl.model.{HttpRequest, StatusCode, StatusCodes}
import org.scalatest.concurrent.Eventually
import org.scalatest.time.{Millis, Seconds, Span}
import spray.json._

import java.util.concurrent.atomic.AtomicInteger

/** HEL-2239 D3/D4 (tasks 3.1, 3.3): the analysis reads over a wide stored column list. Above the floor they claim the rows pool before they read, hold the
 *  claim until the body is written and give it back on every outcome; within the floor they take nothing, so a full pool never refuses them.
 *
 *  The routes open their units over a 16 MiB [[RecordingRowsPool]]. A list of 25,000 columns of 16 characters is estimated at about 6.8 MiB: one fits (and
 *  stays within half the pool), and each step that derives a list adds 1.2 MB. */
class WideSchemaAnalysisClaimSpec extends PipelineApplyProposalSpecBase with WideSchemaReadFixture with Eventually {

  override protected val userId = "00000000-0000-0000-0000-00000000239a"

  private val pool = new RecordingRowsPool(16L * 1024L * 1024L)

  override protected def schemaUnits: SchemaUnits = pool.units()

  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(30, Seconds), Span(100, Millis))

  private val Columns  = 25000
  private val Estimate = SchemaReadLimits.heldBytes(Columns, 16L * Columns)
  private val Full     = Some(0L)
  private val Limit: (String, Any) = "limit" -> LimitConfig(10)
  private def rename(i: Int): (String, Any) = "rename" -> RenameConfig(Map(f"sleeper_f$i%07d" -> s"renamed_$i"))

  private val listReads = new AtomicInteger(0)

  private var wideId   = ""
  private var narrowId = ""
  private var wide     = ""
  private var narrow   = ""
  private var wideStep = ""

  override def beforeAll(): Unit = {
    super.beforeAll()
    wideId = seedStoredSchemaSource("analysis-wide", Columns)
    narrowId = seedStoredSchemaSource("analysis-narrow", 10)
    val (w, steps) = seedChain(userId, "analysis-wide-pipe", wideId, Vector(Limit, rename(1)))
    wide = w
    wideStep = steps.last
    narrow = seedChain(userId, "analysis-narrow-pipe", narrowId, Vector(Limit, rename(1)))._1
    SchemaParseCounters.projectedReadHook = (id, _) => if (id == wideId) { listReads.incrementAndGet(); () }
  }

  override def afterAll(): Unit = {
    SchemaParseCounters.projectedReadHook = (_, _) => ()
    super.afterAll()
  }

  private def get(path: String): HttpRequest = Get(path).addHeader(sessionCookie).addHeader(csrfHeader)
  private def post(path: String, body: String): HttpRequest = Post(path, json(body)).addHeader(sessionCookie).addHeader(csrfHeader)

  private def answered(request: HttpRequest): (StatusCode, String) =
    request ~> routes ~> check((status, responseAs[String]))

  private def proposal(sourceId: String) = s"""{"pipelineName":"p","roots":[{"sourceId":"$sourceId","clientId":"r0"}],"steps":[],"outputs":[]}"""

  private final case class Read(label: String, request: (String, String) => HttpRequest)

  private val reads = Seq(
    Read("GET /api/pipelines/:id/analyze", (pipeline, _) => get(s"/api/pipelines/$pipeline/analyze")),
    Read("GET /api/pipelines/:id/capabilities", (pipeline, _) => get(s"/api/pipelines/$pipeline/capabilities")),
    Read("POST /api/pipelines/analyze-proposal", (_, source) => post("/api/pipelines/analyze-proposal", proposal(source)))
  )

  private def restored(): Unit = { eventually(pool.inUse shouldBe 0L); pool.limitTo(None); pool.resetPeak() }

  reads.foreach { read =>
    s"${read.label} over a wide source" should {
      "be refused busy on a full pool before any list is read, the pool unchanged" in {
        pool.limitTo(Full)
        val before = listReads.get
        val (status, body) = answered(read.request(wide, wideId))
        withClue(body.take(300))(status shouldBe StatusCodes.ServiceUnavailable)
        body should include(SourceReadLimits.SourceRowsBusyMessage)
        listReads.get shouldBe before
        restored()
      }

      "claim its estimate, answer and give the claim back" in {
        pool.resetPeak()
        val (status, body) = answered(read.request(wide, wideId))
        withClue(body.take(300))(status shouldBe StatusCodes.OK)
        body should include("sleeper_f0025000")
        pool.peak should be >= Estimate
        pool.refusals shouldBe 0
        restored()
      }
    }

    s"${read.label} over an ordinary source" should {
      "answer on a full pool and take no claim" in {
        pool.limitTo(Full)
        pool.resetPeak()
        val (status, body) = answered(read.request(narrow, narrowId))
        withClue(body.take(300))(status shouldBe StatusCodes.OK)
        pool.peak shouldBe 0L
        pool.refusals shouldBe 0
        restored()
      }
    }
  }

  "an analysis that cannot fit even alone" should {
    "be refused too wide for its lists, and for the lists its steps derive, with the pool restored" in {
      val huge = seedStoredSchemaSource("analysis-huge", 80000)
      val (tooWideList, _) = seedChain(userId, "analysis-huge-pipe", huge, Vector(Limit))
      val (tooWideDerived, _) = seedChain(userId, "analysis-derived-pipe", wideId, (1 to 10).map(rename).toVector)
      Seq(tooWideList, tooWideDerived).foreach { pipeline =>
        val (status, body) = answered(get(s"/api/pipelines/$pipeline/analyze"))
        withClue(body.take(300))(status shouldBe StatusCodes.UnprocessableEntity)
        body should include(SchemaReadLimits.TooWideMessage)
        restored()
      }
    }

    "give the claim back when the node asked for does not exist" in {
      answered(get(s"/api/pipelines/$wide/capabilities?stepId=no-such-step"))._1 shouldBe StatusCodes.NotFound
      restored()
    }
  }

  "a drifted baseline" should {
    "be charged when it is wide and the current list ordinary: refused on a full pool, answered with room" in {
      val (pipeline, _) = seedChain(userId, "analysis-wide-baseline", narrowId, Vector(Limit))
      setBaseline(pipeline, (1 to Columns).map(i => f"""{"name":"old_$i%07d","type":"string"}""").mkString("[", ",", "]"))
      pool.limitTo(Full)
      answered(get(s"/api/pipelines/$pipeline/analyze"))._1 shouldBe StatusCodes.ServiceUnavailable
      restored()
      val (status, body) = answered(get(s"/api/pipelines/$pipeline/analyze"))
      status shouldBe StatusCodes.OK
      body should include(f"old_$Columns%07d")
      pool.peak should be >= 117L * Columns // at least the removed names, past the small up-front claim
      restored()
    }

    "be answered when the baseline is narrow and the current list wide, with two deriving steps" in {
      val (pipeline, _) = seedChain(userId, "analysis-narrow-baseline", wideId, Vector(rename(1), rename(2)))
      setBaseline(pipeline, """[{"name":"gone","type":"string"}]""")
      val (status, body) = answered(get(s"/api/pipelines/$pipeline/analyze"))
      withClue(body.take(300))(status shouldBe StatusCodes.OK)
      val drift = body.parseJson.asJsObject.fields("sourceSchemaDrift").asJsObject
      drift.fields("addedColumns").asInstanceOf[JsArray].elements should have size Columns.toLong
      drift.fields("removedColumns") shouldBe JsArray(JsObject("name" -> JsString("gone"), "type" -> JsString("string")))
      restored()
    }
  }

  private def contextItems(body: String): Set[String] =
    body.parseJson.asJsObject.fields("items").asInstanceOf[JsArray].elements.map(_.asJsObject.fields("pipelineId").convertTo[String]).toSet

  "GET /api/pipelines/context-analyze" should {
    "read one wide source once for several pipelines and answer every one, giving the claim back" in {
      val more = (1 to 4).map(i => seedChain(userId, s"analysis-shared-$i", wideId, Vector(Limit, Limit))._1)
      pool.resetPeak()
      val before = listReads.get
      val (status, body) = answered(get("/api/pipelines/context-analyze"))
      status shouldBe StatusCodes.OK
      contextItems(body) should contain allElementsOf (more :+ narrow)
      listReads.get shouldBe before + 1
      pool.peak should be >= Estimate
      restored()
    }

    "leave out the wide pipelines on a full pool and still answer the ordinary ones" in {
      pool.limitTo(Full)
      val (status, body) = answered(get("/api/pipelines/context-analyze"))
      status shouldBe StatusCodes.OK
      contextItems(body) should contain(narrow)
      contextItems(body) should not contain wide
      restored()
    }
  }

  private def services = workspaceServices(pool.units())
  private def me = AuthenticatedUser(UserId(userId))

  "the workspace context" should {
    "list a selecting pipeline's columns, mark the wide ones, and give the claim back before it answers" in {
      val (selecting, _) = seedChain(userId, "analysis-selecting", wideId, Vector("select" -> SelectConfig(Vector("sleeper_f0000001", "sleeper_f0000002"))))
      pool.resetPeak()
      val before = listReads.get
      val assembled = await(services.context.assemble(me))
      listReads.get shouldBe before + 1
      pool.peak should be >= Estimate
      pool.inUse shouldBe 0L
      val byId = assembled.pipelines.map(p => p.id -> p).toMap
      byId(selecting).stepsError shouldBe None
      byId(selecting).steps.flatMap(_.outputColumns) shouldBe Vector("sleeper_f0000001", "sleeper_f0000002")
      byId(wide).steps shouldBe empty
      byId(wide).stepsError shouldBe Some(ContextSteps.TooWideMessage)
      byId(narrow).stepsError shouldBe None
      byId(narrow).steps should have size 2
    }

    "still list the ordinary pipelines on a full pool" in {
      pool.limitTo(Full)
      val assembled = await(services.context.assemble(me))
      val byId = assembled.pipelines.map(p => p.id -> p).toMap
      byId(narrow).stepsError shouldBe None
      byId(narrow).steps should have size 2
      byId(wide).stepsError shouldBe Some(ContextSteps.TooWideMessage)
      restored()
    }

    "give the assistant's detail of a wide pipeline its nodes without columns, and the reason" in {
      val detail = await(services.search.getResource(me, wide, WorkspaceResourceType.Pipeline)).fold(e => fail(e.message), identity)
      val text = detail.toString
      text should include(ContextSteps.TooWideMessage)
      text should not include "sleeper_f0000009"
      pool.inUse shouldBe 0L
    }
  }

  "a patch set that adds three Outputs to one wide pipeline" should {
    "preview and apply: each check gives its claim back before the next" in {
      def output(n: String) =
        s"""{"target":{"kind":"output","parentId":"$wide"},"op":"create","patch":{"name":"$n","kind":"table","nodeStepId":"$wideStep"}}"""
      val body = s"""{"edits":[${output("a")},${output("b")},${output("c")}]}"""
      val (previewStatus, previewBody) = answered(post("/api/patch-sets/preview", body))
      withClue(previewBody.take(300))(previewStatus shouldBe StatusCodes.OK)
      val (applyStatus, applyBody) = answered(post("/api/patch-sets/apply", body))
      withClue(applyBody.take(300))(applyStatus shouldBe StatusCodes.OK)
      eventually(pool.inUse shouldBe 0L)
    }
  }
}
