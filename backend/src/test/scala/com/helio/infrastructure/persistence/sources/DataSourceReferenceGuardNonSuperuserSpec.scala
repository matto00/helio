package com.helio.infrastructure.persistence.sources

import com.helio.domain.model.AuthenticatedUser
import com.helio.infrastructure.persistence.workspace.WorkspaceTeardownRepository
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import scala.jdk.CollectionConverters._

/** HEL-1252 -- the non-superuser (RLS-honouring) proof for the data-source reference guard and the
 *  workspace-teardown dependent check. Dev/CI normally connect as a BYPASSRLS superuser, which makes
 *  every visibility claim pass vacuously (MISTAKES.md), so this spec runs over TWO genuinely distinct
 *  pools -- an app pool as `helio_migration_test` (NOSUPERUSER NOBYPASSRLS, FORCE RLS applies) and a
 *  separate `helio_privileged` pool -- exactly like `V100ZeroRootGuardNonSuperuserSpec` (whose role
 *  setup is copied verbatim). A third, superuser pool backs the "RLS masked" contrast fixtures.
 *
 *  Fixtures are inserted on a privileged connection so no insert is ever gated by RLS. */
class DataSourceReferenceGuardNonSuperuserSpec extends AnyWordSpec with Matchers with HelioRouteTest with DataSourceReferenceGuardSupport {

  private def pipelineExists(id: String): Boolean =
    withPriv { c =>
      val rs = c.createStatement().executeQuery(s"SELECT count(*) FROM pipelines WHERE id = '$id'")
      rs.next(); rs.getInt(1) == 1
    }

  // ── 1.2 / 6.3: teardown, hidden referencing pipeline, non-superuser ────────────────────────────

  "workspace teardown over a non-BYPASSRLS app pool" should {

    "6.3a block, unnamed, when a HIDDEN pipeline joins the tagged source (secondary input)" in {
      val caller = seedUser(uuid()); val stranger = seedUser(uuid())
      val tag = s"t-${uuid()}"
      val target = seedSource(caller, "ref-target", Some(tag))
      val base   = seedSource(stranger, "ref-base")
      val (pid, roots) = seedPipeline(stranger, "STRANGER-JOIN-PIPELINE", Vector(base))
      seedStep(pid, roots.head, "join", secondaryJson(target))
      appRoleSeesPipeline(caller, pid) shouldBe false // liveness

      val out = teardown(teardownRepo, tag, dryRun = false, caller)
      withClue(s"outcome=$out: ") {
        out.blocked shouldBe true
        out.committed shouldBe false
        out.toString should not include pid
        out.toString should not include "STRANGER-JOIN-PIPELINE"
        out.conflicts.map(_.reason).foreach { r => r should startWith("This data source "); r should endWith(".") }
      }
      sourceExists(target) shouldBe true
    }

    "6.3b block, unnamed, when a HIDDEN pipeline has the tagged source as one of SEVERAL roots" in {
      val caller = seedUser(uuid()); val stranger = seedUser(uuid())
      val tag = s"t-${uuid()}"
      val target = seedSource(caller, "ref-target", Some(tag))
      val other  = seedSource(stranger, "ref-other")
      val (pid, _) = seedPipeline(stranger, "STRANGER-MULTIROOT-PIPELINE", Vector(other, target))
      appRoleSeesPipeline(caller, pid) shouldBe false

      val out = teardown(teardownRepo, tag, dryRun = false, caller)
      withClue(s"outcome=$out: ") {
        out.blocked shouldBe true
        out.toString should not include pid
        out.toString should not include "STRANGER-MULTIROOT-PIPELINE"
      }
      sourceExists(target) shouldBe true
      pipelineExists(pid) shouldBe true
    }

    "6.3c block, unnamed, when a HIDDEN pipeline is SOLELY rooted on the tagged source (pre-fix: V99/V100 P0001)" in {
      val caller = seedUser(uuid()); val stranger = seedUser(uuid())
      val tag = s"t-${uuid()}"
      val target = seedSource(caller, "ref-target", Some(tag))
      val (pid, _) = seedPipeline(stranger, "STRANGER-SOLEROOT-PIPELINE", Vector(target))
      appRoleSeesPipeline(caller, pid) shouldBe false

      val out = teardown(teardownRepo, tag, dryRun = false, caller)
      withClue(s"outcome=$out: ") {
        out.blocked shouldBe true
        out.toString should not include pid
        out.toString should not include "STRANGER-SOLEROOT-PIPELINE"
      }
      sourceExists(target) shouldBe true
    }

    "6.3d dry run reports the same hidden-reference block a real call would hit" in {
      val caller = seedUser(uuid()); val stranger = seedUser(uuid())
      val tag = s"t-${uuid()}"
      val target = seedSource(caller, "ref-target", Some(tag))
      val base   = seedSource(stranger, "ref-base")
      val (pid, roots) = seedPipeline(stranger, "STRANGER-DRY-PIPELINE", Vector(base))
      seedStep(pid, roots.head, "lookup", secondaryJson(target))

      val out = teardown(teardownRepo, tag, dryRun = true, caller)
      out.blocked shouldBe true
      out.toString should not include pid
    }

    "6.3e block, unnamed, when a HIDDEN pipeline's upsert step targets the tagged source" in {
      val caller = seedUser(uuid()); val stranger = seedUser(uuid())
      val tag = s"t-${uuid()}"
      val target = seedSource(caller, "ref-target", Some(tag))
      val base   = seedSource(stranger, "ref-base")
      val (pid, roots) = seedPipeline(stranger, "STRANGER-UPSERT-PIPELINE", Vector(base))
      seedStep(pid, roots.head, "upsertsource", upsertJson(target))

      val out = teardown(teardownRepo, tag, dryRun = false, caller)
      out.blocked shouldBe true
      out.toString should not include pid
      sourceExists(target) shouldBe true
    }

    "6.3f block, unnamed, when a HIDDEN form panel (foreign dashboard) is bound to the tagged source" in {
      val caller = seedUser(uuid()); val stranger = seedUser(uuid())
      val tag = s"t-${uuid()}"
      val target = seedSource(caller, "ref-target", Some(tag))
      val dash   = seedDashboard(stranger, "STRANGER-DASHBOARD")
      val panel  = seedFormPanel(dash, stranger, "STRANGER-FORM-PANEL", target)

      val out = teardown(teardownRepo, tag, dryRun = false, caller)
      out.blocked shouldBe true
      out.toString should not include panel
      out.toString should not include dash
      out.toString should not include "STRANGER-FORM-PANEL"
      sourceExists(target) shouldBe true
    }
  }

  "workspace teardown over a BYPASSRLS superuser pool (the dev/CI shape)" should {
    "6.4d name no hidden id or name (pre-fix the superuser connection SEES and names the hidden root pipeline)" in {
      val caller = seedUser(uuid()); val stranger = seedUser(uuid())
      val tag = s"t-${uuid()}"
      val target = seedSource(caller, "ref-target", Some(tag))
      val other  = seedSource(stranger, "ref-other")
      val (pid, _) = seedPipeline(stranger, "STRANGER-SUPER-PIPELINE", Vector(other, target))

      val out = teardown(superTeardownRepo, tag, dryRun = false, caller)
      withClue(s"outcome=$out: ") {
        out.blocked shouldBe true
        out.toString should not include pid
        out.toString should not include "STRANGER-SUPER-PIPELINE"
      }
    }
  }


  // ── teardown: visible naming, in-batch exemption, foreign tagged dependents ────────────────────

  "workspace teardown dependent check (any role)" should {

    "6.4a name a VISIBLE out-of-batch referencing pipeline and form panel" in {
      val caller = seedUser(uuid())
      val tag = s"t-${uuid()}"
      val target = seedSource(caller, "ref-target", Some(tag))
      val base   = seedSource(caller, "ref-base")
      val (pid, roots) = seedPipeline(caller, "VISIBLE-JOIN-PIPELINE", Vector(base)) // untagged
      seedStep(pid, roots.head, "join", secondaryJson(target))
      val dash  = seedDashboard(caller, "VISIBLE-DASH") // untagged
      val panel = seedFormPanel(dash, caller, "VISIBLE-FORM-PANEL", target)

      val out = teardown(teardownRepo, tag, dryRun = false, caller)
      out.blocked shouldBe true
      val reason = out.conflicts.map(_.reason).mkString
      reason should include(pid); reason should include("VISIBLE-JOIN-PIPELINE"); reason should include("join input")
      reason should include(panel); reason should include("VISIBLE-FORM-PANEL")
    }

    "6.4b exempt exactly what this call deletes: caller-owned T-tagged pipeline and T-tagged dashboard's form panel" in {
      val caller = seedUser(uuid())
      val tag = s"t-${uuid()}"
      val target = seedSource(caller, "ref-target", Some(tag))
      val base   = seedSource(caller, "ref-base")
      val (pid, roots) = seedPipeline(caller, "IN-BATCH-PIPELINE", Vector(base), Some(tag))
      seedStep(pid, roots.head, "join", secondaryJson(target))
      seedStep(pid, roots.head, "upsertsource", upsertJson(target), position = 1)
      val dash = seedDashboard(caller, "IN-BATCH-DASH", Some(tag))
      seedFormPanel(dash, caller, "IN-BATCH-PANEL", target)

      val out = teardown(teardownRepo, tag, dryRun = false, caller)
      withClue(s"outcome=$out: ") {
        out.blocked shouldBe false
        out.committed shouldBe true
      }
      sourceExists(target) shouldBe false
      pipelineExists(pid) shouldBe false
      sourceExists(base) shouldBe true
    }

    "6.4c another user's identically T-tagged referencing pipeline still blocks, and is neither deleted nor counted" in {
      val caller = seedUser(uuid()); val stranger = seedUser(uuid())
      val tag = s"t-${uuid()}"
      val target = seedSource(caller, "ref-target", Some(tag))
      val base   = seedSource(stranger, "ref-base")
      val (pid, roots) = seedPipeline(stranger, "FOREIGN-TAGGED-PIPELINE", Vector(base), Some(tag))
      seedStep(pid, roots.head, "join", secondaryJson(target))

      val out = teardown(teardownRepo, tag, dryRun = false, caller)
      out.blocked shouldBe true
      out.pipelinesDeleted shouldBe 0
      out.toString should not include pid
      out.toString should not include "FOREIGN-TAGGED-PIPELINE"
      pipelineExists(pid) shouldBe true
      sourceExists(target) shouldBe true
    }

    "6.4g a foreign T-tagged pipeline and T-tagged dashboard that are VISIBLE (granted to the caller) still block, named, never deleted" in {
      val caller = seedUser(uuid()); val stranger = seedUser(uuid())
      val tag = s"t-${uuid()}"
      val target = seedSource(caller, "ref-target", Some(tag))
      val base   = seedSource(stranger, "ref-base")
      val (pid, roots) = seedPipeline(stranger, "GRANTED-TAGGED-PIPELINE", Vector(base), Some(tag))
      seedStep(pid, roots.head, "join", secondaryJson(target))
      grant("pipeline", pid, Some(caller))
      val dash = seedDashboard(stranger, "GRANTED-TAGGED-DASH", Some(tag))
      grant("dashboard", dash, Some(caller))
      val panel = seedFormPanel(dash, stranger, "GRANTED-TAGGED-PANEL", target)

      val out = teardown(teardownRepo, tag, dryRun = false, caller)
      out.blocked shouldBe true
      val reason = out.conflicts.map(_.reason).mkString
      reason should include(pid)
      reason should include(panel)
      pipelineExists(pid) shouldBe true
      sourceExists(target) shouldBe true
    }

    "6.4e a form panel on an untagged dashboard blocks; the dashboard shared WITH the caller is named" in {
      val caller = seedUser(uuid()); val stranger = seedUser(uuid())
      val tag = s"t-${uuid()}"
      val target = seedSource(caller, "ref-target", Some(tag))
      val dash = seedDashboard(stranger, "SHARED-WITH-CALLER-DASH")
      grant("dashboard", dash, Some(caller))
      seedFormPanel(dash, stranger, "SHARED-PANEL", target)

      val out = teardown(teardownRepo, tag, dryRun = false, caller)
      out.blocked shouldBe true
      out.conflicts.map(_.reason).mkString should include("SHARED-PANEL")
    }

    "6.4f the IN-TRANSACTION narrowing check blocks identity-free on a BYPASSRLS connection (which sees hidden pipelines)" in {
      val caller = seedUser(uuid()); val stranger = seedUser(uuid())
      val tag = s"t-${uuid()}"
      val target = seedSource(caller, "ref-target", Some(tag))
      val other  = seedSource(stranger, "ref-other")
      // Multi-root, so the V99/V100 trigger never fires and the in-tx query is what blocks.
      val (pid, _) = seedPipeline(stranger, "STRANGER-INTX-PIPELINE", Vector(other, target))
      // Skip the privileged pre-check so the in-tx query is the only thing that can block.
      val inTxOnly = new WorkspaceTeardownRepository(superCtx)(ec) {
        override protected def dependentConflicts(t: String, u: AuthenticatedUser) =
          super.dependentConflicts(t, u).map { case (sources, _) => (sources, Vector.empty) }(ec)
      }
      val out = teardown(inTxOnly, tag, dryRun = false, caller)
      withClue(s"outcome=$out: ") {
        out.blocked shouldBe true
        out.conflicts should not be empty
        out.toString should not include pid
        out.toString should not include "STRANGER-INTX-PIPELINE"
      }
      sourceExists(target) shouldBe true
    }
  }
}
