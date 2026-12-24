package com.helio.api.routes.patchsets

import com.helio.api.routes.pipelines.{PipelineApplyProposalSpecBase, WideSchemaReadFixture}
import com.helio.domain.connectors.{RestApiConnectorDriver, SchemaUnits}
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.domain.engine.{SchemaReadLimits, SourceReadLimits}
import com.helio.domain.model.{AuthenticatedUser, DataSourceId, UserId}
import com.helio.domain.steps.LimitConfig
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.testsupport.RecordingRowsPool
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{HttpRequest, StatusCode, StatusCodes}
import org.apache.pekko.http.scaladsl.testkit.RouteTestTimeout
import org.scalatest.BeforeAndAfterEach
import org.scalatest.concurrent.Eventually
import org.scalatest.time.{Millis, Seconds, Span}
import slick.jdbc.PostgresProfile.api._
import spray.json._
import spray.json.DefaultJsonProtocol._

import java.util.UUID
import scala.concurrent.Future
import scala.concurrent.duration._

/** HEL-2239: a patch-set request of several writes that is refused for a column list is refused whole. An apply claims every list its later writes need
 *  before its first write, and an undo claims the lists of all its data-source restores before it restores anything, so a refusal (busy or too wide) leaves
 *  nothing half done and a retry works. */
class PatchSetAllOrNothingSpec extends PipelineApplyProposalSpecBase with WideSchemaReadFixture with Eventually with BeforeAndAfterEach {

  override protected val userId = "00000000-0000-0000-0000-00000000239e"

  /** A list of 25,000 columns is about 6 MiB, and about 13 MiB with a patch-set edit's copy: one edit and one more list do not fit this pool. */
  private val pool = new RecordingRowsPool(16L * 1024L * 1024L)

  override protected def schemaUnits: SchemaUnits = pool.units()

  /** `/wide` answers one row of 20,000 fields; every other URL the fixture's two. */
  override protected def restDriver(connectorRepo: ConnectorRepository, credentialRepo: ConnectorCredentialRepository): RestApiConnectorDriver =
    new RestApiConnectorDriver(Some { config =>
      val fields =
        if (config.endpoint == "/wide") (1 to 20000).map(i => s"f$i" -> (JsNumber(1): JsValue))
        else Seq("name" -> JsString("alice"), "score" -> JsNumber(1))
      Future.successful(Right(JsArray(JsObject(fields: _*))))
    })(system.toTyped)

  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(30, Seconds), Span(100, Millis))

  private implicit val routeTimeout: RouteTestTimeout = RouteTestTimeout(60.seconds)

  private val Columns = 25000

  private lazy val repo = new DataSourceRepository(systemDb)

  private var wideA   = ""
  private var wideB   = ""
  private var narrow  = ""
  private var onA     = ""
  private var onAStep = ""

  /** A rename of this one fits the pool alone, but not beside the 1 MiB an inline REST root's list takes. */
  private var snug = ""

  /** Too wide to be held beside another edit's kept copy. */
  private var wider = ""

  override def beforeAll(): Unit = {
    super.beforeAll()
    wideA = seed("whole-wide-a", Columns)
    wideB = seed("whole-wide-b", Columns)
    snug = seed("whole-snug", 27500)
    wider = seed("whole-wider", 40000)
    narrow = seed("whole-narrow", 5)
    val (pipeline, steps) = seedChain(userId, "whole-pipe-a", wideA, Vector("limit" -> LimitConfig(10)))
    onA = pipeline
    onAStep = steps.last
  }

  /** A case that failed leaves no limit on the pool for the next. */
  override def beforeEach(): Unit = { super.beforeEach(); pool.limitTo(None) }

  private def seed(name: String, columns: Int): String = {
    val id = UUID.randomUUID().toString
    await(systemDb.withSystemContext(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at, inferred_schema)
             VALUES ($id, $name, 'csv', '{"path":"w.csv"}'::jsonb, $userId::uuid, now(), now(),
                     (SELECT jsonb_agg(jsonb_build_object('name', 'sleeper_f' || lpad(i::text, 7, '0'), 'type', 'integer') ORDER BY i)
                        FROM generate_series(1, $columns) AS g(i)))"""
    ))
    id
  }

  private def reseed(id: String): Unit = {
    await(systemDb.withSystemContext(
      sqlu"""UPDATE data_sources SET inferred_schema = (SELECT jsonb_agg(jsonb_build_object('name', 'sleeper_f' || lpad(i::text, 7, '0'), 'type', 'integer') ORDER BY i)
               FROM generate_series(1, $Columns) AS g(i)) WHERE id = $id"""
    ))
    ()
  }

  private def rename(id: String, name: String): String =
    s"""{"target":{"kind":"dataSource","id":"$id"},"op":"update","patch":{"name":"$name"}}"""

  private def output(name: String): String =
    s"""{"target":{"kind":"output","parentId":"$onA"},"op":"create","patch":{"name":"$name","kind":"table","nodeStepId":"$onAStep"}}"""

  private def deletePipeline(id: String): String = s"""{"target":{"kind":"pipeline","id":"$id"},"op":"delete"}"""

  private def createPipeline(source: String, name: String): String =
    s"""{"target":{"kind":"pipeline"},"op":"create","patch":{"name":"$name","roots":[{"sourceId":"$source","clientId":"r0"}],
        "steps":[{"clientId":"s1","type":"limit","config":{"count":5},"rootClientId":"r0"}],"outputs":[{"nodeClientId":"s1","name":"o","kind":"table"}]}}"""

  private def set(edits: String*): String = edits.mkString("""{"edits":[""", ",", "]}")

  private def post(path: String, body: String): HttpRequest = Post(path, json(body)).addHeader(sessionCookie).addHeader(csrfHeader)

  private def answered(request: HttpRequest): (StatusCode, String) = request ~> routes ~> check((status, responseAs[String]))

  private def preview(edits: String*): (StatusCode, String) = answered(post("/api/patch-sets/preview", set(edits: _*)))
  private def applySet(edits: String*): (StatusCode, String) = answered(post("/api/patch-sets/apply", set(edits: _*)))

  private def appliedCleanly(result: (StatusCode, String)): JsObject = {
    withClue(result._2.take(400))(result._1 shouldBe StatusCodes.OK)
    val body = result._2.parseJson.asJsObject
    body.fields.get("failure").filterNot(_ == JsNull) shouldBe None
    body
  }

  private def undo(applied: JsObject): (StatusCode, String) =
    answered(post(s"/api/patch-sets/${applied.fields("applicationId").convertTo[String]}/undo", "{}"))

  private def statuses(result: (StatusCode, String)): Seq[String] = {
    withClue(result._2.take(400))(result._1 shouldBe StatusCodes.OK)
    result._2.parseJson.asJsObject.fields("edits").asInstanceOf[JsArray].elements.map(_.asJsObject.fields("status").convertTo[String])
  }

  private def restored(): Unit = { eventually(pool.inUse shouldBe 0L); pool.limitTo(None); pool.resetPeak() }

  private def nameOf(id: String): String = await(repo.findByIdOwned(DataSourceId(id), AuthenticatedUser(UserId(userId)))).get.name

  private def outputsNamed(name: String): Int = await(systemDb.withSystemContext(sql"SELECT count(*) FROM outputs WHERE name = $name".as[Int].head))

  private def pipelinesNamed(name: String): Int = await(systemDb.withSystemContext(sql"SELECT count(*) FROM pipelines WHERE name = $name".as[Int].head))

  "an undo of a rename and an Output create" should {
    "restore neither on a full pool, and both on the retry" in {
      val before  = nameOf(wideA)
      val applied = appliedCleanly(applySet(rename(wideA, "whole-renamed"), output("whole-out")))
      restored()

      pool.limitTo(Some(0L))
      val (status, body) = undo(applied)
      withClue(body.take(400))(status shouldBe StatusCodes.ServiceUnavailable)
      body should include(SourceReadLimits.SourceRowsBusyMessage)
      nameOf(wideA) shouldBe "whole-renamed"
      outputsNamed("whole-out") shouldBe 1
      restored()

      statuses(undo(applied)) shouldBe Seq("restored", "restored")
      nameOf(wideA) shouldBe before
      outputsNamed("whole-out") shouldBe 0
      restored()
    }

    "restore neither when the source has since become too wide for the request" in {
      val before  = nameOf(wideA)
      val applied = appliedCleanly(applySet(rename(wideA, "whole-renamed-2"), output("whole-out-2")))
      restored()
      widen(wideA, "sleeper_f", 80000)

      try {
        val (status, body) = undo(applied)
        withClue(body.take(400))(status shouldBe StatusCodes.UnprocessableEntity)
        body should include(SchemaReadLimits.TooWideMessage)
        nameOf(wideA) shouldBe "whole-renamed-2"
        outputsNamed("whole-out-2") shouldBe 1
        restored()
      } finally reseed(wideA) // the seeded names exactly: the later cases are sized from them
      statuses(undo(applied)) shouldBe Seq("restored", "restored")
      nameOf(wideA) shouldBe before
      restored()
    }
  }

  "an apply whose later pipeline create cannot hold its root's list beside an edit's" should {
    "be refused before anything is written, a delete that could not be rolled back included" in {
      val (doomed, _) = seedChain(userId, "whole-doomed", narrow, Vector("limit" -> LimitConfig(10)))
      val edits       = Seq(deletePipeline(doomed), createPipeline(wider, "whole-created"), rename(wideA, "whole-never"))
      val before      = nameOf(wideA)

      // The apply first: it is the one that writes.
      Seq(applySet _, preview _).foreach { call =>
        val (status, body) = call(edits)
        pipelinesNamed("whole-doomed") shouldBe 1
        withClue(body.take(400))(status shouldBe StatusCodes.UnprocessableEntity)
        body should include(SchemaReadLimits.TooWideMessage)
        pipelinesNamed("whole-created") shouldBe 0
        nameOf(wideA) shouldBe before
        restored()
      }
    }

    "be refused the same way when an inline root's fetched list could not be held beside an edit's" in {
      val (doomed, _) = seedChain(userId, "whole-doomed-inline", narrow, Vector("limit" -> LimitConfig(10)))
      // The Output names fetched columns, so a create whose fetch is refused partway would fail after the delete.
      val inline =
        s"""{"target":{"kind":"pipeline"},"op":"create","patch":{"name":"whole-inline","roots":[{"type":"rest_api","name":"whole-inline-root","clientId":"r0",
            "restConfig":{"url":"https://rest.test/ok"}}],"steps":[{"clientId":"s1","type":"limit","config":{"count":5},"rootClientId":"r0"}],
            "outputs":[{"nodeClientId":"s1","name":"o","kind":"chart","config":{"chartType":"bar","fieldMapping":{"xAxis":"name","yAxis":"score"}}}]}}"""
      val before = nameOf(snug)

      val (status, body) = applySet(deletePipeline(doomed), inline, rename(snug, "whole-never-inline"))

      pipelinesNamed("whole-doomed-inline") shouldBe 1
      withClue(body.take(400))(status shouldBe StatusCodes.UnprocessableEntity)
      body should include(SchemaReadLimits.TooWideMessage)
      pipelinesNamed("whole-inline") shouldBe 0
      nameOf(snug) shouldBe before
      restored()
    }

    "apply many small inline REST roots, whose saves are held one at a time, and preview agrees" in {
      // Each root keeps about 1 MiB and its save takes about 1 MiB more: all ten saves together would not fit this pool, the largest does.
      val creates = (1 to 10).map { i =>
        s"""{"target":{"kind":"pipeline"},"op":"create","patch":{"name":"whole-many-$i","roots":[{"type":"rest_api","name":"whole-many-root-$i","clientId":"r0",
            "restConfig":{"url":"https://rest.test/ok"}}],"steps":[{"clientId":"s1","type":"limit","config":{"count":5},"rootClientId":"r0"}],
            "outputs":[{"nodeClientId":"s1","name":"o","kind":"chart","config":{"chartType":"bar","fieldMapping":{"xAxis":"name","yAxis":"score"}}}]}}"""
      }

      val (status, body) = preview(creates: _*)
      withClue(body.take(400))(status shouldBe StatusCodes.OK)
      restored()
      appliedCleanly(applySet(creates: _*))
      (1 to 10).map(i => pipelinesNamed(s"whole-many-$i")).sum shouldBe 10
      restored()
    }

    "be refused too wide in either order when an inline root's reply cannot be read beside an edit's copy" in {
      val inline =
        s"""{"target":{"kind":"pipeline"},"op":"create","patch":{"name":"whole-reply","roots":[{"type":"rest_api","name":"whole-reply-root","clientId":"r0",
            "restConfig":{"url":"https://rest.test/wide"}}],"steps":[{"clientId":"s1","type":"limit","config":{"count":5},"rootClientId":"r0"}],
            "outputs":[{"nodeClientId":"s1","name":"o","kind":"chart","config":{"chartType":"bar","fieldMapping":{"xAxis":"f1","yAxis":"f2"}}}]}}"""
      val before = nameOf(wideA)

      Seq(Seq(rename(wideA, "whole-never-reply"), inline), Seq(inline, rename(wideA, "whole-never-reply"))).foreach { edits =>
        Seq(applySet _, preview _).foreach { call =>
          val (status, body) = call(edits)
          withClue(body.take(400))(status shouldBe StatusCodes.UnprocessableEntity)
          body should include(SchemaReadLimits.TooWideMessage)
          pipelinesNamed("whole-reply") shouldBe 0
          nameOf(wideA) shouldBe before
          restored()
        }
      }
    }

    "apply a delete and a wide pipeline create that do fit" in {
      val (doomed, _) = seedChain(userId, "whole-doomed-fits", narrow, Vector("limit" -> LimitConfig(10)))
      appliedCleanly(applySet(deletePipeline(doomed), createPipeline(wideB, "whole-created-fits")))
      pipelinesNamed("whole-doomed-fits") shouldBe 0
      pipelinesNamed("whole-created-fits") shouldBe 1
      restored()
    }
  }
}
