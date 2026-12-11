package com.helio.api.routes.folders

import com.helio.services.ratelimit.RateLimitConfig
import com.helio.testsupport.{JsonSchemaValidation, TwoUserRlsApiFixture}
import org.apache.pekko.http.scaladsl.model.{HttpMethods, StatusCodes}
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.nio.file.{Files, Paths}
import java.util.UUID

/** HEL-2035, the server half of the resource-folder wire seam. The bodies the REAL routes write for a source, a pipeline
 *  and a connector (generated ids to placeholders, instants to one fixed instant) must equal the one committed fixture set
 *  under `shared-test-fixtures/resource-folders/` and validate against `schemas/folders/`; the request fixtures validate
 *  against their schemas too. The client half (`resourceFolderService.test.ts`) reads the same files. Regenerate with
 *  `HEL2035_WRITE_FIXTURE=1 sbt "testOnly *ResourceFolderSeamSpec"`. */
class ResourceFolderSeamSpec extends TwoUserRlsApiFixture {

  override protected def rateLimitConfig: RateLimitConfig = RateLimitConfig(100000, 60)

  private val dir     = Paths.get("../shared-test-fixtures/resource-folders")
  private val instant = "[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9:.]+Z".r

  private final case class Case(folders: String, items: String, seed: String => String)

  private def seedConnector(owner: String): String = {
    val id   = UUID.randomUUID().toString
    val cred = UUID.randomUUID().toString
    await(privilegedDb.run(DBIO.seq(
      sqlu"""INSERT INTO connector_credentials (id, user_id, name, key_id, wrapped_data_key, nonce_dek, ciphertext, nonce_value)
             VALUES ($cred::uuid, $owner::uuid, 'c', 'k', decode('00','hex'), decode('00','hex'), decode('00','hex'), decode('00','hex'))""",
      sqlu"""INSERT INTO connectors (id, owner_id, name, kind, base_url, credential_id)
             VALUES ($id::uuid, $owner::uuid, 'c', 'rest_api', 'https://example.test', $cred::uuid)""")))
    id
  }

  private val cases = Vector(
    Case("/api/source-folders", "/api/data-sources", owner => {
      val id = UUID.randomUUID().toString
      await(privilegedDb.run(
        sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
               VALUES ($id, 's', 'csv', '{"path":"csv/x.csv"}'::jsonb, $owner::uuid, now(), now())"""))
      id
    }),
    Case("/api/pipeline-folders", "/api/pipelines", owner => {
      val id = UUID.randomUUID().toString
      await(privilegedDb.run(sqlu"INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($id, 'p', $owner::uuid, now(), now())"))
      id
    }),
    Case("/api/connector-folders", "/api/connectors", seedConnector)
  )

  private def normalise(raw: String, ids: Map[String, String]): JsValue = {
    def str(s: String): String = instant.replaceAllIn(ids.foldLeft(s) { case (acc, (id, ph)) => acc.replace(id, ph) }, "2026-01-01T00:00:00Z")
    def walk(v: JsValue): JsValue = v match {
      case JsString(s) => JsString(str(s))
      case JsObject(f) => JsObject(f.map { case (k, x) => k -> walk(x) })
      case JsArray(e)  => JsArray(e.map(walk))
      case other       => other
    }
    walk(raw.parseJson)
  }

  private def fixture(name: String, produced: JsValue): JsValue = {
    val path = dir.resolve(name)
    if (sys.env.contains("HEL2035_WRITE_FIXTURE")) { Files.createDirectories(dir); Files.writeString(path, produced.prettyPrint + "\n") }
    Files.readString(path).parseJson
  }

  private def check(name: String, schemaPath: String, produced: JsValue): Unit = {
    val fx     = fixture(name, produced)
    val schema = JsonSchemaValidation.compile(schemaPath)
    withClue(s"fixture $name differs from what the real routes write: ")(fx shouldBe produced)
    withClue(s"fixture $name vs $schemaPath: ")(JsonSchemaValidation.validationErrors(schema, fx.compactPrint) shouldBe empty)
  }

  "the resource folder wire (server half)" should {
    "write the same bodies for every kind, equal to the committed fixtures and valid against the schemas" in {
      val perKind = cases.map { c =>
        await(privilegedDb.run(sqlu"TRUNCATE resource_folders, data_sources, pipelines, connectors, connector_credentials CASCADE"))
        val item = c.seed(userA)
        var folderId = ""
        val created = req(HttpMethods.POST, c.folders, userA, Some("""{"name":"Finance"}""")) ~> routes ~> check {
          status shouldBe StatusCodes.Created
          val raw = responseAs[String]
          folderId = raw.parseJson.asJsObject.fields("id").convertTo[String]
          raw
        }
        req(HttpMethods.PUT, s"${c.items}/$item/folder", userA, Some(s"""{"folderId":"$folderId"}""")) ~> routes ~> check {
          status shouldBe StatusCodes.NoContent
        }
        val ids = Map(folderId -> "{{FOLDER_1}}", item -> "{{ITEM_1}}")
        val updated = req(HttpMethods.PATCH, s"${c.folders}/$folderId", userA, Some("""{"name":"Finance","collapsed":true}""")) ~> routes ~> check {
          status shouldBe StatusCodes.OK
          responseAs[String]
        }
        val listed = req(HttpMethods.GET, c.folders, userA) ~> routes ~> check {
          status shouldBe StatusCodes.OK
          responseAs[String]
        }
        // The raw bodies validate before normalisation (real ids and instants).
        JsonSchemaValidation.validationErrors(JsonSchemaValidation.compile("folders/resource-folder.schema.json"), created) shouldBe empty
        JsonSchemaValidation.validationErrors(JsonSchemaValidation.compile("folders/resource-folder-list-response.schema.json"), listed) shouldBe empty
        (normalise(created, ids), normalise(updated, ids), normalise(listed, ids))
      }
      perKind.distinct should have size 1
      val (created, updated, listed) = perKind.head
      check("create-response.json", "folders/resource-folder.schema.json", created)
      check("update-response.json", "folders/resource-folder.schema.json", updated)
      check("list-response.json", "folders/resource-folder-list-response.schema.json", listed)
    }

    "keep the request fixtures valid against their schemas" in {
      for ((name, schemaPath) <- Seq(
        "create-request.json" -> "folders/create-resource-folder-request.schema.json",
        "update-request.json" -> "folders/update-resource-folder-request.schema.json",
        "move-request.json"   -> "folders/move-resource-folder-request.schema.json",
        "unfile-request.json" -> "folders/move-resource-folder-request.schema.json"
      ))
        withClue(s"$name: ")(
          JsonSchemaValidation.validationErrors(JsonSchemaValidation.compile(schemaPath), Files.readString(dir.resolve(name))) shouldBe empty
        )
    }
  }
}
