package com.helio.api.routes.sources

import com.helio.api._
import com.helio.domain.connectors.{FakePgTlsServer, SqlTls}
import com.helio.testkit.{HelioRouteTest, TempDirectorySupport}
import org.apache.pekko.http.scaladsl.model._
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.UUID

/** HEL-1864 D4/D6: over HTTP, a `verify` SQL source whose server offers no TLS (a fake answering `N`) is refused with the exact curated
 *  `SqlTls.RefusedMessage` on every surface: the connection test `error`, create and config-PATCH `fetchError` (both `201`/`200`, the message in the
 *  envelope), and `422` on the sample route, a dry run, a step preview and an Output preview (named for the source). */
class SqlTlsRoutesSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with TempDirectorySupport
    with DataSourceRoutesFixtures {

  private val fake    = new FakePgTlsServer(None)
  private val message = SqlTls.RefusedMessage
  override def afterAll(): Unit = { fake.close(); super.afterAll() }

  private def json(s: String) = HttpEntity(ContentTypes.`application/json`, s)
  private def config(port: Int, name: String = "tls-route") =
    s"""{"name":"$name","type":"sql","config":{"dialect":"postgresql","host":"localhost","port":$port,"database":"postgres","user":"u","password":"p","query":"SELECT 1","tlsMode":"verify"}}"""

  private def createSource(name: String): String = {
    var id = ""
    Post("/api/sources", json(config(fake.port, name))) ~> routes() ~> check {
      status shouldBe StatusCodes.Created
      id = responseAs[String].parseJson.asJsObject.fields("source").asJsObject.fields("id").convertTo[String]
    }
    id
  }

  private def stepIdOf(pipelineId: String): String =
    await(db.run(sql"SELECT id FROM pipeline_steps WHERE pipeline_id = $pipelineId LIMIT 1".as[String].head))

  "a verify SQL source over HTTP" should {

    "report the exact message as the connection test error" in {
      Post("/api/sources/test", json(config(fake.port))) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val body = responseAs[String].parseJson.asJsObject
        body.fields("ok") shouldBe JsBoolean(false)
        body.fields("error") shouldBe JsString(message)
      }
    }

    "carry the exact message as the create fetchError" in {
      Post("/api/sources", json(config(fake.port, "tls-create"))) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        responseAs[String].parseJson.asJsObject.fields("fetchError") shouldBe JsString(message)
      }
    }

    "carry the exact message as the config PATCH fetchError for a data-shaping key" in {
      val id = createSource("tls-patch")
      Patch(s"/api/data-sources/$id", json("""{"config":{"query":"SELECT 2"}}""")) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        responseAs[String].parseJson.asJsObject.fields("fetchError") shouldBe JsString(message)
      }
    }

    "answer the sample route 422 with the source-named message" in {
      val id = createSource("tls-sample")
      Get(s"/api/data-sources/$id/sample") ~> routes() ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        responseAs[String].parseJson.asJsObject.fields("message") shouldBe JsString(s"""Source "tls-sample": $message""")
      }
    }

    "answer a dry run, a step preview and an Output preview 422 with the source-named message" in {
      val id  = createSource("tls-run")
      val pid = seedSoleRootPipeline(id, "tls-pipeline")
      seedStep(pid, "limit", """{"count":10}""")
      val expected = JsString(s"""Source "tls-run": $message""")
      Post(s"/api/pipelines/$pid/run?dry=true") ~> routes() ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        responseAs[String].parseJson.asJsObject.fields("message") shouldBe expected
      }
      Get(s"/api/pipelines/$pid/steps/${stepIdOf(pid)}/preview") ~> routes() ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        responseAs[String].parseJson.asJsObject.fields("message") shouldBe expected
      }
      // An Output bound to the root itself: the source-level preview site, beside the step-level one above.
      val rootId = await(db.run(sql"SELECT id FROM pipeline_roots WHERE pipeline_id = $pid LIMIT 1".as[String].head))
      await(db.run(
        sqlu"""INSERT INTO outputs (id, pipeline_id, root_id, owner_id, name, kind)
               VALUES (${UUID.randomUUID().toString}, $pid, $rootId, $testUserId::uuid, 'o', 'table')"""
      ))
      Post(s"/api/pipelines/$pid/preview") ~> routes() ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        responseAs[String].parseJson.asJsObject.fields("message") shouldBe expected
      }
    }
  }
}
