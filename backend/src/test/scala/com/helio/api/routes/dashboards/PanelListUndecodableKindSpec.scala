package com.helio.api.routes.dashboards

import com.helio.domain.model._
import com.helio.infrastructure.persistence.pipelines.OutputRepository
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.OutputHistoryApiHarness
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._

import java.util.UUID
import scala.concurrent.{Await, ExecutionContext}
import scala.concurrent.duration._

/** HEL-2048 (standing constraint C2): a live Output whose stored kind this build cannot decode (a rolling deploy in
 *  which a migration widened the CHECK before this instance knows the new kind, as V141 did for `insight`) is served
 *  un-removed, without `outputKind`, and the page still answers. The DB CHECK stops a route-level seed from reaching this,
 *  so the resolver is driven directly with an `OutputRepository` whose standing statement reports a kind no build knows. */
class PanelListUndecodableKindSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with BeforeAndAfterAll
    with OutputHistoryApiHarness {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  override protected def harnessEc: ExecutionContext     = typedSystem.executionContext

  private var ownerId: String = _
  override def beforeAll(): Unit = { super.beforeAll(); startHarness(); ownerId = seedUser() }
  override def afterAll(): Unit  = { stopHarness(); super.afterAll() }

  private def seedPanel(kind: String): (String, String) = {
    val (_, oid) = seedPipelineWithOutput(ownerId, kind)
    val dashId   = UUID.randomUUID().toString
    val panelId  = UUID.randomUUID().toString
    awaitDb(db.run(DBIO.seq(
      sqlu"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id)
               VALUES ($dashId, 'Dash', $ownerId, now(), now(),
                       '{"background":"transparent","gridBackground":"transparent"}',
                       '{"lg":[],"md":[],"sm":[],"xs":[]}', ${ownerId}::uuid)""",
      sqlu"""INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, kind, output_id, owner_id)
               VALUES ($panelId, $dashId, 'P', $ownerId, now(), now(),
                       '{"background":"transparent","color":"inherit","transparency":0.0}',
                       'output', $oid, ${ownerId}::uuid)"""
    )))
    (dashId, panelId)
  }

  private def listWith(repo: OutputRepository, dashId: String) = {
    val resolver = new PublicPanelListResolver(
      panelRepo, Some(AuthenticatedUser(UserId(ownerId))), repo, Some(pipelineRepo), Some(snapshotRepo), Some(dashboardRepo)
    )(harnessEc)
    Await.result(resolver.panelList(dashId, Page(0, 100), ResourceAccess.Owner), 30.seconds)
  }

  "a live Output whose kind this build cannot decode" should {
    "stay un-removed, carry no outputKind, and not fail the page" in {
      val (dashId, _) = seedPanel("metric")
      val bogus = new OutputRepository(ctx)(harnessEc) {
        override def liveOutputKinds(dashboardId: DashboardId, outputIds: Iterable[String]) =
          super.liveOutputKinds(dashboardId, outputIds).map(_.map { case (id, _) => id -> "hologram" })(harnessEc)
      }
      val page = listWith(bogus, dashId)
      page.items should have size 1
      page.items.head.outputAccess shouldBe None
      page.items.head.outputKind shouldBe None
    }

    "control: the real repository reports the decoded kind for the same panel" in {
      val (dashId, _) = seedPanel("metric")
      val page = listWith(outputRepo, dashId)
      page.items.head.outputAccess shouldBe None
      page.items.head.outputKind shouldBe Some("metric")
    }
  }
}
