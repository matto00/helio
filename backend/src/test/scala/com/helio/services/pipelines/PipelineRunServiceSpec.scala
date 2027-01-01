package com.helio.services.pipelines

import com.helio.testkit.TempDirectorySupport
import com.helio.services.ServiceError
import com.helio.services.pipelines.PipelineRunService
import com.helio.domain.ai.{AiStepClient, AiStepFailure, AiStepRequest}
import com.helio.domain.engine.SourceReadLimits
import com.helio.domain._
import com.helio.domain.model._
import com.helio.domain.steps.{AnalyzeWithAiConfig, AnalyzeWithAiOutputField, LookupConfig, UnionConfig}
import com.helio.domain.engine.{NodeKey, PipelineExecutionBackend, PipelineExecutionOutcome}
import com.helio.domain.engine.PipelineAnalyzeService.schemaFieldJsonFormat
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.spark.PipelineRunCache
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile
import spray.json._
import spray.json.DefaultJsonProtocol._
import java.nio.file.Paths
import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}
import com.helio.domain.steps.SecondaryInput

/** HEL-509 (419-B): `PipelineRunExecutor.executeRun`'s assertion-persistence
 *  wiring — real run / dry run, success / failure, owner / editor-grantee.
 *  Modelled after `PipelineRunRoutesSpec`'s real-Postgres fixture but calls
 *  `PipelineRunService.submit` directly (service-layer, not route-layer). */
class PipelineRunServiceSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll with TempDirectorySupport with PipelineRunServiceSeedSupport {

  "PipelineRunService.recordUnrunnable (HEL-755 design.md D3)" should {

    "persists a failed pipeline_runs row and updates the pipeline's lastRunStatus to failed" in {
      val dsId   = seedDsWithData()
      val pid    = seedPipeline(dsId)
      val reason = "rest_api sources aren't executed automatically yet — this pipeline was created without a run."

      val response = await(service.recordUnrunnable(pid, reason, dummyUser))
      response.blocked shouldBe true
      response.blockedReason shouldBe Some(reason)
      response.rowCount shouldBe 0
      response.rows shouldBe empty
      response.runId shouldBe defined

      // The field PipelineListTable.tsx's StatusBadge and PipelineDetailFooter.tsx
      // already render — proving "visibly needs-attention" without any frontend change.
      val pipeline = await(pipelineRepo.findByIdInternal(pid)).get
      pipeline.lastRunStatus shouldBe Some("failed")

      val runs = await(pipelineRunRepo.listByPipeline(pid, dummyUser))
      runs should have size 1
      runs.head.status   shouldBe "failed"
      runs.head.errorLog shouldBe Some(reason)
      runs.head.rowCount shouldBe None
      runs.head.id       shouldBe response.runId.get
    }
  }


  "PipelineRunService truncation reporting (HEL-861)" should {

    // Task 7.1: the ticket's own 3303-row repro shape, end to end through a real run.
    "a real run over a REST source with more rows than the cap reports truncation, naming both 1000 and 3303" in {
      val dsId = seedRestDs(RestBigUrl)
      val pid  = seedPipeline(dsId)
      await(insertStep(pid, "limit", LimitConfig(2000), dummyUser))

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]
      val response = result.toOption.get

      response.sourceRowCount shouldBe 1000L
      response.sourceTruncated shouldBe true
      response.sourceAvailableRowCount shouldBe Some(3303L)
      response.truncationNotice shouldBe defined
      response.truncationNotice.get should include("read the first 1000 rows")
      response.truncationNotice.get should include("3303")
      response.truncatedReads should have size 1
      response.truncatedReads.head.availableRowCount shouldBe Some(3303L)
    }

    // Task 7.2: no false positives — a source under the cap reports no truncation.
    "a real run over a source under the cap reports no truncation" in {
      val dsId = seedRestDs(RestSuccessUrl)
      val pid  = seedPipeline(dsId)

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]
      val response = result.toOption.get

      response.sourceTruncated shouldBe false
      response.truncationNotice shouldBe None
      response.truncatedReads shouldBe empty
    }

    // Task 7.6c: the step-preview path over a truncated SECONDARY source — a separate code path
    // from the real-run test above (2.2c), which today passes no truncationSink at all. This test
    // must fail if that sink is dropped from the preview site.
    "previewStep over a union step reading a truncated secondary source reports sourceTruncated: true" in {
      val primaryDsId = seedRestDs(RestSuccessUrl) // primary is UNDER the cap
      val pid          = seedPipeline(primaryDsId)
      val secondaryDsId = seedRestDs(RestBigUrl) // secondary is OVER the cap
      val step = await(insertStep(
        pid, "union", UnionConfig(secondaryInput = SecondaryInput.Source(secondaryDsId), mode = "byPosition"), dummyUser
      ))

      val result = await(service.previewStep(pid, step.id.value, dummyUser))
      result shouldBe a[Right[_, _]]
      val response = result.toOption.get

      response.sourceTruncated shouldBe true
      response.truncatedReads.map(_.dataSourceName) should contain("ds-rest")
    }

    // HEL-890 (design.md D3/D4(ii)): the genuinely uncovered surface -- the line-1513 case above
    // only asserts `sourceTruncated` and that `truncatedReads` names the secondary; NOTHING in
    // this file asserts a secondary entry's per-entry NUMERIC detail (`rowsRead`,
    // `availableRowCount`). Primary is under the cap (so the top-level scalars read as
    // "complete") while a `lookup` secondary is over it -- the exact contradictory-fields shape
    // from the ticket's field report. Distinct names via `seedRestDsNamed` (CR5): `seedRestDs`
    // hardcodes `"ds-rest"` for both sources, and `truncationFields` dedupes by name, which would
    // make "names the secondary" vacuous.
    "a real run with the primary under the cap and a lookup secondary over the cap reports the secondary's per-entry rowsRead/availableRowCount, distinct from the (legitimately equal) primary scalars" in {
      val primaryDsId   = seedRestDsNamed(RestSuccessUrl, "primary-under-cap")
      val pid           = seedPipeline(primaryDsId)
      val secondaryDsId = seedRestDsNamed(RestBigUrl, "secondary-over-cap")
      await(insertStep(
        pid, "lookup",
        LookupConfig(secondaryInput = SecondaryInput.Source(secondaryDsId), sourceKey = "id", lookupKey = "id", columns = Vector.empty),
        dummyUser
      ))

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]
      val response = result.toOption.get

      // Run-wide flag is true (a secondary was cut) even though the primary alone looks complete.
      response.sourceTruncated shouldBe true
      // Task 3.2: these are the PRIMARY's own scalars (non-goal: backend names stay as-is) --
      // `stubConnector`'s default arm returns a single-row payload for any URL other than the
      // keyed ones above, so the primary here reads 1 of 1 available: legitimately equal, which
      // is exactly why the top-level pair alone is misleading.
      response.sourceRowCount shouldBe 1L
      response.sourceAvailableRowCount shouldBe Some(1L)

      response.truncatedReads should have size 1
      val secondaryRead = response.truncatedReads.head
      secondaryRead.dataSourceName shouldBe "secondary-over-cap"
      secondaryRead.rowsRead shouldBe 1000L
      secondaryRead.availableRowCount shouldBe Some(3303L)
      // Task 3.2: the per-entry proof that rows were actually lost on the secondary.
      secondaryRead.availableRowCount.get should be > secondaryRead.rowsRead
    }

    // HEL-861 (evaluation-1 item 3): `truncationFields`'s dedupe used to be
    // `groupBy(...).values` (hash-ordered) — a multi-source notice could name its sources in a
    // different order between two identical runs, and the primary source was not guaranteed to
    // come first. Pins BOTH: primary first, secondaries in first-seen (step-execution) order.
    "a real run with the primary AND two distinct secondary sources truncated reports them in a stable order — primary first, then step-execution order" in {
      val primaryDsId = seedRestDsNamed(RestBigUrl, "primary-source")
      val pid          = seedPipeline(primaryDsId)
      val unionSecondaryDsId  = seedRestDsNamed(RestBigUrl, "union-secondary")
      val lookupSecondaryDsId = seedRestDsNamed(RestBigUrl, "lookup-secondary")
      await(insertStep(
        pid, "union", UnionConfig(secondaryInput = SecondaryInput.Source(unionSecondaryDsId), mode = "byPosition"), dummyUser
      ))
      await(insertStep(
        pid, "lookup",
        LookupConfig(secondaryInput = SecondaryInput.Source(lookupSecondaryDsId), sourceKey = "id", lookupKey = "id", columns = Vector.empty),
        dummyUser
      ))

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]
      val response = result.toOption.get

      response.truncatedReads.map(_.dataSourceName) shouldBe Vector(
        "primary-source", "union-secondary", "lookup-secondary"
      )
    }
  }

  // nobody measured, was asserted nowhere until now. No DB / no PipelineRunService instance
  // needed — this is a pure function of the composer.
  "PipelineRunService.composeTruncationNotice (HEL-861)" should {

    "the unknown-total branch says the total is not known and names no total figure" in {
      val notice = PipelineRunService.composeTruncationNotice(
        Vector(TruncatedRead("db", 1000L, None, None, SourceReadLimits.DefaultRowCap))
      )
      notice shouldBe defined
      notice.get should include("not known")
      notice.get should not include "3303"
      // No digit sequence other than the cap itself (1000) may appear — a total figure of any
      // other size would mean the composer is implying a number nobody measured.
      val digitGroups = """\d+""".r.findAllIn(notice.get).toVector
      digitGroups.distinct shouldBe Vector("1000")
    }

    "the known-total branch names both the read count and the available total" in {
      val notice = PipelineRunService.composeTruncationNotice(
        Vector(TruncatedRead("db", 1000L, Some(3303L), None, SourceReadLimits.DefaultRowCap))
      )
      notice shouldBe defined
      notice.get should include("1000")
      notice.get should include("3303")
      notice.get should not include "not known"
    }

    "returns None when nothing was truncated" in {
      PipelineRunService.composeTruncationNotice(Vector.empty) shouldBe None
    }

    "says both that rows were dropped and that more are waiting, and blames no row cap" in {
      val notice = PipelineRunService.composeTruncationNotice(
        Vector(TruncatedRead("db", 10000L, None, None, 10000, olderRowsDropped = Some(3L), moreRowsWaiting = true))
      ).getOrElse(fail("no notice"))
      notice should include("3 older rows have been dropped")
      notice should include("""Source "db" has more new rows than one run reads.""")
      notice should not include "run cap"
    }
  }

  // HEL-891: pipeline-output DataType schema union across all output rows, not row 0 alone.
  // Fixture (i) (`RestHeterogeneousUrl`) carries all seven shapes task 1.1 enumerates.
  // HEL-904 task 4.5: "PipelineRunService.onUnblockedRunSuccess (HEL-891 schema union)" describe
  // block removed outright -- upsertFieldsFromRows/DataType.fields no longer exist; the schema-
  // union inference engine itself (SchemaInferenceEngine.inferShallowFromJsObjects) survives for
  // a future Output-schema caller (design.md line 89), just not exercised via this deleted path.
  // (Note, HEL-1429: `onUnblockedRunSuccess` now lives in `PipelineRunSucceededWrites`; the quoted
  // describe title above is the deleted block's verbatim title, kept as written.)

  // HEL-1108 (design.md D10/C10, tasks.md 3b.1-3b.3): closing the preview viewer-drain hole --
  // a preview whose target closure contains an ENABLED AI step is authorized like `submit`
  // (owner or editor grantee only), never `findByIdShared` alone.
  "PipelineRunService.previewStep (HEL-1108 D10: AI-step preview authorization)" should {

    def seedPipelineWithAiStep(): (PipelineId, PipelineStep) = {
      val dsId   = seedRestDs("https://pipeline-run-service.test/ai-preview-default")
      val pid    = seedPipeline(dsId)
      val cfg    = AnalyzeWithAiConfig(inputField = "name", instruction = "go", outputSchema = Vector(AnalyzeWithAiOutputField("sentiment", "string")))
      val target = await(insertStep(pid, "analyzewithai", cfg, dummyUser))
      (pid, target)
    }

    def grantViewer(pid: PipelineId, granteeId: String): Unit = {
      import slick.jdbc.PostgresProfile.api._
      await(db.run(DBIO.seq(
        sqlu"""INSERT INTO users (id, email, created_at)
               VALUES ($granteeId::uuid, ${s"$granteeId@test.local"}, now())""",
        sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role)
               VALUES ('pipeline', ${pid.value}, $granteeId::uuid, 'viewer')"""
      )))
    }

    def grantEditor(pid: PipelineId, granteeId: String): Unit = {
      import slick.jdbc.PostgresProfile.api._
      await(db.run(DBIO.seq(
        sqlu"""INSERT INTO users (id, email, created_at)
               VALUES ($granteeId::uuid, ${s"$granteeId@test.local"}, now())""",
        sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role)
               VALUES ('pipeline', ${pid.value}, $granteeId::uuid, 'editor')"""
      )))
    }

    // 3b.1/3b.2
    "denies a viewer grantee previewing a closure containing an enabled AI step, with ZERO model calls" in {
      val (pid, target) = seedPipelineWithAiStep()
      val spyAiClient    = new PipelineRunServiceSpec.SpyAiStepClient
      val aiService = new PipelineRunService(
        pipelineRepo, stepRepo, dataSourceRepo, pipelineRunRepo,
        new PipelineRunCache(), registry = null, new LocalFileSystem(Paths.get("/")), connector = stubConnector,
        outputRepo = outputRepo, nodeSnapshotRepo = nodeSnapshotRepo, aiStepClient = spyAiClient
      )
      val viewerId = UUID.randomUUID().toString
      grantViewer(pid, viewerId)

      val result = await(aiService.previewStep(pid, target.id.value, AuthenticatedUser(UserId(viewerId))))
      result shouldBe a[Left[_, _]]
      result.left.toOption.get shouldBe a[ServiceError.Forbidden]
      spyAiClient.lastOwnerUserId shouldBe None
    }

    // 3b.3: owner and editor previews are unaffected; charged to the OWNER.
    "still permits the owner to preview a closure containing an enabled AI step, charged to the owner" in {
      val (pid, target) = seedPipelineWithAiStep()
      val spyAiClient    = new PipelineRunServiceSpec.SpyAiStepClient
      val aiService = new PipelineRunService(
        pipelineRepo, stepRepo, dataSourceRepo, pipelineRunRepo,
        new PipelineRunCache(), registry = null, new LocalFileSystem(Paths.get("/")), connector = stubConnector,
        outputRepo = outputRepo, nodeSnapshotRepo = nodeSnapshotRepo, aiStepClient = spyAiClient
      )

      await(aiService.previewStep(pid, target.id.value, dummyUser))
      spyAiClient.lastOwnerUserId shouldBe Some(dummyUser.id.value)
    }

    "still permits an editor grantee to preview a closure containing an enabled AI step, charged to the OWNER" in {
      val (pid, target) = seedPipelineWithAiStep()
      val spyAiClient    = new PipelineRunServiceSpec.SpyAiStepClient
      val aiService = new PipelineRunService(
        pipelineRepo, stepRepo, dataSourceRepo, pipelineRunRepo,
        new PipelineRunCache(), registry = null, new LocalFileSystem(Paths.get("/")), connector = stubConnector,
        outputRepo = outputRepo, nodeSnapshotRepo = nodeSnapshotRepo, aiStepClient = spyAiClient
      )
      val editorId = UUID.randomUUID().toString
      grantEditor(pid, editorId)

      // The spy AiStepClient always denies (`Unavailable`), so the preview itself still fails --
      // the point under test is that authorization passes (never `Forbidden`) and the call
      // reaches the AI seam at all, charged to the OWNER, not the editor.
      val result = await(aiService.previewStep(pid, target.id.value, AuthenticatedUser(UserId(editorId))))
      result.left.toOption should not be Some(ServiceError.Forbidden("Forbidden"))
      spyAiClient.lastOwnerUserId shouldBe Some(dummyUser.id.value)
    }

    "still permits a viewer grantee to preview a closure with NO AI step, exactly as before" in {
      val dsId    = seedRestDs("https://pipeline-run-service.test/no-ai-preview-default")
      val pid     = seedPipeline(dsId)
      val target  = await(insertStep(pid, "limit", LimitConfig(5), dummyUser))
      val viewerId = UUID.randomUUID().toString
      grantViewer(pid, viewerId)

      val result = await(service.previewStep(pid, target.id.value, AuthenticatedUser(UserId(viewerId))))
      result shouldBe a[Right[_, _]]
    }
  }

}

object PipelineRunServiceSpec {

  /** HEL-957 (design.md Decision 4): captures the `steps` vector handed to `execute`, then
   *  delegates to a real backend so the run still completes normally. This is the only
   *  mechanism that observes `evaluateNodeRowsForBackfill`'s slice directly -- its persisted
   *  output is read through the same node-keyed lookup the step-preview site uses, so it
   *  cannot discriminate the widening mutation on its own. */
  final class SpyExecutionBackend(delegate: PipelineExecutionBackend) extends PipelineExecutionBackend {
    @volatile var capturedSteps: Option[Vector[PipelineStep]] = None

    def execute(
        pipeline: Pipeline,
        roots: Vector[(String, DataSource)],
        steps: Vector[PipelineStep],
        dataSourceRepo: DataSourceRepository,
        assertionSink: AssertionSink,
        truncationSink: TruncationSink,
        retain: Set[NodeKey],
        onNodeProgress: (NodeKey, Long) => Unit = (_, _) => (),
        writeBackSink: WriteBackSink = new WriteBackSink,
        ownerUserId: Option[String] = None
    )(implicit ec: ExecutionContext): Future[PipelineExecutionOutcome] = {
      capturedSteps = Some(steps)
      delegate.execute(pipeline, roots, steps, dataSourceRepo, assertionSink, truncationSink, retain, onNodeProgress, writeBackSink, ownerUserId)
    }
  }

  /** HEL-1108 (design.md D2/C11, tasks.md 2.4a): records the `ownerUserId` every AI request
   *  actually carried, proving the pipeline owner (not merely SOME value) reached the seam from
   *  a specific execution site. */
  final class SpyAiStepClient extends AiStepClient {
    @volatile var lastOwnerUserId: Option[String] = None
    override def complete(request: AiStepRequest): Future[Either[AiStepFailure, String]] = {
      lastOwnerUserId = request.ownerUserId
      Future.successful(Left(AiStepFailure.Unavailable("spy: not a real client")))
    }
  }
}
