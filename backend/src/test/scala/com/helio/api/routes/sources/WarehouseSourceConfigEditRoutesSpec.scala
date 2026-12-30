package com.helio.api.routes.sources

import com.helio.api.routes.googlesheets.GoogleSheetsGrantFixture
import com.helio.domain.model._
import com.helio.infrastructure.crypto.TokenHashing
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.testsupport.FeatureFlagTestSupport
import org.apache.pekko.http.scaladsl.model.{HttpRequest, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Route
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.time.Instant
import java.util.UUID

/** HEL-2321: `PATCH /api/data-sources/:id` with `config` on a BigQuery or Snowflake source through the production routes, with row-level
 *  security on. The stored credential id points nowhere, so nothing can leave the machine: a BigQuery description ends as `fetchError`. */
class WarehouseSourceConfigEditRoutesSpec extends AnyWordSpec with Matchers with GoogleSheetsGrantFixture {

  private lazy val onRoutes: Route  = buildRoutes(flags = FeatureFlagTestSupport.sheetsOn)
  private lazy val offRoutes: Route = buildRoutes(flags = FeatureFlagTestSupport.sheetsOff)

  private def credential() = ConnectorCredentialId(UUID.randomUUID().toString)

  private def bigQuery(query: Option[String], table: Option[String])(id: DataSourceId): DataSource =
    BigQuerySource(id, "b", UserId(userIdA), Instant.now(), Instant.now(),
      BigQuerySourceConfig("my-project", table.map(_ => "ds"), table, query, Some("EU"), None, credential(), "sa@my-project.iam.gserviceaccount.com"))

  private def snowflake(id: DataSourceId): DataSource =
    SnowflakeSource(id, "s", UserId(userIdA), Instant.now(), Instant.now(),
      SnowflakeSourceConfig("myorg-account1", "helio_svc", "WH", "READER", "SELECT 1", credentialId = credential()))

  /** A source of each shape, an edit of its query or table, and the settings that are fixed on it. */
  private val SnowflakeFixed = Seq("account", "user", "warehouse", "role", "privateKey", "authMethod", "hasPrivateKey", "keyFingerprint")
  private val BigQueryFixed  = Seq("projectId", "location", "dataset", "serviceAccountKey", "clientEmail", "hasServiceAccountKey")

  private final case class Shape(name: String, source: DataSourceId => DataSource, edit: JsObject, fixed: Seq[String])

  private val shapes: Seq[Shape] = Seq(
    Shape("BigQuery query", bigQuery(Some("SELECT 1"), None) _, JsObject("query" -> JsString("SELECT 2")), BigQueryFixed :+ "table"),
    Shape("BigQuery table", bigQuery(None, Some("t")) _, JsObject("table" -> JsString("t2")), BigQueryFixed :+ "query"),
    Shape("Snowflake", snowflake _, JsObject("query" -> JsString("SELECT 2")), SnowflakeFixed)
  )

  private def seed(source: DataSourceId => DataSource): String = {
    val id = DataSourceId(UUID.randomUUID().toString)
    await(new DataSourceRepository(ctx)(typedSystem.executionContext).insert(source(id), AuthenticatedUser(UserId(userIdA))))
    id.value
  }

  private def rawConfig(id: String): String = await(ctx.withSystemContext(sql"SELECT config FROM data_sources WHERE id = $id".as[String].head))

  private def config(id: String, body: JsObject) = Patch(s"/api/data-sources/$id", json(JsObject("config" -> body).compactPrint))

  private def asSession(request: HttpRequest, session: String = sessionA) = request.addHeader(sessionCookie(session)).addHeader(csrfHeader)

  private def owners: Seq[(String, HttpRequest => HttpRequest)] =
    Seq("session" -> (r => asSession(r)), "full token" -> (r => r.addHeader(bearer(fullToken))))

  private def mint(body: String): String = {
    // Minting checks that the session behind the cookie is still stored.
    await(ctx.withSystemContext(sqlu"""INSERT INTO user_sessions (token_hash, user_id, created_at, expires_at)
      VALUES (${TokenHashing.sha256Hex(sessionA)}, $userIdA::uuid, now(), now() + interval '1 day') ON CONFLICT DO NOTHING"""))
    asSession(Post("/api/tokens", json(body))) ~> onRoutes ~> check {
      withClue(responseAs[String])(status shouldBe StatusCodes.Created)
      responseAs[String].parseJson.asJsObject.fields("token").asInstanceOf[JsString].value
    }
  }

  private lazy val fullToken: String = mint("""{"name":"hel2321-full"}""")

  /** A token limited to one pipeline the owner has. */
  private lazy val limitedToken: String = {
    val pipelineId = asSession(Post("/api/pipelines", json(s"""{"name":"hel2321","roots":[{"sourceId":"${seed(snowflake _)}"}]}"""))) ~> onRoutes ~> check {
      withClue(responseAs[String])(status shouldBe StatusCodes.Created)
      responseAs[String].parseJson.asJsObject.fields("id").asInstanceOf[JsString].value
    }
    mint(s"""{"name":"hel2321-limited","scopedPipelineIds":["$pipelineId"]}""")
  }

  "a BigQuery or Snowflake config edit" should {
    "be made by the owner's session and full access token, and audited by key name only" in {
      for (shape <- shapes) withClue(shape.name) {
        val body = JsObject(shape.edit.fields + ("rowCap" -> JsNumber(5)))
        for ((caller, request) <- owners) withClue(s" $caller") {
          val id = seed(shape.source)
          request(config(id, body)) ~> onRoutes ~> check {
            withClue(responseAs[String])(status shouldBe StatusCodes.OK)
            responseAs[String].parseJson.asJsObject.fields("source").asJsObject.fields("config").asJsObject.fields("rowCap") shouldBe JsNumber(5)
          }
          eventuallyAudited(id) shouldBe JsObject("changedKeys" -> JsArray(body.fields.keys.toVector.sorted.map(JsString(_))))
        }
      }
    }

    "be refused to a token limited to pipelines, a stranger and an editor grantee, and while the flag is off, writing nothing" in {
      for (shape <- shapes) withClue(shape.name) {
        val id     = seed(shape.source)
        val before = rawConfig(id)
        config(id, shape.edit).addHeader(bearer(limitedToken)) ~> onRoutes ~> check(status shouldBe StatusCodes.Forbidden)
        asSession(config(id, shape.edit), sessionB) ~> onRoutes ~> check(status shouldBe StatusCodes.NotFound)
        await(ctx.withSystemContext(
          sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at) VALUES ('data_source', $id, $userIdB::uuid, 'editor', now())"""))
        asSession(config(id, shape.edit), sessionB) ~> onRoutes ~> check(status shouldBe StatusCodes.NotFound)
        asSession(config(id, shape.edit)) ~> offRoutes ~> check {
          status shouldBe StatusCodes.Forbidden
          responseAs[String] should include("FEATURE_OFF")
        }
        rawConfig(id) shouldBe before
      }
    }

    "refuse every fixed setting by name with any value, alone or beside an editable one, writing nothing" in {
      for (shape <- shapes) withClue(shape.name) {
        val id     = seed(shape.source)
        val before = rawConfig(id)
        for (key <- shape.fixed; value <- Seq[JsValue](JsString("other"), JsNull); beside <- Seq(false, true)) {
          val body = JsObject(Map(key -> value) ++ (if (beside) Map("rowCap" -> JsNumber(5)) else Map.empty[String, JsValue]))
          withClue(body.compactPrint) {
            asSession(config(id, body)) ~> onRoutes ~> check {
              status shouldBe StatusCodes.BadRequest
              responseAs[String] should include(s"$key cannot be changed after the source is created; create a new source")
            }
          }
        }
        rawConfig(id) shouldBe before
      }
    }

    "refuse a table name that names another dataset or project" in {
      val id     = seed(bigQuery(None, Some("t")) _)
      val before = rawConfig(id)
      for (table <- Seq("other.t", "p.other.t", "p:other.t", "`t`", "../other/tables/t", "events_*")) withClue(table) {
        asSession(config(id, JsObject("table" -> JsString(table)))) ~> onRoutes ~> check {
          status shouldBe StatusCodes.BadRequest
          responseAs[String] should include("Invalid table name")
        }
      }
      rawConfig(id) shouldBe before
    }

    "refuse a query that writes, from a session and from a token, writing nothing" in {
      for (shape <- shapes if shape.edit.fields.contains("query")) withClue(shape.name) {
        val id     = seed(shape.source)
        val before = rawConfig(id)
        for (query <- Seq("DELETE FROM t", "SELECT 1; DELETE FROM t WHERE true", "CALL p()"); (caller, request) <- owners) withClue(s"$caller $query") {
          request(config(id, JsObject("query" -> JsString(query)))) ~> onRoutes ~> check {
            status shouldBe StatusCodes.BadRequest
            responseAs[String] should include("sources are read-only")
          }
        }
        rawConfig(id) shouldBe before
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
