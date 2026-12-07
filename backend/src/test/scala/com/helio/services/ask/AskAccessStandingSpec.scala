package com.helio.services.ask

import com.helio.api.http.{AccessCheckerImpl, ResourceType => AclResourceType, ResourceTypeRegistry}
import com.helio.domain.model.{AuthenticatedUser, DashboardId, UserId}
import com.helio.infrastructure.persistence.auth.ResourcePermissionRepository
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.pipelines.OutputRepository
import com.helio.testsupport.PanelOutputStandingFixture

import scala.concurrent.ExecutionContext.Implicits.global

/** HEL-1863: a dashboard ask's scope holds only Outputs whose creator still has edit standing (dashboard AND pipeline),
 *  re-resolved on every call, so a revoke between two tool calls takes effect on the next one. */
class AskAccessStandingSpec extends PanelOutputStandingFixture {

  private def access(): AskAccess = {
    val dashboards = new DashboardRepository(ctx)
    val registry   = new ResourceTypeRegistry(AclResourceType("dashboard", id => dashboards.findByIdInternal(DashboardId(id)).map(_.map(_.ownerId.value))))
    val checker    = new AccessCheckerImpl(new ResourcePermissionRepository(ctx), registry)
    // `pipelineService` (the 3rd argument) is read only by the Output scope's grant check; the dashboard scope under test
    // never touches it, so no stub is built for it.
    new AskAccess(checker, new OutputRepository(ctx), null, new PanelRepository(ctx))
  }

  private def scoped(user: String, dashboard: String): Set[String] =
    await(access().resolve(AskScope.DashboardScope(dashboard), AuthenticatedUser(UserId(user)))).toOption.get.outputs.map(_.outputId).toSet

  "AskAccess.resolve(DashboardScope)" should {
    "include the creator's Outputs while live and drop them on revoke, downgrade and pipeline-grant loss, restoring on re-grant" in {
      val w = seedStandingWorld()
      scoped(userA, w.dashboard) should contain(w.tableOutput)
      revoke("dashboard", w.dashboard, userB)
      scoped(userA, w.dashboard) should not contain w.tableOutput
      grant("dashboard", w.dashboard, userB, "editor")
      scoped(userA, w.dashboard) should contain(w.tableOutput)
      setRole("dashboard", w.dashboard, userB, "viewer")
      scoped(userA, w.dashboard) should not contain w.tableOutput
      scoped(userC, w.dashboard).size shouldBe 1 // only A's own Output remains for a viewer asking
    }
    "drop an Output whose creator lost the pipeline grant even on a dashboard the creator edits" in {
      val w = seedStandingWorld()
      val cPipe = seedPipeline(userC, "src-c")
      grant("pipeline", cPipe, userB, "editor")
      val out = seedOutput(cPipe, userB, "table")
      seedPanel(w.dashboard, userB, out, "[]")
      scoped(userA, w.dashboard) should contain(out)
      revoke("pipeline", cPipe, userB)
      scoped(userA, w.dashboard) should not contain out
    }
  }
}
