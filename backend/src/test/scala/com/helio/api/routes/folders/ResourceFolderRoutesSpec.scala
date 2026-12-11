package com.helio.api.routes.folders

import com.helio.services.ratelimit.RateLimitConfig
import com.helio.testsupport.TwoUserRlsApiFixture
import org.apache.pekko.http.scaladsl.model.{HttpMethods, StatusCodes}
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.UUID

/** HEL-2035: `/api/{source,pipeline,connector}-folders` CRUD and `PUT /api/{data-sources,pipelines,connectors}/:id/folder`
 *  over a non-BYPASSRLS app pool, once per kind. */
class ResourceFolderRoutesSpec extends TwoUserRlsApiFixture {

  /** One kind under test: its folder prefix, the item path segment and how to seed an item owned by a user. */
  private final case class Kind(name: String, folders: String, items: String, seed: (String, String) => String)

  // The general /api limiter (default 120/min per user) would count this spec's many requests; the source-fetch limiter
  // keeps its own (default 30) budget, which the last test deliberately exceeds.
  override protected def rateLimitConfig: RateLimitConfig = RateLimitConfig(100000, 60)

  private def body: JsObject =responseAs[String].parseJson.asJsObject

  private def seedSource(owner: String, name: String): String = {
    val id = UUID.randomUUID().toString
    await(privilegedDb.run(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
             VALUES ($id, $name, 'csv', '{"path":"csv/x.csv"}'::jsonb, $owner::uuid, now(), now())"""))
    id
  }

  private def seedPipeline(owner: String, name: String): String = {
    val id = UUID.randomUUID().toString
    await(privilegedDb.run(
      sqlu"INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($id, $name, $owner::uuid, now(), now())"))
    id
  }

  private def seedConnector(owner: String, name: String): String = {
    val id   = UUID.randomUUID().toString
    val cred = UUID.randomUUID().toString
    await(privilegedDb.run(DBIO.seq(
      sqlu"""INSERT INTO connector_credentials (id, user_id, name, key_id, wrapped_data_key, nonce_dek, ciphertext, nonce_value)
             VALUES ($cred::uuid, $owner::uuid, $name, 'k', decode('00','hex'), decode('00','hex'), decode('00','hex'), decode('00','hex'))""",
      sqlu"""INSERT INTO connectors (id, owner_id, name, kind, base_url, credential_id)
             VALUES ($id::uuid, $owner::uuid, $name, 'rest_api', 'https://example.test', $cred::uuid)""")))
    id
  }

  private val kinds = Vector(
    Kind("source", "/api/source-folders", "/api/data-sources", seedSource),
    Kind("pipeline", "/api/pipeline-folders", "/api/pipelines", seedPipeline),
    Kind("connector", "/api/connector-folders", "/api/connectors", seedConnector)
  )

  private def create(k: Kind, user: String, name: String): String =
    req(HttpMethods.POST, k.folders, user, Some(s"""{"name":${JsString(name)}}""")) ~> routes ~> check {
      status shouldBe StatusCodes.Created
      body.fields("id").convertTo[String]
    }

  private def list(k: Kind, user: String): JsObject =
    req(HttpMethods.GET, k.folders, user) ~> routes ~> check {
      status shouldBe StatusCodes.OK
      body
    }

  private def folderNames(k: Kind, user: String): Vector[String] =
    list(k, user).fields("folders").convertTo[Vector[JsObject]].map(_.fields("name").convertTo[String])

  private def assignments(k: Kind, user: String): Map[String, String] =
    list(k, user).fields("assignments").convertTo[Vector[JsObject]]
      .map(a => a.fields("itemId").convertTo[String] -> a.fields("folderId").convertTo[String]).toMap

  private def move(k: Kind, user: String, itemId: String, folderId: Option[String]) =
    req(HttpMethods.PUT, s"${k.items}/$itemId/folder", user, Some(s"""{"folderId":${folderId.fold("null")(f => s""""$f"""")}}"""))

  private def reset(): Unit = {
    await(privilegedDb.run(sqlu"TRUNCATE resource_folders, data_sources, pipelines, connectors, connector_credentials CASCADE"))
    await(privilegedDb.run(sqlu"DELETE FROM resource_permissions"))
  }

  for (k <- kinds) {
    s"${k.name} folders" should {

      "create, rename and list a folder, newest last, trimming the name" in {
        reset()
        val a = create(k, userA, "  Daily ")
        create(k, userA, "Work")
        folderNames(k, userA) shouldBe Vector("Daily", "Work")
        req(HttpMethods.PATCH, s"${k.folders}/$a", userA, Some("""{"name":"Morning"}""")) ~> routes ~> check {
          status shouldBe StatusCodes.OK
          body.fields("name") shouldBe JsString("Morning")
        }
        folderNames(k, userA) shouldBe Vector("Morning", "Work")
      }

      "reject a case-insensitive duplicate with 409, invalid names with 400, and rename-onto-existing with 409" in {
        reset()
        val a = create(k, userA, "Daily")
        req(HttpMethods.POST, k.folders, userA, Some("""{"name":"daily"}""")) ~> routes ~> check { status shouldBe StatusCodes.Conflict }
        create(k, userB, "Daily")
        create(k, userA, "B")
        for (bad <- Seq("", "   ", "x" * 81))
          req(HttpMethods.POST, k.folders, userA, Some(s"""{"name":${JsString(bad)}}""")) ~> routes ~> check {
            status shouldBe StatusCodes.BadRequest
          }
        req(HttpMethods.PATCH, s"${k.folders}/$a", userA, Some("""{"name":"b"}""")) ~> routes ~> check { status shouldBe StatusCodes.Conflict }
        req(HttpMethods.PATCH, s"${k.folders}/$a", userA, Some("""{}""")) ~> routes ~> check { status shouldBe StatusCodes.BadRequest }
      }

      "persist the collapsed flag" in {
        reset()
        val a = create(k, userA, "Work")
        req(HttpMethods.PATCH, s"${k.folders}/$a", userA, Some("""{"collapsed":true}""")) ~> routes ~> check {
          status shouldBe StatusCodes.OK
          body.fields("collapsed") shouldBe JsBoolean(true)
        }
        list(k, userA).fields("folders").convertTo[Vector[JsObject]].head.fields("collapsed") shouldBe JsBoolean(true)
      }

      "return 404 for an unknown or malformed folder id and for another user's folder, and never expose it" in {
        reset()
        val a = create(k, userA, "Private")
        folderNames(k, userB) shouldBe Vector.empty
        req(HttpMethods.PATCH, s"${k.folders}/$a", userB, Some("""{"name":"hijack"}""")) ~> routes ~> check { status shouldBe StatusCodes.NotFound }
        req(HttpMethods.DELETE, s"${k.folders}/$a", userB) ~> routes ~> check { status shouldBe StatusCodes.NotFound }
        req(HttpMethods.DELETE, s"${k.folders}/not-a-uuid", userA) ~> routes ~> check { status shouldBe StatusCodes.NotFound }
        folderNames(k, userA) shouldBe Vector("Private")
      }

      "allow the same name in a folder of another kind" in {
        reset()
        create(k, userA, "Finance")
        for (other <- kinds if other.name != k.name) create(other, userA, "finance")
      }

      "move an item between folders, and unfile it" in {
        reset()
        val i     = k.seed(userA, "I1")
        val daily = create(k, userA, "Daily")
        val work  = create(k, userA, "Work")
        move(k, userA, i, Some(daily)) ~> routes ~> check { status shouldBe StatusCodes.NoContent }
        assignments(k, userA) shouldBe Map(i -> daily)
        move(k, userA, i, Some(work)) ~> routes ~> check { status shouldBe StatusCodes.NoContent }
        assignments(k, userA) shouldBe Map(i -> work)
        move(k, userA, i, None) ~> routes ~> check { status shouldBe StatusCodes.NoContent }
        assignments(k, userA) shouldBe Map.empty
      }

      "reject filing into another user's or an unknown folder with 404, and a bad body with 400" in {
        reset()
        val i      = k.seed(userA, "I1")
        val others = create(k, userB, "Theirs")
        move(k, userA, i, Some(others)) ~> routes ~> check { status shouldBe StatusCodes.NotFound }
        move(k, userA, i, Some("00000000-0000-0000-0000-000000000099")) ~> routes ~> check { status shouldBe StatusCodes.NotFound }
        req(HttpMethods.PUT, s"${k.items}/$i/folder", userA, Some("{}")) ~> routes ~> check { status shouldBe StatusCodes.BadRequest }
        req(HttpMethods.PUT, s"${k.items}/$i/folder", userA, Some("""{"folderId":5}""")) ~> routes ~> check { status shouldBe StatusCodes.BadRequest }
        assignments(k, userA) shouldBe Map.empty
      }

      "reject filing into a folder of another kind with 404" in {
        reset()
        val i = k.seed(userA, "I1")
        for (other <- kinds if other.name != k.name) {
          val f = create(other, userA, "Elsewhere")
          move(k, userA, i, Some(f)) ~> routes ~> check { status shouldBe StatusCodes.NotFound }
        }
        assignments(k, userA) shouldBe Map.empty
      }

      "return the same 404 for an item the caller cannot see as for an unknown id" in {
        reset()
        val i = k.seed(userA, "Not yours")
        val f = create(k, userB, "Mine")
        move(k, userB, i, Some(f)) ~> routes ~> check {
          status shouldBe StatusCodes.NotFound
          val stranger = responseAs[String]
          move(k, userB, UUID.randomUUID().toString, Some(f)) ~> routes ~> check {
            status shouldBe StatusCodes.NotFound
            responseAs[String] shouldBe stranger
          }
        }
        assignments(k, userB) shouldBe Map.empty
      }

      "delete a folder, unfiling its items but keeping them" in {
        reset()
        val i1 = k.seed(userA, "I1")
        val i2 = k.seed(userA, "I2")
        val f  = create(k, userA, "Gone")
        move(k, userA, i1, Some(f)) ~> routes ~> check { status shouldBe StatusCodes.NoContent }
        move(k, userA, i2, Some(f)) ~> routes ~> check { status shouldBe StatusCodes.NoContent }
        req(HttpMethods.DELETE, s"${k.folders}/$f", userA) ~> routes ~> check { status shouldBe StatusCodes.NoContent }
        folderNames(k, userA) shouldBe Vector.empty
        assignments(k, userA) shouldBe Map.empty
        val table = k.name match { case "source" => "data_sources"; case "pipeline" => "pipelines"; case _ => "connectors" }
        await(privilegedDb.run(sql"SELECT count(*) FROM #$table".as[Int].head)) shouldBe 2
      }

      "drop the filing when the item is deleted" in {
        reset()
        val i = k.seed(userA, "Temp")
        val f = create(k, userA, "F")
        move(k, userA, i, Some(f)) ~> routes ~> check { status shouldBe StatusCodes.NoContent }
        k.name match {
          case "source"    => await(privilegedDb.run(sqlu"DELETE FROM data_sources WHERE id = $i"))
          case "pipeline"  => await(privilegedDb.run(sqlu"DELETE FROM pipelines WHERE id = $i"))
          case _           => await(privilegedDb.run(sqlu"DELETE FROM connectors WHERE id = ${i}::uuid"))
        }
        await(privilegedDb.run(sql"SELECT count(*) FROM resource_folder_assignments".as[Int].head)) shouldBe 0
      }
    }
  }

  "pipeline folders" should {
    val k = kinds(1)

    "let a viewer grantee file a shared pipeline without touching the owner's folders or the grant, and hide it when revoked" in {
      reset()
      val p           = seedPipeline(userA, "Shared")
      val ownerFolder = create(k, userA, "Owner folder")
      move(k, userA, p, Some(ownerFolder)) ~> routes ~> check { status shouldBe StatusCodes.NoContent }
      await(privilegedDb.run(
        sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
               VALUES ('pipeline', $p, $userB::uuid, 'viewer', now())"""))
      // Unfiled for the grantee until they file it themselves, and the owner's folders stay invisible.
      folderNames(k, userB) shouldBe Vector.empty
      assignments(k, userB) shouldBe Map.empty
      val mine = create(k, userB, "Mine")
      move(k, userB, p, Some(mine)) ~> routes ~> check { status shouldBe StatusCodes.NoContent }
      assignments(k, userB) shouldBe Map(p -> mine)
      assignments(k, userA) shouldBe Map(p -> ownerFolder)
      await(privilegedDb.run(sql"SELECT count(*) FROM resource_permissions WHERE resource_id = $p".as[Int].head)) shouldBe 1
      await(privilegedDb.run(sqlu"DELETE FROM resource_permissions WHERE resource_id = $p"))
      assignments(k, userB) shouldBe Map.empty
    }
  }

  "source folders" should {
    "not charge a folder move to the source-fetch rate limit" in {
      reset()
      val k = kinds(0)
      val i = seedSource(userA, "S")
      val f = create(k, userA, "F")
      // Far more moves than SOURCE_FETCH_RATE_LIMIT_PER_WINDOW (default 30) in one window.
      for (n <- 1 to 45)
        move(k, userA, i, if (n % 2 == 0) Some(f) else None) ~> routes ~> check { status shouldBe StatusCodes.NoContent }
    }
  }
}
