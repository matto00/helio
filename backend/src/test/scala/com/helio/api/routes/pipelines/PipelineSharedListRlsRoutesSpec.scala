package com.helio.api.routes.pipelines

import com.helio.services.ratelimit.RateLimitConfig
import com.helio.testsupport.{SharedPipelineSeeds => Seeds, TwoUserRlsApiFixture}
import org.apache.pekko.http.scaladsl.model.{HttpMethods, StatusCodes}
import slick.jdbc.PostgresProfile.api._
import spray.json._

/** HEL-2077: `GET /api/pipelines?include=shared` through the real route tree on the NOSUPERUSER NOBYPASSRLS app role
 *  (`helio_app_test`), plus the grantee's folder list. User A owns; B and C are grantee / stranger per case.
 *  The database policy (`pipelines_select`) and the list's own `owner or grant` predicate are redundant guards, so the
 *  predicate-only mutation is caught by the BYPASSRLS spec (`PipelineSharedListBypassRlsSpec`), not here. */
class PipelineSharedListRlsRoutesSpec extends TwoUserRlsApiFixture {

  override protected def rateLimitConfig: RateLimitConfig = RateLimitConfig(100000, 60)

  private def reset(): Unit =
    await(privilegedDb.run(sqlu"TRUNCATE resource_folders, pipelines, data_sources, resource_permissions CASCADE"))

  private def get(user: String, path: String): String =
    req(HttpMethods.GET, path, user) ~> routes ~> check {
      status shouldBe StatusCodes.OK
      responseAs[String]
    }

  private def list(user: String, query: String = "?include=shared"): Vector[JsObject] =
    get(user, s"/api/pipelines$query").parseJson.asInstanceOf[JsArray].elements.map(_.asJsObject)

  private def roles(items: Vector[JsObject]): Map[String, Option[String]] =
    items.map(o => o.fields("name").convertTo[String] -> o.fields.get("accessRole").map(_.convertTo[String])).toMap

  "the role harness" should {
    "run the app pool as NOSUPERUSER NOBYPASSRLS" in {
      val (su, by) = await(ctx.withUserContext(userB)(
        sql"SELECT rolsuper, rolbypassrls FROM pg_roles WHERE rolname = current_user".as[(Boolean, Boolean)].head))
      su shouldBe false
      by shouldBe false
    }
  }

  "GET /api/pipelines?include=shared on the RLS app role" should {
    "give an owner, a viewer, an editor, a revoked grantee and a stranger each their own answer" in {
      reset()
      val own    = Seeds.pipeline(privilegedDb, userB, "B owned", 30)
      val toView = Seeds.pipeline(privilegedDb, userA, "A to B viewer", 20)
      val toEdit = Seeds.pipeline(privilegedDb, userA, "A to B editor", 10)
      val toC    = Seeds.pipeline(privilegedDb, userA, "A to C only", 5)
      val gone   = Seeds.pipeline(privilegedDb, userA, "A revoked from B", 1)
      Seeds.pipeline(privilegedDb, userA, "A private", 0)
      Seeds.grant(privilegedDb, toView, Some(userB), "viewer")
      Seeds.grant(privilegedDb, toEdit, Some(userB), "editor")
      Seeds.grant(privilegedDb, toC, Some(userC), "viewer")
      Seeds.grant(privilegedDb, gone, Some(userB), "viewer")
      Seeds.revoke(privilegedDb, gone, userB)
      own should not be empty

      val bItems = list(userB)
      roles(bItems) shouldBe Map("B owned" -> Some("owner"), "A to B viewer" -> Some("viewer"), "A to B editor" -> Some("editor"))
      bItems.map(_.fields("name").convertTo[String]) shouldBe Vector("A to B editor", "A to B viewer", "B owned")
      val shared = bItems.find(_.fields("name") == JsString("A to B viewer")).get
      shared.fields("ownerId").convertTo[String] shouldBe userA
      shared.fields("roots").asInstanceOf[JsArray].elements should have size 1

      roles(list(userC)) shouldBe Map("A to C only" -> Some("viewer"))
      roles(list(userA)).keySet shouldBe Set("A to B viewer", "A to B editor", "A to C only", "A revoked from B", "A private")
      roles(list(userA)).values.toSet shouldBe Set(Some("owner"))
    }

    "list a pipeline once, as owner, when its owner also holds a grant row on it" in {
      reset()
      val p = Seeds.pipeline(privilegedDb, userA, "A self-granted")
      Seeds.grant(privilegedDb, p, Some(userA), "viewer")
      roles(list(userA)) shouldBe Map("A self-granted" -> Some("owner"))
      list(userA) should have size 1
    }

    "never list a public-only grant" in {
      reset()
      val p = Seeds.pipeline(privilegedDb, userA, "A public only")
      Seeds.grant(privilegedDb, p, None, "viewer")
      list(userB) shouldBe empty
    }

    "apply the tag filter to owned and shared pipelines" in {
      reset()
      val a = Seeds.pipeline(privilegedDb, userB, "B tagged")
      val b = Seeds.pipeline(privilegedDb, userA, "A tagged")
      val c = Seeds.pipeline(privilegedDb, userA, "A untagged")
      await(privilegedDb.run(DBIO.seq(
        sqlu"UPDATE pipelines SET tag = 'x' WHERE id IN ($a, $b)")))
      Seeds.grant(privilegedDb, b, Some(userB), "viewer")
      Seeds.grant(privilegedDb, c, Some(userB), "viewer")
      roles(list(userB, "?include=shared&tag=x")).keySet shouldBe Set("B tagged", "A tagged")
    }

    "return 400 for an unknown include value" in {
      req(HttpMethods.GET, "/api/pipelines?include=everything", userB) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }
  }

  "GET /api/pipelines without include" should {
    "stay owner-only, every item marked owner" in {
      reset()
      Seeds.pipeline(privilegedDb, userB, "B owned")
      val shared = Seeds.pipeline(privilegedDb, userA, "A to B")
      Seeds.grant(privilegedDb, shared, Some(userB), "editor")
      roles(list(userB, "")) shouldBe Map("B owned" -> Some("owner"))
    }
  }

  "folders for a shared pipeline on the RLS app role" should {
    def folderIdOf(user: String, name: String): String = {
      val created = req(HttpMethods.POST, "/api/pipeline-folders", user, Some(s"""{"name":"$name"}""")) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        responseAs[String].parseJson.asJsObject.fields("id").convertTo[String]
      }
      created
    }
    def file(user: String, pipeline: String, folder: String): Unit =
      req(HttpMethods.PUT, s"/api/pipelines/$pipeline/folder", user, Some(s"""{"folderId":"$folder"}""")) ~> routes ~> check {
        status shouldBe StatusCodes.NoContent
      }

    "never expose the owner's folders, and drop a revoked grantee's filing and list row" in {
      reset()
      val p = Seeds.pipeline(privilegedDb, userA, "Shared one")
      Seeds.grant(privilegedDb, p, Some(userB), "viewer")
      val finance = folderIdOf(userA, "Finance")
      file(userA, p, finance)
      val mine = folderIdOf(userB, "Shared work")
      file(userB, p, mine)

      val bFolders = get(userB, "/api/pipeline-folders")
      val bList    = get(userB, "/api/pipelines?include=shared")
      for (body <- Seq(bFolders, bList)) { body should not include finance; body should not include "Finance" }
      val parsed = bFolders.parseJson.asJsObject
      parsed.fields("assignments").asInstanceOf[JsArray].elements.map(_.asJsObject.fields("folderId").convertTo[String]) shouldBe Vector(mine)

      Seeds.revoke(privilegedDb, p, userB)
      list(userB) shouldBe empty
      get(userB, "/api/pipeline-folders").parseJson.asJsObject.fields("assignments") shouldBe JsArray()
      val ownerAssign = get(userA, "/api/pipeline-folders").parseJson.asJsObject.fields("assignments").asInstanceOf[JsArray]
      ownerAssign.elements.map(_.asJsObject.fields("folderId").convertTo[String]) shouldBe Vector(finance)
    }

    "leave the owner's filing and the pipeline row unchanged when a grantee files it" in {
      reset()
      val p = Seeds.pipeline(privilegedDb, userA, "Shared two")
      Seeds.grant(privilegedDb, p, Some(userB), "editor")
      val finance = folderIdOf(userA, "Finance")
      file(userA, p, finance)
      val before = await(privilegedDb.run(sql"SELECT name, owner_id::text, updated_at::text, tag FROM pipelines WHERE id = $p".as[(String, String, String, Option[String])].head))
      file(userB, p, folderIdOf(userB, "Mine"))
      val after = await(privilegedDb.run(sql"SELECT name, owner_id::text, updated_at::text, tag FROM pipelines WHERE id = $p".as[(String, String, String, Option[String])].head))
      after shouldBe before
      val ownerAssign = get(userA, "/api/pipeline-folders").parseJson.asJsObject.fields("assignments").asInstanceOf[JsArray]
      ownerAssign.elements.map(_.asJsObject.fields("folderId").convertTo[String]) shouldBe Vector(finance)
    }
  }
}
