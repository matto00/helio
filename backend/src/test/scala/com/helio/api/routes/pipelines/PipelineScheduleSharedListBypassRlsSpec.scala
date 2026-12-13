package com.helio.api.routes.pipelines

import com.helio.api.JsonProtocols
import com.helio.domain.model.{AuthenticatedUser, UserId}
import com.helio.infrastructure.persistence.pipelines.PipelineScheduleRepository
import com.helio.services.pipelines.PipelineScheduleService
import com.helio.infrastructure.persistence.DbContext
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.{SharedPipelineSeeds => Seeds}
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.UUID

/** HEL-2096: the shared schedule list on a superuser (BYPASSRLS) pool, where the database policy does nothing and the
 *  access read's own `owner or named grant` predicate is the only guard (the harness that catches a dropped predicate;
 *  the RLS-role spec cannot, the policy hides the rows there anyway). */
class PipelineScheduleSharedListBypassRlsSpec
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

  private def scheduleRoutesFor(user: AuthenticatedUser): Route = {
    val ec  = routeEc
    val ctx = new DbContext(db, db)(ec)
    new PipelineScheduleRoutes(
      new PipelineScheduleService(new PipelineScheduleRepository(ctx)(ec), pipelineRepo)(ec), user)(ec).routes
  }

  private def names(user: AuthenticatedUser, query: String): Set[String] =
    Get(s"/pipeline-schedules$query") ~> scheduleRoutesFor(user) ~> check {
      status shouldBe StatusCodes.OK
      responseAs[String].parseJson.asJsObject.fields("items").convertTo[Vector[JsObject]]
        .map(_.fields("pipelineName").convertTo[String]).toSet.filter(_.startsWith("bypass"))
    }

  "GET /pipeline-schedules?include=shared without row-level security" should {
    "list owned and named-grant schedules only: a stranger and a public-only grant never see another user's" in {
      val viewer   = Seeds.pipeline(db, userAId, "bypass A to B viewer")
      val private_ = Seeds.pipeline(db, userAId, "bypass A private")
      val pub      = Seeds.pipeline(db, userAId, "bypass A public only")
      val toC      = Seeds.pipeline(db, userAId, "bypass A to C")
      Seq(viewer, private_, pub, toC).foreach(Seeds.schedule(db, _, Some("2030-01-01T09:00:00Z")))
      Seeds.grant(db, viewer, Some(userBId), "viewer")
      Seeds.grant(db, pub, None, "viewer")
      Seeds.grant(db, toC, Some(userCId), "viewer")

      names(userB, "?include=shared") shouldBe Set("bypass A to B viewer")
      names(userC, "?include=shared") shouldBe Set("bypass A to C")
      val d = AuthenticatedUser(UserId(UUID.randomUUID().toString))
      await(db.run(sqlu"INSERT INTO users (id, email, created_at) VALUES (${d.id.value}::uuid, ${s"d-${d.id.value}@helio.test"}, now())"))
      names(d, "?include=shared") shouldBe empty
    }

    "stop listing a schedule for a grantee once the grant is revoked" in {
      val p = Seeds.pipeline(db, userAId, "bypass revoked later")
      Seeds.schedule(db, p, Some("2030-01-01T09:00:00Z"))
      Seeds.grant(db, p, Some(userBId), "viewer")
      names(userB, "?include=shared") should contain("bypass revoked later")
      Seeds.revoke(db, p, userBId)
      names(userB, "?include=shared") should not contain "bypass revoked later"
    }

    "keep the default mode owner-only" in {
      val p = Seeds.pipeline(db, userAId, "bypass default hidden")
      Seeds.schedule(db, p, Some("2030-01-01T09:00:00Z"))
      Seeds.grant(db, p, Some(userBId), "editor")
      names(userB, "") should not contain "bypass default hidden"
    }
  }
}
