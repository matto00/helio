package com.helio.api.routes.pipelines

import com.helio.api.JsonProtocols
import com.helio.domain.model.{AuthenticatedUser, UserId}
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.{SharedPipelineSeeds => Seeds}
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.UUID

/** HEL-2077: the shared pipeline list on a superuser (BYPASSRLS) pool, where the database policy does nothing and the
 *  list's own `owner or named grant` predicate is the only guard. This is the harness that catches a dropped predicate
 *  (a stranger would see every pipeline); the RLS-role spec cannot, because the policy hides the rows there anyway. */
class PipelineSharedListBypassRlsSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with PipelineAclSupport {

  private val userCId = UUID.randomUUID().toString
  private val userC   = AuthenticatedUser(UserId(userCId))

  override protected def seedUsers(): Unit = {
    super.seedUsers()
    await(db.run(sqlu"INSERT INTO users (id, email, created_at) VALUES ($userCId::uuid, ${s"user-c-$userCId@helio.test"}, now())"))
  }

  private def listFor(user: AuthenticatedUser, query: String): Vector[JsObject] =
    Get(s"/pipelines$query") ~> routesFor(user) ~> check {
      status shouldBe StatusCodes.OK
      responseAs[String].parseJson.asInstanceOf[JsArray].elements.map(_.asJsObject)
    }

  private def roles(items: Vector[JsObject]): Map[String, Option[String]] =
    items.map(o => o.fields("name").convertTo[String] -> o.fields.get("accessRole").map(_.convertTo[String])).toMap

  "GET /pipelines?include=shared without row-level security" should {
    "list owned and named-grant pipelines only: a stranger and a public-only grant never see another user's pipeline" in {
      val own     = Seeds.pipeline(db, userBId, "bypass B owned")
      val viewer  = Seeds.pipeline(db, userAId, "bypass A to B viewer")
      val editor  = Seeds.pipeline(db, userAId, "bypass A to B editor")
      val private_ = Seeds.pipeline(db, userAId, "bypass A private")
      val pub     = Seeds.pipeline(db, userAId, "bypass A public only")
      val toC     = Seeds.pipeline(db, userAId, "bypass A to C")
      Seeds.grant(db, viewer, Some(userBId), "viewer")
      Seeds.grant(db, editor, Some(userBId), "editor")
      Seeds.grant(db, pub, None, "viewer")
      Seeds.grant(db, toC, Some(userCId), "viewer")
      own should not be empty
      private_ should not be empty

      val b = roles(listFor(userB, "?include=shared")).filter(_._1.startsWith("bypass"))
      b shouldBe Map("bypass B owned" -> Some("owner"), "bypass A to B viewer" -> Some("viewer"), "bypass A to B editor" -> Some("editor"))

      val c = roles(listFor(userC, "?include=shared")).filter(_._1.startsWith("bypass"))
      c shouldBe Map("bypass A to C" -> Some("viewer"))

      // a user with no grant at all (a stranger to every pipeline of A) sees none of A's
      val d = AuthenticatedUser(UserId(UUID.randomUUID().toString))
      await(db.run(sqlu"INSERT INTO users (id, email, created_at) VALUES (${d.id.value}::uuid, ${s"d-${d.id.value}@helio.test"}, now())"))
      listFor(d, "?include=shared") shouldBe empty
    }

    "stop listing a pipeline for a grantee once the grant is revoked" in {
      val p = Seeds.pipeline(db, userAId, "bypass revoked later")
      Seeds.grant(db, p, Some(userBId), "viewer")
      roles(listFor(userB, "?include=shared")).keySet should contain("bypass revoked later")
      Seeds.revoke(db, p, userBId)
      roles(listFor(userB, "?include=shared")).keySet should not contain "bypass revoked later"
    }

    "keep the default list owner-only" in {
      val p = Seeds.pipeline(db, userAId, "bypass default hidden")
      Seeds.grant(db, p, Some(userBId), "editor")
      val items = listFor(userB, "")
      roles(items).keySet should not contain "bypass default hidden"
      roles(items).values.toSet.flatten shouldBe Set("owner")
    }
  }
}
