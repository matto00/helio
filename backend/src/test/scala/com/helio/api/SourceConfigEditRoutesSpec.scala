package com.helio.api

import com.helio.api.http.{AuthDirectives, SessionCookies}
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.model.{AuthenticatedUser, UserId}
import com.helio.infrastructure.persistence.auth.{UserPreferenceRepository, UserRepository, UserSessionRepository}
import com.helio.infrastructure.storage.{FileSystem, ListPage}
import com.helio.spark.{PipelineRunCache, SparkJobSubmitter}
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.{CreateEnvelopeAssertions, JsonSchemaValidation, OutputHistoryApiHarness}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, HttpMethods, HttpRequest, StatusCodes}
import org.apache.pekko.http.scaladsl.model.headers.{Cookie, RawHeader}
import org.apache.pekko.http.scaladsl.server.Route
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.nio.file.{Files, Paths}
import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

/** HEL-1907: `PATCH /api/data-sources/:id` with `config`, through the production `ApiRoutes` wiring (so a PATCH handler that still shadows the
 *  config-edit one, or a missing wiring, fails HERE), and the server half of the wire seam: the request bodies and the real responses the
 *  committed fixtures under `shared-test-fixtures/source-config-edit/` hold, which the web client and helio-mcp tests read. Regenerate with
 *  `HEL1907_WRITE_FIXTURE=1 sbt "testOnly *SourceConfigEditRoutesSpec"`. */
class SourceConfigEditRoutesSpec extends AnyWordSpec with Matchers with HelioRouteTest with BeforeAndAfterAll with OutputHistoryApiHarness
    with CreateEnvelopeAssertions {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  override protected def harnessEc: ExecutionContext     = typedSystem.executionContext

  private var ownerId, editorId, strangerId: String = _
  private var tokens: Map[String, String]           = Map.empty
  private var api: Route                            = _
  private val dir                                   = Paths.get("../shared-test-fixtures/source-config-edit")
  private val instant                               = "[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9:.]+Z".r

  private val stubSessions: UserSessionRepository = new UserSessionRepository {
    override def findValidSession(t: String): Future[Option[AuthenticatedUser]] = Future.successful(tokens.get(t).map(id => AuthenticatedUser(UserId(id))))
  }
  private val stubFs: FileSystem = new FileSystem {
    def write(path: String, bytes: Array[Byte]): Future[Unit] = Future.successful(())
    def read(path: String): Future[Array[Byte]]                = Future.successful(Array.empty)
    def delete(path: String): Future[Unit]                     = Future.successful(())
    def exists(path: String): Future[Boolean]                  = Future.successful(false)
    def list(prefix: String, cursor: Option[String] = None, pageSize: Int = 1000): Future[ListPage] = Future.successful(ListPage(Seq.empty, None))
  }

  /** The stub host: `/named` has an extra column, `/fail` is down, anything else holds one `id` column. */
  private val driver = new RestApiConnectorDriver(Some(cfg => Future.successful(cfg.endpoint match {
    case "/named" => Right(JsArray(JsObject("id" -> JsNumber(1), "name" -> JsString("a"))))
    case "/fail"  => Left("HTTP 500")
    case _        => Right(JsArray(JsObject("id" -> JsNumber(1))))
  })))

  override def beforeAll(): Unit = {
    super.beforeAll()
    startHarness()
    ownerId = seedUser(); editorId = seedUser(); strangerId = seedUser()
    tokens = Seq(ownerId, editorId, strangerId).map(id => s"tok-$id" -> id).toMap
    api = new ApiRoutes(
      dashboardRepo, panelRepo, dataSourceRepo, permissionRepo, stubFs, driver, new UserRepository(db)(harnessEc), stubSessions,
      new UserPreferenceRepository(db)(harnessEc), pipelineRepo, stepRepo, new PipelineRunCache(), new SparkJobSubmitter("local", dataSourceRepo, pipelineRepo)(harnessEc),
      dbContext = ctx
    ).routes
  }
  override def afterAll(): Unit = { stopHarness(); super.afterAll() }

  private def seedRest(extra: String = ""): String = {
    val id = UUID.randomUUID().toString
    awaitDb(db.run(sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
      VALUES ($id, 'rest-src', 'rest_api', ${s"""{"connectorId":"c-x","endpoint":"/rows","queryParams":[]$extra}"""}, $ownerId::uuid, now(), now())"""))
    id
  }

  private def patch(user: String, id: String, body: String) = {
    val req = HttpRequest(method = HttpMethods.PATCH, uri = s"/api/data-sources/$id", entity = HttpEntity(ContentTypes.`application/json`, body))
    req.addHeader(Cookie(SessionCookies.Name -> s"tok-$user")).addHeader(RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue))
  }

  private def storedRowCap(id: String): Option[Int] =
    awaitDb(db.run(sql"SELECT config->>'rowCap' FROM data_sources WHERE id = $id".as[Option[String]].head)).map(_.toInt)

  private def errors(schemaPath: String, doc: JsValue): Vector[String] = JsonSchemaValidation.validationErrors(JsonSchemaValidation.compile(schemaPath), doc.compactPrint)

  private def fixture(name: String, produced: JsValue, schemaPath: String, id: String): JsValue = {
    val norm = instant.replaceAllIn(produced.compactPrint.replace(id, "{{SOURCE_1}}"), "2026-01-01T00:00:00Z").parseJson
    val path = dir.resolve(name)
    if (sys.env.contains("HEL1907_WRITE_FIXTURE")) { Files.createDirectories(dir); Files.writeString(path, norm.prettyPrint + "\n") }
    val fx = Files.readString(path).parseJson
    withClue(s"fixture $name differs from what the real routes write: ")(fx shouldBe norm)
    withClue(s"fixture $name vs $schemaPath: ")(errors(schemaPath, fx) shouldBe empty)
    fx
  }

  "PATCH /api/data-sources/:id through the production routes" should {
    "apply a config patch and answer with the create response shape" in {
      val id = seedRest()
      patch(ownerId, id, """{"config":{"rowCap":2000}}""") ~> api ~> check {
        status shouldBe StatusCodes.OK
        val body = responseAs[String].parseJson.asJsObject
        body.fields.keySet should contain("source")
        body.fields("source").asJsObject.fields("config").asJsObject.fields("rowCap") shouldBe JsNumber(2000)
      }
      storedRowCap(id) shouldBe Some(2000)
    }

    "answer a name-only patch with the data source itself, as before" in {
      val id = seedRest()
      patch(ownerId, id, """{"name":"renamed"}""") ~> api ~> check {
        status shouldBe StatusCodes.OK
        val body = responseAs[String].parseJson.asJsObject
        (body.fields.keySet.contains("source"), body.fields("name")) shouldBe ((false, JsString("renamed")))
      }
    }

    "still rename a source whose stored rowCap is over the ceiling, and refuse a config edit of it" in {
      val id = seedRest(""","rowCap":25001""")
      patch(ownerId, id, """{"name":"renamed"}""") ~> api ~> check(status shouldBe StatusCodes.OK)
      patch(ownerId, id, """{"config":{"endpoint":"/v2"}}""") ~> api ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[String] should include("rowCap")
      }
    }

    "give an editor grantee, a stranger and an unknown id the identical 404 body" in {
      val id = seedRest()
      awaitDb(db.run(sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at) VALUES ('data_source', $id, $editorId::uuid, 'editor', now())"""))
      val bodies = Seq(editorId -> id, strangerId -> id, ownerId -> UUID.randomUUID().toString).map { case (u, target) =>
        patch(u, target, """{"config":{"rowCap":2000}}""") ~> api ~> check { status shouldBe StatusCodes.NotFound; responseAs[String] }
      }
      bodies.distinct should have size 1
      storedRowCap(id) shouldBe None
    }

    "answer a malformed config with a 400 that never echoes the value" in {
      val id = seedRest()
      patch(ownerId, id, """{"config":{"headers":5}}""") ~> api ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[String] should include("headers")
      }
      patch(ownerId, id, """{"config":"x"}""") ~> api ~> check(status shouldBe StatusCodes.BadRequest)
    }
  }

  "a config edit that re-infers" should {
    "answer with the column list once" in {
      val id = seedRest()
      patch(ownerId, id, """{"config":{"endpoint":"/named"}}""") ~> api ~> check {
        status shouldBe StatusCodes.OK
        assertListOnce(responseAs[String], responseEntity, Seq("id", "name"))
      }
    }

    "answer a failed re-read with the previous list in the source, and a tuning-only edit likewise (guard)" in {
      val id = seedRest()
      // The body is read: a streamed answer nobody takes keeps its rows-pool charge for up to 80 s, into later suites of the same JVM.
      patch(ownerId, id, """{"config":{"endpoint":"/named"}}""") ~> api ~> check {
        status shouldBe StatusCodes.OK
        responseAs[String] should include("name")
      }
      Seq("""{"config":{"endpoint":"/fail"}}""", """{"config":{"rowCap":2000}}""").foreach { edit =>
        patch(ownerId, id, edit) ~> api ~> check {
          val body = responseAs[String].parseJson.asJsObject
          body.fields.keySet should not contain "inferredSchema"
          body.fields("source").asJsObject.fields("inferredSchema").asInstanceOf[JsArray].elements should have size 2
        }
      }
    }
  }

  "the create response contract" should {
    "refuse a body that carries both copies of the list, and accept the fixture as it is" in {
      val schema  = "sources/create-source-response.schema.json"
      val fixture = Files.readString(dir.resolve("response-change-endpoint.json")).replace("{{SOURCE_1}}", "s-1").parseJson.asJsObject
      val source  = fixture.fields("source").asJsObject
      val columns = fixture.fields("inferredSchema").asJsObject.fields("fields")
      val both    = JsObject(fixture.fields.updated("source", JsObject(source.fields.updated("inferredSchema", columns))))
      errors(schema, fixture) shouldBe empty
      errors(schema, both) should not be empty
      errors(schema, JsObject(both.fields - "inferredSchema")) shouldBe empty
    }
  }

  "the source-config-edit wire (server half)" should {
    "write requests and responses equal to the committed fixtures" in {
      val cases = Seq(
        ("add-pagination", """{"config":{"pagination":{"style":"link"}}}"""),
        ("reset-row-cap", """{"config":{"rowCap":null}}"""),
        ("change-endpoint", """{"config":{"endpoint":"/named"}}"""),
        ("fetch-error", """{"config":{"endpoint":"/fail"}}""")
      )
      cases.foreach { case (name, body) =>
        val id = seedRest(""","rowCap":2000""")
        fixture(s"request-$name.json", body.parseJson, "sources/patch-data-source-request.schema.json", id)
        patch(ownerId, id, body) ~> api ~> check {
          status shouldBe StatusCodes.OK
          fixture(s"response-$name.json", responseAs[String].parseJson, "sources/create-source-response.schema.json", id)
        }
      }
    }
  }
}
