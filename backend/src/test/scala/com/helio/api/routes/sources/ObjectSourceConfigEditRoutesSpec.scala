package com.helio.api.routes.sources

import com.helio.api.routes.googlesheets.GoogleSheetsGrantFixture
import com.helio.domain.model._
import com.helio.infrastructure.crypto.TokenHashing
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.testsupport.FeatureFlagTestSupport
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.time.Instant
import java.util.UUID

/** HEL-2316: `PATCH /api/data-sources/:id` with `config` on a `gcs` or `s3` source through the production routes, with row-level security on.
 *  The stored credential id points nowhere, so the re-read ends before any request leaves the machine and is reported as `fetchError`. */
class ObjectSourceConfigEditRoutesSpec extends AnyWordSpec with Matchers with GoogleSheetsGrantFixture {

  private lazy val onRoutes: Route = buildRoutes(flags = FeatureFlagTestSupport.sheetsOn)

  private def credential() = ConnectorCredentialId(UUID.randomUUID().toString)

  private val kinds: Seq[(String, DataSourceId => DataSource)] = Seq(
    "gcs" -> (id => GcsSource(id, "g", UserId(userIdA), Instant.now(), Instant.now(),
      GcsSourceConfig("my-bucket", "data.csv", None, None, credential(), "sa@my-project.iam.gserviceaccount.com"))),
    "s3" -> (id => S3Source(id, "s", UserId(userIdA), Instant.now(), Instant.now(),
      S3SourceConfig("my-bucket", "data.csv", "us-east-1", None, None, None, credential())))
  )

  private def seed(source: DataSourceId => DataSource): String = {
    val id = DataSourceId(UUID.randomUUID().toString)
    await(new DataSourceRepository(ctx)(typedSystem.executionContext).insert(source(id), AuthenticatedUser(UserId(userIdA))))
    id.value
  }

  private def config(path: String, body: String) = Patch(path, json(s"""{"config":$body}"""))

  "a gcs or s3 config edit" should {
    "answer a stranger and an editor grantee with the unknown id's 404 and write nothing" in {
      for ((kind, source) <- kinds) withClue(kind) {
        val id = seed(source)
        await(ctx.withSystemContext(
          sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at) VALUES ('data_source', $id, $userIdB::uuid, 'editor', now())"""))
        val answers = Seq(id, UUID.randomUUID().toString).map { target =>
          config(s"/api/data-sources/$target", """{"rowCap":5}""").addHeader(sessionCookie(sessionB)).addHeader(csrfHeader) ~> onRoutes ~> check {
            status shouldBe StatusCodes.NotFound
            responseAs[String]
          }
        }
        answers.distinct should have size 1
        await(ctx.withSystemContext(sql"SELECT config::jsonb->>'rowCap' FROM data_sources WHERE id = $id".as[Option[String]].head)) shouldBe None
      }
    }

    "accept the owner's access token and audit the changed key names only" in {
      // Minting checks that the session behind the cookie is still stored.
      await(ctx.withSystemContext(sqlu"""INSERT INTO user_sessions (token_hash, user_id, created_at, expires_at)
        VALUES (${TokenHashing.sha256Hex(sessionA)}, $userIdA::uuid, now(), now() + interval '1 day')"""))
      val pat = Post("/api/tokens", json("""{"name":"hel2316"}""")).addHeader(sessionCookie(sessionA)).addHeader(csrfHeader) ~> onRoutes ~> check {
        withClue(responseAs[String])(status shouldBe StatusCodes.Created)
        responseAs[String].parseJson.asJsObject.fields("token").asInstanceOf[JsString].value
      }
      for ((kind, source) <- kinds) withClue(kind) {
        val id = seed(source)
        config(s"/api/data-sources/$id", """{"rowCap":5,"objectKey":"other.csv"}""").addHeader(bearer(pat)) ~> onRoutes ~> check {
          status shouldBe StatusCodes.OK
          val body = responseAs[String].parseJson.asJsObject
          body.fields("source").asJsObject.fields("config").asJsObject.fields("rowCap") shouldBe JsNumber(5)
          body.fields("fetchError").asInstanceOf[JsString].value should include("is missing")
        }
        eventuallyAudited(id) shouldBe JsObject("changedKeys" -> JsArray(JsString("objectKey"), JsString("rowCap")))
      }
    }
  }

  /** The audit write is not awaited by the request. */
  private def eventuallyAudited(id: String): JsValue = {
    def read() = await(ctx.withSystemContext(
      sql"SELECT metadata::text FROM audit_events WHERE resource_id = $id AND action = 'data_source.update'".as[String]))
    var found    = read()
    var attempts = 0
    while (found.isEmpty && attempts < 100) { Thread.sleep(50); attempts += 1; found = read() }
    found should have size 1
    found.head.parseJson
  }
}
