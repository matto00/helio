package com.helio.api.routes.pipelines

import com.helio.services.ratelimit.RateLimitConfig
import com.helio.testsupport.{SharedPipelineSeeds => Seeds, TwoUserRlsApiFixture}
import org.apache.pekko.http.scaladsl.model.{HttpMethods, StatusCodes}
import slick.jdbc.PostgresProfile.api._
import spray.json._

/** HEL-2096 (AC4): `GET /api/pipeline-schedules?include=shared` through the real route tree on the NOSUPERUSER
 *  NOBYPASSRLS app role (`helio_app_test`). User A owns; B is the grantee, C the stranger. This spec is the proof that a
 *  revoked grant drops the schedule on a connection that enforces row-level security (`pipelines_select` and
 *  `resource_permissions_pipeline_select` apply to the access decision; the schedule read itself is system-context). */
class PipelineScheduleSharedListRlsRoutesSpec extends TwoUserRlsApiFixture {

  override protected def rateLimitConfig: RateLimitConfig = RateLimitConfig(100000, 60)

  private def reset(): Unit =
    await(privilegedDb.run(sqlu"TRUNCATE pipelines, data_sources, resource_permissions CASCADE"))

  private def body(user: String): JsObject =
    req(HttpMethods.GET, "/api/pipeline-schedules?include=shared", user) ~> routes ~> check {
      status shouldBe StatusCodes.OK
      responseAs[String].parseJson.asJsObject
    }

  private def items(user: String): Vector[JsObject] = body(user).fields("items").convertTo[Vector[JsObject]]

  /** Names first, as a multiset, reading only `pipelineName`: a leaked, missing or doubly listed pipeline fails here
   *  by name, before any role is read. */
  private def assertNames(user: String, expected: Seq[String]): Vector[JsObject] = {
    val got     = items(user)
    val names   = got.map(_.fields("pipelineName").convertTo[String])
    val extra   = names.distinct.diff(expected).sorted
    val missing = expected.distinct.diff(names).sorted
    val dup     = names.groupBy(identity).collect { case (n, v) if v.size > 1 => n }.toVector.sorted
    withClue(s"for $user: extra (leaked): ${extra.mkString("[", ", ", "]")}; missing: ${missing.mkString("[", ", ", "]")}; duplicated: ${dup.mkString("[", ", ", "]")}: ") {
      names.sorted shouldBe expected.sorted
    }
    got
  }

  /** The names are asserted (see `assertNames`) before the roles are compared. */
  private def roles(user: String, expected: Map[String, String]): Unit = {
    val got = assertNames(user, expected.keys.toSeq)
    got.map(i => i.fields("pipelineName").convertTo[String] -> i.fields("accessRole").convertTo[String]).toMap shouldBe expected
  }

  "the role harness" should {
    "run the app pool as NOSUPERUSER NOBYPASSRLS" in {
      val (su, by) = await(ctx.withUserContext(userB)(
        sql"SELECT rolsuper, rolbypassrls FROM pg_roles WHERE rolname = current_user".as[(Boolean, Boolean)].head))
      su shouldBe false
      by shouldBe false
    }
  }

  "GET /api/pipeline-schedules?include=shared on the RLS app role" should {
    "give an owner, a viewer, an editor, a revoked grantee and a stranger each their own answer" in {
      reset()
      val own    = Seeds.pipeline(privilegedDb, userB, "B owned")
      val toView = Seeds.pipeline(privilegedDb, userA, "A to B viewer")
      val toEdit = Seeds.pipeline(privilegedDb, userA, "A to B editor")
      val toC    = Seeds.pipeline(privilegedDb, userA, "A to C only")
      val gone   = Seeds.pipeline(privilegedDb, userA, "A revoked from B")
      val priv   = Seeds.pipeline(privilegedDb, userA, "A private")
      Seq(own, toView, toEdit, toC, gone, priv).foreach(Seeds.schedule(privilegedDb, _, Some("2030-01-01T09:00:00Z")))
      Seeds.grant(privilegedDb, toView, Some(userB), "viewer")
      Seeds.grant(privilegedDb, toEdit, Some(userB), "editor")
      Seeds.grant(privilegedDb, toC, Some(userC), "viewer")
      Seeds.grant(privilegedDb, gone, Some(userB), "viewer")

      // a first read that SEES the grant, then the revoke, then a second read that must not
      roles(userB, Map("B owned" -> "owner", "A to B viewer" -> "viewer", "A to B editor" -> "editor", "A revoked from B" -> "viewer"))
      Seeds.revoke(privilegedDb, gone, userB)
      roles(userB, Map("B owned" -> "owner", "A to B viewer" -> "viewer", "A to B editor" -> "editor"))

      roles(userC, Map("A to C only" -> "viewer"))
      roles(userA, Seq("A to B viewer", "A to B editor", "A to C only", "A revoked from B", "A private").map(_ -> "owner").toMap)
    }

    "never carry the owner's sources to a grantee" in {
      reset()
      val p = Seeds.pipeline(privilegedDb, userA, "A shared")
      Seeds.schedule(privilegedDb, p, Some("2030-01-01T09:00:00Z"))
      Seeds.grant(privilegedDb, p, Some(userB), "viewer")
      body(userA).fields("sources").convertTo[Vector[JsValue]] should have size 1
      body(userB).fields("sources") shouldBe JsArray()
      roles(userB, Map("A shared" -> "viewer"))
    }

    "list a pipeline once, as owner, when its owner also holds a grant row on it" in {
      reset()
      val p = Seeds.pipeline(privilegedDb, userA, "A self-granted")
      Seeds.schedule(privilegedDb, p, Some("2030-01-01T09:00:00Z"))
      Seeds.grant(privilegedDb, p, Some(userA), "viewer")
      roles(userA, Map("A self-granted" -> "owner"))
      body(userA).fields("items").convertTo[Vector[JsValue]] should have size 1
    }

    "never surface a schedule through a public-only grant (grantee_id IS NULL)" in {
      reset()
      val p = Seeds.pipeline(privilegedDb, userA, "A public only")
      Seeds.schedule(privilegedDb, p, Some("2030-01-01T09:00:00Z"))
      Seeds.grant(privilegedDb, p, None, "viewer")
      roles(userB, Map.empty)
    }

    "keep the default mode owner-only with no accessRole" in {
      reset()
      val p = Seeds.pipeline(privilegedDb, userA, "A to B")
      Seeds.schedule(privilegedDb, p, Some("2030-01-01T09:00:00Z"))
      Seeds.grant(privilegedDb, p, Some(userB), "editor")
      req(HttpMethods.GET, "/api/pipeline-schedules", userB) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        responseAs[String].parseJson.asJsObject.fields("items") shouldBe JsArray()
      }
    }
  }
}
