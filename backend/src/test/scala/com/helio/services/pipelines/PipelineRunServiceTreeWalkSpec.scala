package com.helio.services.pipelines

import com.helio.testkit.TempDirectorySupport
import com.helio.services.pipelines.PipelineRunService
import com.helio.domain._
import com.helio.domain.model._
import com.helio.domain.steps.{FilterCondition, FilterConfig, RenameConfig}
import com.helio.domain.engine.PipelineAnalyzeService.schemaFieldJsonFormat
import com.helio.infrastructure.persistence.pipelines.PipelineStepRepository
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile
import spray.json._
import spray.json.DefaultJsonProtocol._
import java.util.UUID

/** HEL-1974: the run-history summary, paged-truncation and tree-walk materialization tests of `PipelineRunServiceSpec`; same subjects, shared setup in [[PipelineRunServiceSeedSupport]]. */
class PipelineRunServiceTreeWalkSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll with TempDirectorySupport with PipelineRunServiceSeedSupport {

  "PipelineRunService.history (HEL-576 assertion summary)" should {

    "reports accurate passed/warnFailed/errorFailed counts and only the FAILED results' details" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      await(insertStep(
        pid, "assert",
        AssertConfig(Vector(passingAssertRule, nonBlockingWarnRule, blockingErrorRule)),
        dummyUser
      ))

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]

      val history = await(service.history(pid, dummyUser))
      history shouldBe a[Right[_, _]]
      val records = history.toOption.get
      records should have size 1
      val summary = records.head.assertions
      summary.passed      shouldBe 1
      summary.warnFailed   shouldBe 1
      summary.errorFailed shouldBe 1
      summary.failures should have size 2
      summary.failures.map(_.severity) should contain theSameElementsAs Vector("warn", "error")
    }

    "reports a zero-valued summary for a run with no assert steps" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]

      val history = await(service.history(pid, dummyUser))
      val records = history.toOption.get
      records should have size 1
      val summary = records.head.assertions
      summary.passed      shouldBe 0
      summary.warnFailed   shouldBe 0
      summary.errorFailed shouldBe 0
      summary.failures shouldBe empty
    }
  }


  "A paged truncated read in persisted run history (HEL-1013)" should {
    "round-trip pagesFetched through the persisted JSONB, and decode an old row that has no pagesFetched key" in {
      import PostgresProfile.api._
      val dsId = seedRestDs(RestSuccessUrl)
      val pid  = seedPipeline(dsId)
      def insert(payload: String): String = {
        val runId = UUID.randomUUID().toString
        await(db.run(sqlu"""
          INSERT INTO pipeline_runs
            (id, pipeline_id, status, started_at, completed_at, row_count, trigger_source, truncated_reads)
          VALUES ($runId, ${pid.value}, 'succeeded', now(), now(), 1000, 'manual', $payload::jsonb)
        """))
        runId
      }
      val pagedId = insert("""{"primaryAvailableRowCount":null,"reads":[{"dataSourceName":"Paged","rowsRead":1000,"availableRowCount":null,"pagesFetched":3}]}""")
      val oldId   = insert("""{"primaryAvailableRowCount":2500,"reads":[{"dataSourceName":"Old","rowsRead":1000,"availableRowCount":2500}]}""")

      val records = await(service.history(pid, dummyUser)).toOption.get
      val paged   = records.find(_.id == pagedId).get.truncation.get
      paged.reads.map(_.pagesFetched) shouldBe Vector(Some(3))
      paged.notice.get should include("across 3 pages")
      val old = records.find(_.id == oldId).get.truncation.get
      old.reads.map(_.pagesFetched) shouldBe Vector(None)
      old.notice.get should include("out of 2500 available")
    }
  }

  // HEL-861 (evaluation-1 item 2): direct unit coverage of `composeTruncationNotice`'s
  // unknown-total (SQL) branch — the driver-level SQL truncation test (task 7.3) only asserted
  // `SourceReadStats`; the wording for this branch, the one most at risk of implying a number
  "PipelineRunService (HEL-905 P1.2: tree-walk materialized-node persistence)" should {

    // HEL-1424: a run records per-column nullability from the materialized rows.
    "records nullable per column on outputs.schema (a null score is nullable, name is not)" in {
      val dsId = seedDsWithDataIncludingNullScore()
      val pid  = seedPipeline(dsId)
      val outputId = seedOutputAtTrunkLast(pid)

      await(service.submit(pid, isDry = false, dummyUser)) shouldBe a[Right[_, _]]

      val schema = await(outputRepo.findByIdInternal(outputId)).get.schema
      schema.map(f => f.name -> f.nullable).toMap shouldBe Map("name" -> Some(false), "score" -> Some(true))
    }

    "materializes a tail's own node into node_snapshots/outputs.schema, distinct from the trunk-last node" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      val trunkStep = await(insertStep(pid, "rename", RenameConfig(Map("name" -> "renamed")), dummyUser))
      // Tail rooted off the ROOT (position 1) -- a filter keeping only "alice".
      val tail = await(stepRepo.insertInternal(
        pid, "filter", FilterConfig("AND", Vector(FilterCondition("name", "=", Some("alice")))),
        enabled = true, parentStepId = None
      , explicitRootId = None))
      seedOutputAtTrunkLast(pid) // materializes the trunk-last node (the rename step)
      val tailOutput = await(outputRepo.insertInternal(pid, Some(tail.id), dummyUser.id, "tail-output", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]

      // Trunk node: both rows, renamed.
      val trunkRows = await(nodeSnapshotRepo.listRows(pid.value, Some(trunkStep.id.value), explicitRootId = None))
      trunkRows should have size 2
      trunkRows.foreach(_.fields.keySet should contain("renamed"))

      // Tail node: only "alice", evaluated from the ROOT's frame (never renamed -- the tail
      // seeded from the root, not from the trunk's rename output).
      val tailRows = await(nodeSnapshotRepo.listRows(pid.value, Some(tail.id.value), explicitRootId = None))
      tailRows should have size 1
      tailRows.head.fields.keySet should contain("name")
      tailRows.head.fields.keySet should not contain "renamed"

      val updatedTailOutput = await(outputRepo.findByIdInternal(tailOutput.id)).get
      updatedTailOutput.schema.map(_.name) should contain("name")
    }

    // HEL-905 (evaluation-1.md CR2): a two-step tail -- the MID-tail node (not the terminal one)
    // must ALSO get its own node_snapshots/outputs.schema, not just the tail's last step.
    "materializes a MID-tail node, not only the tail's terminal node" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      val trunkStep = await(insertStep(pid, "rename", RenameConfig(Map("name" -> "renamed")), dummyUser))
      // Tail off the root: midTail (filter to alice) -> terminalTail (rename name->finalName).
      val midTail = await(stepRepo.insertInternal(
        pid, "filter", FilterConfig("AND", Vector(FilterCondition("name", "=", Some("alice")))),
        enabled = true, parentStepId = None
      , explicitRootId = None))
      val terminalTail = await(stepRepo.insertInternal(
        pid, "rename", RenameConfig(Map("score" -> "finalScore")),
        enabled = true, parentStepId = Some(midTail.id)
      , explicitRootId = None))
      seedOutputAtTrunkLast(pid)
      val midOutput = await(outputRepo.insertInternal(pid, Some(midTail.id), dummyUser.id, "mid-output", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))
      val terminalOutput = await(outputRepo.insertInternal(pid, Some(terminalTail.id), dummyUser.id, "terminal-output", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]

      val midRows = await(nodeSnapshotRepo.listRows(pid.value, Some(midTail.id.value), explicitRootId = None))
      midRows should have size 1
      midRows.head.fields.keySet should contain("score")
      midRows.head.fields.keySet should not contain "finalScore"

      val terminalRows = await(nodeSnapshotRepo.listRows(pid.value, Some(terminalTail.id.value), explicitRootId = None))
      terminalRows should have size 1
      terminalRows.head.fields.keySet should contain("finalScore")

      await(outputRepo.findByIdInternal(midOutput.id)).get.schema.map(_.name) should contain("score")
      await(outputRepo.findByIdInternal(terminalOutput.id)).get.schema.map(_.name) should contain("finalScore")
    }

    // HEL-905 (skeptic-final-2.md CR1 / tasks.md 4.3, ticket.md AC, specs/pipeline-execution
    // /spec.md:33-39): two Outputs attached to the SAME node must share exactly one snapshot
    // row set -- the fold is keyed by node, `overwriteRows` is called once per node key, and
    // BOTH Outputs derive their schema from that one row set, never doubled or diverging.
    "two Outputs on one node share one snapshot row set" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      val trunkStep = await(insertStep(pid, "rename", RenameConfig(Map("name" -> "renamed")), dummyUser))
      val outputA = await(outputRepo.insertInternal(pid, Some(trunkStep.id), dummyUser.id, "output-a", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))
      val outputB = await(outputRepo.insertInternal(pid, Some(trunkStep.id), dummyUser.id, "output-b", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]

      // One row set for the node -- not doubled by having two Outputs attached to it.
      val nodeRows = await(nodeSnapshotRepo.listRows(pid.value, Some(trunkStep.id.value), explicitRootId = None))
      nodeRows should have size 2
      nodeRows.foreach(_.fields.keySet should contain("renamed"))

      // Both Outputs derive their schema from that SAME row set -- non-empty and equal.
      val schemaA = await(outputRepo.findByIdInternal(outputA.id)).get.schema
      val schemaB = await(outputRepo.findByIdInternal(outputB.id)).get.schema
      schemaA should not be empty
      schemaA shouldBe schemaB
    }

    // HEL-913 task 5.8 (R12 runtime half, the REAL end-to-end proof -- MultiRootIsolationSpec
    // (task 5.8c) only proves the repository layer in isolation; this drives an actual
    // two-root pipeline through the real `PipelineRunService.submit` run path and asserts a
    // root-bound Output on EACH root refreshes from its OWN root's data, not the other's or a
    // "first root wins" default.
    "a root-bound Output on a two-root pipeline refreshes from its OWN root on a real run" in {
      val ds0 = seedDsWithData()      // root 0: alice/bob (name, score)
      val ds1 = seedDsWithOtherData() // root 1: berlin/madrid/oslo (city)
      val pid = seedPipeline(ds0)
      val root1Id = addSecondRoot(pid, ds1)

      val output0 = await(outputRepo.insertInternal(pid, nodeStepId = None, dummyUser.id, "root0-output", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))
      val output1 = await(outputRepo.insertInternal(pid, nodeStepId = None, dummyUser.id, "root1-output", OutputKind.Table, explicitRootId = Some(PipelineRootId(root1Id)), actor = AuthenticatedUser(dummyUser.id)))

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]

      // Root 0's snapshot: alice/bob, `name`/`score` columns -- never berlin/madrid/oslo.
      // `explicitRootId = Some(pid.value)`, NOT `None`: `seedPipeline`'s V98-backfill convention
      // makes root 0's own id equal the pipeline's id, and this test deliberately does NOT rely
      // on the unscoped `(None, None)` fallback -- that fallback mixes every root's rows
      // together under multi-root (task 5.8b-iv's own point), so a correct multi-root caller
      // must always name its root explicitly once more than one exists.
      val root0Rows = await(nodeSnapshotRepo.listRows(pid.value, nodeStepId = None, explicitRootId = Some(pid.value)))
      root0Rows should have size 2
      root0Rows.foreach(_.fields.keySet should contain("name"))
      root0Rows.foreach(_.fields.keySet should not contain "city")

      // Root 1's snapshot: berlin/madrid/oslo, `city` column -- never alice/bob's fields, and
      // NOT collapsed into root 0's row set (proves isolation, not just "a" root's write).
      val root1Rows = await(nodeSnapshotRepo.listRows(pid.value, nodeStepId = None, explicitRootId = Some(root1Id)))
      root1Rows should have size 3
      root1Rows.foreach(_.fields.keySet should contain("city"))
      root1Rows.foreach(_.fields.keySet should not contain "name")

      // Each Output's schema was refreshed from its OWN root's row set.
      val schema0 = await(outputRepo.findByIdInternal(output0.id)).get.schema
      val schema1 = await(outputRepo.findByIdInternal(output1.id)).get.schema
      schema0.map(_.name) should contain("name")
      schema1.map(_.name) should contain("city")
      schema1.map(_.name) should not contain "name"
    }

    // HEL-905 (skeptic-final-2.md CR2 / tasks.md 4.4, ticket.md AC, specs/pipeline-execution
    // /spec.md:41-45): only nodes with an attached Output are materialized -- a node with NO
    // Output must have zero node_snapshots rows after a successful run, even though the tree
    // walk evaluates and produces a NodeOutcome for it.
    //
    // HEL-947 (revised design, see PipelineRunService.backfillOutputNode's doc): this per-run
    // gate is UNCHANGED from HEL-905 -- measured write-amplification against a realistic
    // 14-step/10k-row pipeline (15x node_snapshots rows, ~14x table size, ~2x run wall-clock;
    // see PR #525) ruled out making every run snapshot every node. HEL-947's backfill instead
    // happens ONLY at Output create/edit time, targeted at the single node in question --
    // covered by OutputRoutesRowsSortSpec's "created AFTER its node already ran" test, not here.
    "only materialized nodes appear in node_snapshots after a run" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      // Intermediate trunk step: NO Output attached -- must stay unmaterialized.
      val unmaterializedStep = await(insertStep(pid, "rename", RenameConfig(Map("name" -> "renamed")), dummyUser))
      // Trunk-last step: the ONLY materialized node (has an Output).
      val materializedStep = await(insertStep(pid, "rename", RenameConfig(Map("score" -> "finalScore")), dummyUser))
      await(outputRepo.insertInternal(pid, Some(materializedStep.id), dummyUser.id, "final-output", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]

      // The materialized node has rows.
      await(nodeSnapshotRepo.listRows(pid.value, Some(materializedStep.id.value), explicitRootId = None)) should have size 2
      // The root (no Output) and the intermediate trunk step (no Output) both have NONE --
      // even though the tree walk evaluated them and produced a NodeOutcome for each.
      await(nodeSnapshotRepo.listRows(pid.value, None, explicitRootId = None)) shouldBe empty
      await(nodeSnapshotRepo.listRows(pid.value, Some(unmaterializedStep.id.value), explicitRootId = None)) shouldBe empty
    }

    // HEL-905 (evaluation-1.md CR1): previewing a step ON A TAIL must return the TAIL's own
    // rows, not the trunk's terminal frame -- the pre-fix regression the evaluator caught.
    "previewStep on a tail step returns the tail's own rows, not the trunk's terminal frame" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      val trunkStep = await(insertStep(pid, "rename", RenameConfig(Map("name" -> "renamed")), dummyUser))
      val tailStep = await(stepRepo.insertInternal(
        pid, "filter", FilterConfig("AND", Vector(FilterCondition("name", "=", Some("alice")))),
        enabled = true, parentStepId = None
      , explicitRootId = None))

      val result = await(service.previewStep(pid, tailStep.id.value, dummyUser))
      result shouldBe a[Right[_, _]]
      val response = result.toOption.get
      // The tail's own row (filtered to "alice", never renamed) -- NOT the trunk's 2-row,
      // renamed frame that `outcome.rows` alone would incorrectly return.
      response.rowCount shouldBe 1
      response.rows.head.fields.keySet should contain("name")
      response.rows.head.fields.keySet should not contain "renamed"
    }

    // HEL-905 (evaluation-1.md CR7, ticket.md:24 AC, tasks.md 5.2): a dry run's response rows for
    // the trunk-last node equal exactly what a subsequent live run persists to node_snapshots for
    // that same node, over the same input -- both calls walk the identical tree.
    "dry-run response rows equal the live-run's persisted node_snapshots for the same input (AC, tasks.md 5.2)" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      await(insertStep(pid, "rename", RenameConfig(Map("name" -> "renamed")), dummyUser))
      seedOutputAtTrunkLast(pid)

      val dryResult = await(service.submit(pid, isDry = true, dummyUser))
      dryResult shouldBe a[Right[_, _]]
      val dryRows = dryResult.toOption.get.rows

      val liveResult = await(service.submit(pid, isDry = false, dummyUser))
      liveResult shouldBe a[Right[_, _]]

      val persistedRows = snapshotRows(pid)
      persistedRows shouldBe dryRows
    }

    "a dry run persists nothing to node_snapshots even for a materialized node" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      seedOutputAtTrunkLast(pid)

      val result = await(service.submit(pid, isDry = true, dummyUser))
      result shouldBe a[Right[_, _]]

      await(nodeSnapshotRepo.listRows(pid.value, None, explicitRootId = None)) shouldBe empty
    }

    // NOTE (HEL-905 finding, not this ticket's regression): a genuinely violating graph (two
    // position-0 children of one node) is unit-tested directly against `executeTree`
    // (`InProcessPipelineEngineTreeWalkSpec`) -- that is the layer this ticket's AC/task 2.7
    // actually targets. An end-to-end `service.submit` test is NOT included here: this
    // violating shape can only be produced via direct SQL (no production write path can create
    // it -- `spliceInsertAtInternal`/`insertInternal`/`reorderInternal` all preserve the
    // invariant by construction, per their own doc comments), AND
    // `PipelineStepRepository.listByPipelineInternal`'s pre-existing (HEL-904)
    // `executionOrder`/`walk` helper already silently drops the second position-0 child before
    // the engine ever sees it (`children.find(_.position == 0)` picks the first match; the
    // duplicate satisfies neither the trunk-child nor the tail-root filter, so it is dropped
    // from the returned Vector rather than surfaced). This pre-dates and is independent of this
    // ticket's tree-walk/InvalidGraph work -- flagged as a spinoff candidate (`executionOrder`
    // should itself detect and surface a violating duplicate), not fixed inline here.
  }

}
