package com.helio.services.pipelines

import com.helio.testkit.TempDirectorySupport
import com.helio.services.ServiceError
import com.helio.services.pipelines.PipelineRunService
import com.helio.domain.engine.SchemaField
import com.helio.domain._
import com.helio.domain.model._
import com.helio.domain.engine.PipelineAnalyzeService.schemaFieldJsonFormat
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._
import spray.json.DefaultJsonProtocol._
import java.util.UUID

/** HEL-1974: the assertion-persistence, assert fail-policy and schema-drift baseline tests of `PipelineRunServiceSpec`; same subjects, shared setup in [[PipelineRunServiceSeedSupport]]. */
class PipelineRunServiceAssertionPersistenceSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll with TempDirectorySupport with PipelineRunServiceSeedSupport {

  "PipelineRunService.submit -> PipelineRunExecutor.executeRun (HEL-509 / 419-B assertion persistence)" should {

    "persists assertion results on a successful real run" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      await(insertStep(pid, "assert", AssertConfig(Vector(passingAssertRule)), dummyUser))

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]
      val runId = result.toOption.get.runId.get

      val results = await(pipelineRunRepo.listAssertionsByRunInternal(PipelineRunId(runId)))
      results should have size 1
      results.head.passed shouldBe true
      results.head.kind   shouldBe "notNull"
    }

    "persists partial assertion results after a failed real run" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      await(insertStep(pid, "assert", AssertConfig(Vector(passingAssertRule)), dummyUser))
      await(insertStep(pid, "stringops", failingStepConfig, dummyUser))

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Left[_, _]]

      val runs = await(pipelineRunRepo.listByPipeline(pid, dummyUser))
      runs should have size 1
      runs.head.status shouldBe "failed"

      val results = await(pipelineRunRepo.listAssertionsByRunInternal(PipelineRunId(runs.head.id)))
      results should have size 1
      results.head.passed shouldBe true
    }

    "persists assertion results on a successful dry run" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      await(insertStep(pid, "assert", AssertConfig(Vector(passingAssertRule)), dummyUser))

      val result = await(service.submit(pid, isDry = true, dummyUser))
      result shouldBe a[Right[_, _]]
      val runId = result.toOption.get.runId.get

      val results = await(pipelineRunRepo.listAssertionsByRunInternal(PipelineRunId(runId)))
      results should have size 1
      results.head.passed shouldBe true
    }

    "a failed dry run does not attempt to persist assertion results and resolves with the same error as before" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      await(insertStep(pid, "assert", AssertConfig(Vector(passingAssertRule)), dummyUser))
      await(insertStep(pid, "stringops", failingStepConfig, dummyUser))

      val before = countAssertionRows()
      val result = await(service.submit(pid, isDry = true, dummyUser))
      result shouldBe a[Left[_, _]]
      // HEL-1147: `failingStepConfig` is a step-CONFIGURATION failure (stringops extractRegex
      // without a pattern, D2 row StringOps:118), so it is now the named sibling of
      // UnprocessableEntity; the `message` is unchanged.
      val err = result.swap.toOption.get
      err shouldBe a[ServiceError.StepConfigInvalid]
      err.message should (startWith("Pipeline execution failed at step ") and include("(stringops)"))
      err.asInstanceOf[ServiceError.StepConfigInvalid].reason shouldBe "stringops operation 'extractRegex' requires 'pattern'"

      // No pipeline_runs row exists for a failed dry run, so there is nothing
      // to link an assertion result to — verify no row was written anywhere,
      // not just for a specific (unknowable) runId.
      countAssertionRows() shouldBe before
      await(pipelineRunRepo.listByPipeline(pid, dummyUser)) shouldBe empty
    }

    // HEL-1492 (inverts the old "resolves normally despite no persisted run row" pair): an editor grantee's run IS
    // recorded on the pipeline owner's history, with its assertions. (This spec's pool is a superuser one; the
    // NOBYPASSRLS proof of the same behaviour is PipelineRunEditorPersistenceSpec.)
    "an editor-grantee-triggered real run is recorded: a succeeded run row and its assertion result" in {
      val dsId    = seedDsWithData()
      val pid     = seedPipeline(dsId)
      await(insertStep(pid, "assert", AssertConfig(Vector(passingAssertRule)), dummyUser))
      val grantee = seedGrantee(pid, "editor")

      val result = await(service.submit(pid, isDry = false, grantee))
      result shouldBe a[Right[_, _]]

      val runs = await(pipelineRunRepo.listByPipeline(pid, dummyUser))
      runs.map(_.status) shouldBe Vector("succeeded")
      runs.head.triggeredByUserId shouldBe Some(UUID.fromString(grantee.id.value))
      await(pipelineRunRepo.listAssertionsByRunInternal(PipelineRunId(runs.head.id))) should have size 1
    }

    "an editor-grantee-triggered dry run is recorded: a dry_run row and its assertion result" in {
      val dsId    = seedDsWithData()
      val pid     = seedPipeline(dsId)
      await(insertStep(pid, "assert", AssertConfig(Vector(passingAssertRule)), dummyUser))
      val grantee = seedGrantee(pid, "editor")

      val result = await(service.submit(pid, isDry = true, grantee))
      result shouldBe a[Right[_, _]]

      val runs = await(pipelineRunRepo.listByPipeline(pid, dummyUser))
      runs.map(_.status) shouldBe Vector("dry_run")
      runs.head.triggeredByUserId shouldBe Some(UUID.fromString(grantee.id.value))
      await(pipelineRunRepo.listAssertionsByRunInternal(PipelineRunId(runs.head.id))) should have size 1
    }

    // HEL-1488 site 7: the `case Some("editor")` grant gate in `submit`. A viewer grantee must
    // be refused with the exact 403-mapped value, before any run executes. An editor grantee's
    // run is accepted and (HEL-1492) recorded like the owner's; the accept tests assert the returned
    // `RunResultResponse` (the execution effect).
    "refuses a viewer grantee's real run with exactly Forbidden(\"Forbidden\") and executes nothing" in {
      val dsId    = seedDsWithData()
      val pid     = seedPipeline(dsId)
      await(insertStep(pid, "assert", AssertConfig(Vector(passingAssertRule)), dummyUser))
      val grantee = seedGrantee(pid, "viewer")
      val before  = countAssertionRows()

      val result = await(service.submit(pid, isDry = false, grantee))
      result shouldBe Left(ServiceError.Forbidden("Forbidden"))

      countAssertionRows() shouldBe before
      await(pipelineRunRepo.listByPipeline(pid, dummyUser)) shouldBe empty
    }

    "refuses a viewer grantee's dry run with exactly Forbidden(\"Forbidden\") and executes nothing" in {
      val dsId    = seedDsWithData()
      val pid     = seedPipeline(dsId)
      await(insertStep(pid, "assert", AssertConfig(Vector(passingAssertRule)), dummyUser))
      val grantee = seedGrantee(pid, "viewer")
      val before  = countAssertionRows()

      val result = await(service.submit(pid, isDry = true, grantee))
      result shouldBe Left(ServiceError.Forbidden("Forbidden"))

      countAssertionRows() shouldBe before
    }

    // The observable effect of "the run executed" is the response itself: the seeded source's 2 rows.
    "an editor grantee's dry run executes: the response carries the source's 2 rows, not blocked" in {
      val dsId    = seedDsWithData()
      val pid     = seedPipeline(dsId)
      val grantee = seedGrantee(pid, "editor")

      val response = await(service.submit(pid, isDry = true, grantee)).getOrElse(fail("expected an editor grantee's run to be accepted"))
      response.rowCount shouldBe 2
      response.sourceRowCount shouldBe 2L
      response.blocked shouldBe false
    }

    "an editor grantee's real run executes: the response carries the source's 2 rows, not blocked" in {
      val dsId    = seedDsWithData()
      val pid     = seedPipeline(dsId)
      val grantee = seedGrantee(pid, "editor")

      val response = await(service.submit(pid, isDry = false, grantee)).getOrElse(fail("expected an editor grantee's run to be accepted"))
      response.rowCount shouldBe 2
      response.sourceRowCount shouldBe 2L
      response.blocked shouldBe false
    }
  }

  "PipelineRunService.submit -> PipelineRunExecutor.onRunSuccess (HEL-570 assert fail-policy)" should {

    "does not update the node_snapshots rows when blocked by an error-severity assertion, preserving the prior snapshot" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      // HEL-905: materialize the root node (None) BEFORE any step exists -- the assert step
      // added below chains onto the trunk but the Output stays attached to the root, so this
      // node key is exactly the one the assertions below read from.
      seedOutputAtTrunkLast(pid)

      // Establish a prior-good snapshot with no assert step at all -- capture the
      // trunk-last key (None, no steps yet) BEFORE the assert step below changes it.
      val firstRun = await(service.submit(pid, isDry = false, dummyUser))
      firstRun shouldBe a[Right[_, _]]
      firstRun.toOption.get.blocked shouldBe false

      val priorRows = await(nodeSnapshotRepo.listRows(pid.value, None, explicitRootId = None))
      priorRows should not be empty

      await(insertStep(pid, "assert", AssertConfig(Vector(blockingErrorRule)), dummyUser))

      val blockedRun = await(service.submit(pid, isDry = false, dummyUser))
      blockedRun shouldBe a[Right[_, _]]
      val response = blockedRun.toOption.get
      response.blocked shouldBe true
      response.blockedReason shouldBe defined

      // Blocked runs never call the node_snapshots write -- the pre-assert-step
      // key (None) is untouched.
      await(nodeSnapshotRepo.listRows(pid.value, None, explicitRootId = None)) shouldBe priorRows
    }

    "completes normally and updates node_snapshots when only a warn-severity assertion fails" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      await(insertStep(pid, "assert", AssertConfig(Vector(nonBlockingWarnRule)), dummyUser))
      seedOutputAtTrunkLast(pid) // HEL-905: materialize the assert step's own node.

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]
      val response = result.toOption.get
      response.blocked shouldBe false
      response.blockedReason shouldBe None

      snapshotRows(pid) should have size 2

      val runs = await(pipelineRunRepo.listByPipeline(pid, dummyUser))
      runs.head.status shouldBe "succeeded"

      val assertions = await(pipelineRunRepo.listAssertionsByRunInternal(PipelineRunId(runs.head.id)))
      assertions should have size 1
      assertions.head.passed   shouldBe false
      assertions.head.severity shouldBe "warn"
    }

    "marks a blocked run's terminal status failed with an errorLog naming the failing rule, not the generic exception placeholder" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      await(insertStep(pid, "assert", AssertConfig(Vector(blockingErrorRule)), dummyUser))

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]

      val runs = await(pipelineRunRepo.listByPipeline(pid, dummyUser))
      runs should have size 1
      runs.head.status shouldBe "failed"
      runs.head.rowCount shouldBe None
      runs.head.errorLog shouldBe defined
      runs.head.errorLog.get should include("rowCountMax")
      runs.head.errorLog.get should not include "Pipeline execution failed"

      val pipeline = await(pipelineRepo.findByIdInternal(pid)).get
      pipeline.lastRunStatus shouldBe Some("failed")
    }

    "persists ALL evaluated assertion results for a blocked run — passing, warn, and the blocking error alike" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      await(insertStep(
        pid, "assert",
        AssertConfig(Vector(passingAssertRule, nonBlockingWarnRule, blockingErrorRule)),
        dummyUser
      ))

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]
      val runId = result.toOption.get.runId.get

      val results = await(pipelineRunRepo.listAssertionsByRunInternal(PipelineRunId(runId)))
      results should have size 3
      results.map(_.passed) should contain theSameElementsAs Vector(true, false, false)
      results.map(_.severity) should contain theSameElementsAs Vector("error", "warn", "error")
    }

    "a dry run with a failing error-severity assertion still completes with status dry_run, unaffected by the fail policy" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      await(insertStep(pid, "assert", AssertConfig(Vector(blockingErrorRule)), dummyUser))

      val result = await(service.submit(pid, isDry = true, dummyUser))
      result shouldBe a[Right[_, _]]
      val response = result.toOption.get
      response.blocked shouldBe false
      response.blockedReason shouldBe None

      val runs = await(pipelineRunRepo.listByPipeline(pid, dummyUser))
      runs should have size 1
      runs.head.status shouldBe "dry_run"

      val results = await(pipelineRunRepo.listAssertionsByRunInternal(PipelineRunId(runs.head.id)))
      results should have size 1
      results.head.passed shouldBe false
    }
  }


  "PipelineRunService.submit -> PipelineRunSucceededWrites.onUnblockedRunSuccess (HEL-462 schema-drift baseline capture)" should {

    "persists last_source_schema (matching the source DataType's declared fields) on a successful real run" in {
      val dsId = seedDsWithData()
      seedSourceDataType(dsId, """[{"name":"name","type":"string"},{"name":"score","type":"double"}]""")
      val pid  = seedPipeline(dsId)

      await(pipelineRepo.findLastSourceSchema(pid, dummyUser)) shouldBe None

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]

      val baselineJson = await(pipelineRepo.findLastSourceSchema(pid, dummyUser))
      baselineJson shouldBe defined
      val baseline = baselineJson.get.parseJson.convertTo[Vector[SchemaField]]
      baseline should contain theSameElementsAs Vector(SchemaField("name", "string"), SchemaField("score", "float"))
    }

    "does not persist a schema-drift baseline on a successful dry run" in {
      val dsId = seedDsWithData()
      seedSourceDataType(dsId, """[{"name":"name","type":"string"}]""")
      val pid  = seedPipeline(dsId)

      val result = await(service.submit(pid, isDry = true, dummyUser))
      result shouldBe a[Right[_, _]]

      await(pipelineRepo.findLastSourceSchema(pid, dummyUser)) shouldBe None
    }

    "does not persist a schema-drift baseline when the run is blocked by an error-severity assertion" in {
      val dsId = seedDsWithData()
      seedSourceDataType(dsId, """[{"name":"name","type":"string"}]""")
      val pid  = seedPipeline(dsId)
      await(insertStep(pid, "assert", AssertConfig(Vector(blockingErrorRule)), dummyUser))

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]
      result.toOption.get.blocked shouldBe true

      await(pipelineRepo.findLastSourceSchema(pid, dummyUser)) shouldBe None
    }

    "overwrites a stale baseline with the latest source schema on a subsequent successful run" in {
      val dsId = seedDsWithData()
      val sourceDtId = seedSourceDataType(dsId, """[{"name":"name","type":"string"}]""")
      val pid  = seedPipeline(dsId)

      await(service.submit(pid, isDry = false, dummyUser)) shouldBe a[Right[_, _]]
      val firstBaseline = await(pipelineRepo.findLastSourceSchema(pid, dummyUser)).get.parseJson.convertTo[Vector[SchemaField]]
      firstBaseline shouldBe Vector(SchemaField("name", "string"))

      // Source schema changes out from under the pipeline (column added).
      updateSourceDataTypeFields(sourceDtId, """[{"name":"name","type":"string"},{"name":"region","type":"string"}]""")

      await(service.submit(pid, isDry = false, dummyUser)) shouldBe a[Right[_, _]]
      val secondBaseline = await(pipelineRepo.findLastSourceSchema(pid, dummyUser)).get.parseJson.convertTo[Vector[SchemaField]]
      secondBaseline should contain theSameElementsAs Vector(SchemaField("name", "string"), SchemaField("region", "string"))
    }
  }


}
