package com.helio.services.workspace

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.services.sources.DataSourceService
import com.helio.services.workspace.WorkspaceTeardownService
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.workspace.WorkspaceTeardownRepository
import com.helio.api.protocols.workspace.TeardownResponse
import com.helio.domain.model._
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import java.nio.file.Files

/** HEL-366 tasks.md section 6 — `WorkspaceTeardownService.teardown` coverage.
 *
 *  **Real RLS, not the simplified `DbContext(db, db)` pattern most ACL specs
 *  use.** `WorkspaceTeardownRepository`'s remaining dependent-cascade guard
 *  (`sourceDependentPipelineConflict`) is raw SQL with NO explicit `owner_id`
 *  predicate — its entire cross-owner safety comes from Postgres RLS
 *  evaluating under `withUserContext` (design.md Decision 3/6). A test
 *  harness where both the app pool and the privileged pool connect as the
 *  `postgres` superuser (BYPASSRLS) would make every guard query see every
 *  owner's rows regardless of correctness, and 6.9 would pass for the wrong
 *  reason. This spec mirrors `RlsOwnerTablesSpec`'s dual-pool harness
 *  instead: the app pool connects as a real, non-superuser `helio_app_test`
 *  role so V35/V36 FORCE ROW LEVEL SECURITY policies are actually evaluated.
 *
 *  HEL-904 task 3.2: the `resourceKind = "data_type"` teardown branch (and
 *  its `outputTypeDependentPipelineConflict`/`sourceLinkConflict`/
 *  `panelBoundConflict` guards) is REMOVED outright, per the
 *  `workspace-tag-teardown` OpenSpec delta — Outputs cascade with their
 *  owning pipeline instead. The old sections 6.5/6.6/6.12 (which exercised
 *  exactly those retired guards) are removed below; every remaining section
 *  is updated to drop its `typesDeleted` assertions (the field itself is
 *  removed from `TeardownResponse`). Companion DataTypes minted by
 *  `DataSourceService.createStatic` (legacy path, still live until section
 *  4) are no longer torn down by this service at all -- `data_types.
 *  source_id` is `ON DELETE SET NULL` (V4), so a companion row simply
 *  survives its source's deletion, orphaned but present, exactly like any
 *  other resource this ticket doesn't touch. */
class WorkspaceTeardownServiceSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with BeforeAndAfterAll with TempDirectorySupport with WorkspaceTeardownServiceSupport {

  "teardown (6.3 happy path)" should {
    "delete only the tagged set, with correct per-kind counts, leaving untagged resources untouched" in {
      val tag = freshTag()

      // Fully self-contained tagged batch: source T, pipeline T (over the
      // same source).
      val src      = createTaggedSource(userA, Some(tag))
      val pipeline = createPipeline(userA, src.id, Some(tag))

      // Untouched control: a wholly untagged source + pipeline.
      val controlSrc      = createTaggedSource(userA, None)
      val controlPipeline = createPipeline(userA, controlSrc.id, None)

      val resp = teardown(userA, tag)

      resp.committed shouldBe true
      resp.blocked shouldBe false
      resp.conflicts shouldBe empty
      resp.sourcesDeleted shouldBe 1
      resp.pipelinesDeleted shouldBe 1

      sourceExists(src.id, userA) shouldBe false
      pipelineExists(pipeline.id, userA) shouldBe false

      sourceExists(controlSrc.id, userA) shouldBe true
      pipelineExists(controlPipeline.id, userA) shouldBe true
    }

    "cascade-delete a tagged pipeline's Outputs and their placements (HEL-907 tasks 2.1/5.8)" in {
      val tag      = freshTag()
      val src      = createTaggedSource(userA, Some(tag))
      val pipeline = createPipeline(userA, src.id, Some(tag))
      val (outputId, panelId) = seedOutputWithPlacement(pipeline.id, userA)

      outputExists(outputId, userA) shouldBe true
      panelExists(panelId) shouldBe true

      val resp = teardown(userA, tag)

      resp.committed shouldBe true
      resp.blocked shouldBe false
      pipelineExists(pipeline.id, userA) shouldBe false
      // Neither the Output nor its placement Panel carries its own tag --
      // both are torn down transitively via ON DELETE CASCADE from the
      // deleted pipeline row (outputs.pipeline_id, then panels.output_id).
      outputExists(outputId, userA) shouldBe false
      panelExists(panelId) shouldBe false
    }

    // HEL-907 evaluator-1 CR3: `create_dashboard` gained a `tag` param
    // (V95) specifically so the MCP E2E Sleeper-rebuild script's dashboards
    // are reclaimable by tag-scoped teardown, same as sources/pipelines
    // already were -- this proves the whole chain end to end at the service
    // layer (a standalone tagged dashboard, not incidentally via a
    // pipeline's Output placement).
    "delete a tagged dashboard, leaving an untagged one untouched, and reports the count" in {
      val tag = freshTag()

      val tagged   = seedTaggedDashboard(userA, Some(tag))
      val control  = seedTaggedDashboard(userA, None)

      val resp = teardown(userA, tag)

      resp.committed shouldBe true
      resp.blocked shouldBe false
      resp.dashboardsDeleted shouldBe 1

      dashboardExists(tagged.id, userA) shouldBe false
      dashboardExists(control.id, userA) shouldBe true
    }
  }


  // HEL-1434 G2 [guard]: green before and after the change (teardown already removed the object post-commit).
  "teardown (HEL-1434 G2 stored-object removal)" should {
    "G2 [guard] remove the stored object of a tagged csv source" in {
      val tag = freshTag()
      val csv = await(dataSourceService.createCsv("g2", "a,b\n1,2\n".getBytes("UTF-8"), Vector.empty, userA, Some(tag))) match {
        case Right(c: CsvSource) => c
        case other               => fail(s"expected a csv source, got $other")
      }
      val file = tmpDir.resolve(csv.config.path)
      Files.exists(file) shouldBe true
      teardown(userA, tag)
      sourceExists(csv.id, userA) shouldBe false
      Files.exists(file) shouldBe false
    }
  }

  "teardown (6.4 DataSource -> Pipeline dependent guard)" should {
    "block the whole call when the dependent pipeline is untagged, then succeed once it is tagged in" in {
      val tag = freshTag()
      val src = createTaggedSource(userA, Some(tag))
      val dep = createPipeline(userA, src.id, None) // untagged dependent

      val blockedResp = teardown(userA, tag)
      blockedResp.blocked shouldBe true
      blockedResp.committed shouldBe false
      blockedResp.conflicts should not be empty
      blockedResp.conflicts.exists(c => c.resourceKind == "data_source" && c.resourceId == src.id.value) shouldBe true
      blockedResp.sourcesDeleted shouldBe 0
      blockedResp.pipelinesDeleted shouldBe 0

      sourceExists(src.id, userA) shouldBe true
      pipelineExists(dep.id, userA) shouldBe true

      // Tag the dependent into the same batch, then retry.
      retagPipeline(dep.id, tag)

      val resp = teardown(userA, tag)
      resp.committed shouldBe true
      resp.blocked shouldBe false
      resp.sourcesDeleted shouldBe 1
      resp.pipelinesDeleted shouldBe 1

      sourceExists(src.id, userA) shouldBe false
      pipelineExists(dep.id, userA) shouldBe false
    }

    "block the whole call when the dependent pipeline is tagged into a DIFFERENT, live batch, " +
      "and leave that pipeline completely untouched" in {
      val tag       = freshTag()
      val otherTag  = freshTag()
      val src       = createTaggedSource(userA, Some(tag))
      val dep       = createPipeline(userA, src.id, Some(otherTag))

      val resp = teardown(userA, tag)
      resp.blocked shouldBe true
      resp.committed shouldBe false
      resp.conflicts.exists(c => c.resourceKind == "data_source" && c.resourceId == src.id.value) shouldBe true

      // Source is untouched (the block).
      sourceExists(src.id, userA) shouldBe true

      // The differently-tagged dependent pipeline is left COMPLETELY
      // untouched — not deleted, tag unchanged.
      val stillThere = await(pipelineRepo.findByIdOwned(PipelineId(dep.id), userA))
      stillThere shouldBe defined
      stillThere.get.tag shouldBe Some(otherTag)
    }
  }

  // ── 6.6a positive path: companion DataType is no longer torn down at all ─

  "teardown (6.6a positive path -- the ticket's primary use case)" should {
    // HEL-904 (4.1/4.3): `DataSourceService.createStatic` no longer mints a companion DataType
    // at all -- the source's schema lives inline on `data_sources.inferred_schema`, deleted
    // automatically with the row. There is no longer an orphan-survives scenario to assert.
    "delete a tagged DataSource, with no companion DataType ever created (HEL-904: the " +
      "data_type teardown branch is removed outright)" in {
      val tag = freshTag()
      val src = createTaggedSource(userA, Some(tag))

      val resp = teardown(userA, tag)
      resp.committed shouldBe true
      resp.blocked shouldBe false
      resp.sourcesDeleted shouldBe 1
      resp.pipelinesDeleted shouldBe 0

      sourceExists(src.id, userA) shouldBe false
    }
  }


  "teardown (6.7 idempotency)" should {
    "return all-zero counts on a repeat call with the same tag after success" in {
      val tag = freshTag()
      createTaggedSource(userA, Some(tag))

      val first = teardown(userA, tag)
      first.committed shouldBe true
      first.sourcesDeleted shouldBe 1

      val second = teardown(userA, tag)
      second.committed shouldBe true
      second.blocked shouldBe false
      second.sourcesDeleted shouldBe 0
      second.pipelinesDeleted shouldBe 0
    }
  }


  "teardown (6.8 dry run)" should {
    "report would-be counts for a clean set without deleting anything" in {
      val tag = freshTag()
      val src = createTaggedSource(userA, Some(tag))

      val resp = teardown(userA, tag, dryRun = true)
      resp.dryRun shouldBe true
      resp.committed shouldBe false
      resp.blocked shouldBe false
      resp.sourcesDeleted shouldBe 1

      sourceExists(src.id, userA) shouldBe true
    }

    "report the same conflicts a real call would hit, for a blocked set" in {
      val tag = freshTag()
      val src = createTaggedSource(userA, Some(tag))
      createPipeline(userA, src.id, None) // untagged dependent -> blocks

      val dry  = teardown(userA, tag, dryRun = true)
      val real = teardown(userA, tag, dryRun = false)

      dry.blocked shouldBe true
      dry.committed shouldBe false
      real.blocked shouldBe true
      real.committed shouldBe false
      dry.conflicts.map(c => (c.resourceKind, c.resourceId, c.reason)) shouldBe
        real.conflicts.map(c => (c.resourceKind, c.resourceId, c.reason))

      sourceExists(src.id, userA) shouldBe true
    }
  }

  // ── 6.9 Cross-owner isolation (the most important test in this change) ──

  "teardown (6.9 cross-owner isolation)" should {
    "never discover, count, report, or delete another owner's same-tagged resources" in {
      val tag = freshTag()

      // User B's own tagged resource graph.
      val bSrc      = createTaggedSource(userB, Some(tag))
      val bPipeline  = createPipeline(userB, bSrc.id, Some(tag))

      // User A's own, smaller tagged resource (source + companion only).
      val aSrc = createTaggedSource(userA, Some(tag))

      val resp = teardown(userA, tag)

      // A's response reflects ONLY A's own resources.
      resp.committed shouldBe true
      resp.blocked shouldBe false
      resp.conflicts shouldBe empty
      resp.sourcesDeleted shouldBe 1
      resp.pipelinesDeleted shouldBe 0

      sourceExists(aSrc.id, userA) shouldBe false

      // Direct DB assertion (not just trusting A's response shape): B's
      // same-tagged rows are all still present, queried as B.
      sourceExists(bSrc.id, userB) shouldBe true
      pipelineExists(bPipeline.id, userB) shouldBe true
    }

    "succeed with all-zero counts when the caller owns nothing tagged, even though another owner does" in {
      val tag = freshTag()
      val bSrc = createTaggedSource(userB, Some(tag))

      val resp = teardown(userA, tag)
      resp.committed shouldBe true
      resp.blocked shouldBe false
      resp.sourcesDeleted shouldBe 0
      resp.pipelinesDeleted shouldBe 0

      sourceExists(bSrc.id, userB) shouldBe true
    }
  }
}
