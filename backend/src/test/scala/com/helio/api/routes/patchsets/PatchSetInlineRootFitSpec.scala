package com.helio.api.routes.patchsets

import com.helio.api.protocols.sources.SqlSourceConfigPayload
import com.helio.api.routes.pipelines.{PipelineApplyProposalSpecBase, WideSchemaReadFixture}
import com.helio.domain.connectors.SchemaUnits
import com.helio.domain.engine.SchemaReadLimits
import com.helio.domain.model.{AuthenticatedUser, DataSourceId, UserId}
import com.helio.domain.steps.LimitConfig
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.testsupport.{RecordingRowsPool, SqlTestTls}
import org.apache.pekko.http.scaladsl.model.{HttpRequest, StatusCode, StatusCodes}
import org.apache.pekko.http.scaladsl.testkit.RouteTestTimeout
import org.scalatest.concurrent.Eventually
import org.scalatest.time.{Millis, Seconds, Span}
import slick.jdbc.PostgresProfile.api._
import spray.json._

import scala.concurrent.duration._

/** HEL-2239: an inline SQL root of a patch set's pipeline create claims rows for its schema read (about 33 MiB on PostgreSQL) as the create runs, after
 *  earlier edits are written. The set is judged whole before its first write: it applies in every edit order, or is refused too wide (422) in every order
 *  by preview and apply alike, with nothing written. */
class PatchSetInlineRootFitSpec extends PipelineApplyProposalSpecBase with WideSchemaReadFixture with Eventually {

  override protected val userId = "00000000-0000-0000-0000-00000000239f"

  /** Holds a 25,000-column rename beside the SQL claim only once the edit's parsed list is given back; never holds a 50,000-column one beside it. */
  private val pool = new RecordingRowsPool(44L * 1024L * 1024L)

  override protected def schemaUnits: SchemaUnits = pool.units()

  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(30, Seconds), Span(100, Millis))

  private implicit val routeTimeout: RouteTestTimeout = RouteTestTimeout(60.seconds)

  private lazy val repo = new DataSourceRepository(systemDb)

  private var fits    = ""
  private var tooWide = ""
  private var narrow  = ""

  override def beforeAll(): Unit = {
    super.beforeAll()
    fits = seedStoredSchemaSource("inline-fits", 25000)
    tooWide = seedStoredSchemaSource("inline-too-wide", 50000)
    narrow = seedStoredSchemaSource("inline-narrow", 5)
  }

  private def rename(id: String, name: String): String =
    s"""{"target":{"kind":"dataSource","id":"$id"},"op":"update","patch":{"name":"$name"}}"""

  private def deletePipeline(id: String): String = s"""{"target":{"kind":"pipeline","id":"$id"},"op":"delete"}"""

  private def sqlRoot: String = SqlTestTls
    .insecure(SqlSourceConfigPayload("postgresql", "localhost", sqlPort, "postgres", "postgres", "postgres", "SELECT 'a'::text AS name, 1 AS score"))
    .toJson.compactPrint

  private def createOverSql(name: String): String =
    s"""{"target":{"kind":"pipeline"},"op":"create","patch":{"name":"$name","roots":[{"type":"sql","name":"$name-root","clientId":"r0",
        "sqlConfig":$sqlRoot}],"steps":[{"clientId":"s1","type":"limit","config":{"count":5},"rootClientId":"r0"}],
        "outputs":[{"nodeClientId":"s1","name":"o","kind":"chart","config":{"chartType":"bar","fieldMapping":{"xAxis":"name","yAxis":"score"}}}]}}"""

  private def set(edits: String*): String = edits.mkString("""{"edits":[""", ",", "]}")

  private def post(path: String, body: String): HttpRequest = Post(path, json(body)).addHeader(sessionCookie).addHeader(csrfHeader)

  private def answered(request: HttpRequest): (StatusCode, String) = request ~> routes ~> check((status, responseAs[String]))

  private def preview(edits: Seq[String]): (StatusCode, String) = answered(post("/api/patch-sets/preview", set(edits: _*)))
  private def applySet(edits: Seq[String]): (StatusCode, String) = answered(post("/api/patch-sets/apply", set(edits: _*)))

  private def appliedCleanly(result: (StatusCode, String)): Unit = {
    withClue(result._2.take(600))(result._1 shouldBe StatusCodes.OK)
    result._2.parseJson.asJsObject.fields.get("failure").filterNot(_ == JsNull) shouldBe None
    ()
  }

  private def restored(): Unit = { eventually(pool.inUse shouldBe 0L); pool.resetPeak() }

  private def nameOf(id: String): String = await(repo.findByIdOwned(DataSourceId(id), AuthenticatedUser(UserId(userId)))).get.name

  private def pipelinesNamed(name: String): Int = await(systemDb.withSystemContext(sql"SELECT count(*) FROM pipelines WHERE name = $name".as[Int].head))

  private def doomedPipeline(name: String): String = seedChain(userId, name, narrow, Vector("limit" -> LimitConfig(10)))._1

  "a rename of a wide source beside a pipeline create over an inline SQL root" should {
    "preview and apply in either order when the set fits without the edit's parsed list" in {
      Seq(true, false).foreach { renameFirst =>
        val tag     = s"inline-ok-$renameFirst"
        val doomed  = doomedPipeline(s"$tag-doomed")
        val renamed = rename(fits, s"$tag-renamed")
        val create  = createOverSql(s"$tag-created")
        val edits   = deletePipeline(doomed) +: (if (renameFirst) Seq(renamed, create) else Seq(create, renamed))

        val (status, body) = preview(edits)
        withClue(s"preview, rename first = $renameFirst: ${body.take(600)}")(status shouldBe StatusCodes.OK)
        restored()

        withClue(s"apply, rename first = $renameFirst: ")(appliedCleanly(applySet(edits)))
        pipelinesNamed(s"$tag-doomed") shouldBe 0
        pipelinesNamed(s"$tag-created") shouldBe 1
        nameOf(fits) shouldBe s"$tag-renamed"
        restored()
      }
    }

    "be refused too wide in every order when an Output of the set also reads the renamed source, whose parsed list is then kept" in {
      val (pipeline, steps) = seedChain(userId, "inline-read-pipe", fits, Vector("limit" -> LimitConfig(10)))
      val before            = nameOf(fits)
      val renamed           = rename(fits, "inline-read-renamed")
      val create            = createOverSql("inline-read-created")
      val output            = s"""{"target":{"kind":"output","parentId":"$pipeline"},"op":"create","patch":{"name":"inline-read-out","kind":"table","nodeStepId":"${steps.last}"}}"""
      Seq(renamed, create, output).permutations.foreach { edits =>
        Seq(applySet _, preview _).foreach { call =>
          val (status, body) = call(edits)
          withClue(body.take(600))(status shouldBe StatusCodes.UnprocessableEntity)
          body should include(SchemaReadLimits.TooWideMessage)
          pipelinesNamed("inline-read-created") shouldBe 0
          nameOf(fits) shouldBe before
          restored()
        }
      }
    }

    "be refused too wide by preview and apply in either order when it cannot fit, with nothing written" in {
      val before = nameOf(tooWide)
      Seq(true, false).foreach { renameFirst =>
        val tag     = s"inline-wide-$renameFirst"
        val doomed  = doomedPipeline(s"$tag-doomed")
        val renamed = rename(tooWide, s"$tag-renamed")
        val create  = createOverSql(s"$tag-created")
        val edits   = deletePipeline(doomed) +: (if (renameFirst) Seq(renamed, create) else Seq(create, renamed))

        // The apply first: it is the one that writes.
        Seq("apply" -> applySet _, "preview" -> preview _).foreach { case (what, call) =>
          val (status, body) = call(edits)
          withClue(s"$what, rename first = $renameFirst: ")(pipelinesNamed(s"$tag-doomed") shouldBe 1)
          withClue(s"$what, rename first = $renameFirst: ${body.take(600)}")(status shouldBe StatusCodes.UnprocessableEntity)
          body should include(SchemaReadLimits.TooWideMessage)
          pipelinesNamed(s"$tag-created") shouldBe 0
          nameOf(tooWide) shouldBe before
          restored()
        }
      }
    }
  }
}
