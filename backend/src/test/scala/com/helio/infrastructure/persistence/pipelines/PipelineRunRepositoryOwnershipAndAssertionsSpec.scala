package com.helio.infrastructure.persistence.pipelines

import com.helio.infrastructure.persistence.pipelines.PipelineRunRepository
import com.helio.services.pipelines.PipelineRunService
import com.helio.domain.model.{AssertionResult, PipelineRunId}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile
import spray.json._

import java.time.Instant
import java.util.UUID

/** Part of the split of `PipelineRunRepositorySpec`: see PipelineRunRepositorySpec for the shared setup and rationale. */
class PipelineRunRepositoryOwnershipAndAssertionsSpec extends AnyWordSpec with Matchers with PipelineRunRepositorySupport {

  "PipelineRunRepository" should {

    // ── HEL-265 CS2: cross-user ACL enforcement (JOIN to pipelines.owner_id) ──


    "listByPipeline returns empty vector for a non-owner (CS2)" in {
      val pid   = seedPipeline()
      val runId = PipelineRunId(UUID.randomUUID().toString)
      await(pipelineRunRepo.insertRun(runId, pid, Instant.now(), systemUser))
      await(pipelineRunRepo.listByPipeline(pid, systemUser)) should have size 1
      await(pipelineRunRepo.listByPipeline(pid, otherUser))  shouldBe empty
    }

    "insertRun is a silent no-op for a non-owner (CS2)" in {
      val pid   = seedPipeline()
      val runId = PipelineRunId(UUID.randomUUID().toString)
      await(pipelineRunRepo.insertRun(runId, pid, Instant.now(), otherUser))
      await(pipelineRunRepo.listByPipeline(pid, systemUser)) shouldBe empty
    }

    "insertDryRun is a silent no-op for a non-owner (CS2)" in {
      val pid   = seedPipeline()
      val runId = PipelineRunId(UUID.randomUUID().toString)
      await(pipelineRunRepo.insertDryRun(runId, pid, Instant.now(), rowCount = 5, otherUser, truncatedReadsJson = PipelineRunService.EmptyTruncationJson))
      await(pipelineRunRepo.listByPipeline(pid, systemUser)) shouldBe empty
    }

    "updateRunTerminal is a silent no-op for a non-owner (CS2)" in {
      val pid   = seedPipeline()
      val runId = PipelineRunId(UUID.randomUUID().toString)
      await(pipelineRunRepo.insertRun(runId, pid, Instant.now(), systemUser))
      await(pipelineRunRepo.updateRunTerminal(
        runId, "succeeded", Instant.now(), rowCount = Some(42), errorLog = None, otherUser, truncatedReadsJson = Some(PipelineRunService.EmptyTruncationJson)
      ))
      // Owner's view still shows queued — the cross-user write was rejected.
      val runs = await(pipelineRunRepo.listByPipeline(pid, systemUser))
      runs.head.status shouldBe "queued"
    }

    "deleteOldRuns is a silent no-op for a non-owner (CS2)" in {
      val pid = seedPipeline()
      // HEL-1541 D8: finished runs OLDER than the 24 h window. With in-flight rows (or rows inside the window) nothing was
      // deletable whoever called, so the assertion below would be vacuous; the owner-call control proves they ARE deletable.
      val base = Instant.now().minusSeconds(48L * 3600L)
      for (i <- 1 to 12) insertTerminalRun(pid, base.plusSeconds(i.toLong))
      await(pipelineRunRepo.deleteOldRuns(pid, otherUser, keepN = 5))
      // All 12 still present — the cross-user deletion was rejected.
      await(pipelineRunRepo.listByPipeline(pid, systemUser)) should have size 12
      await(pipelineRunRepo.deleteOldRuns(pid, systemUser, keepN = 5))
      await(pipelineRunRepo.listByPipeline(pid, systemUser)) should have size 5
    }

    "deleteOldRuns does not affect dry-run records" in {
      val pid  = seedPipeline()
      val base = Instant.now().minusSeconds(48L * 3600L)
      // Insert 12 normal runs (finished: HEL-1541 D8, an in-flight run is never pruned) and 5 dry-run rows
      for (i <- 1 to 12) insertTerminalRun(pid, base.plusSeconds(i.toLong))
      for (i <- 1 to 5) {
        val runId = PipelineRunId(UUID.randomUUID().toString)
        await(pipelineRunRepo.insertDryRun(runId, pid, base.plusSeconds((100 + i).toLong), rowCount = i, systemUser, truncatedReadsJson = PipelineRunService.EmptyTruncationJson))
      }

      await(pipelineRunRepo.deleteOldRuns(pid, systemUser, keepN = 10))

      val after = await(pipelineRunRepo.listByPipeline(pid, systemUser))
      // 10 normal + 5 dry-run = 15 total
      after should have size 15
      after.count(_.status == "dry_run") shouldBe 5
      after.count(_.status != "dry_run") shouldBe 10
    }


    def sampleResults(): Vector[AssertionResult] = Vector(
      AssertionResult("step-1", "notNull", Some("email"), "error", passed = true, observed = Some("0 nulls"), message = None),
      AssertionResult("step-1", "rowCountMin", None, "warn", passed = false, observed = Some("3 rows"), message = Some("below minimum"))
    )

    "insertAssertions persists one row per AssertionResult, linked to the run" in {
      val pid   = seedPipeline()
      val runId = PipelineRunId(UUID.randomUUID().toString)
      await(pipelineRunRepo.insertRun(runId, pid, Instant.now(), systemUser))

      await(pipelineRunRepo.insertAssertions(runId, sampleResults()))

      val rows = await(pipelineRunRepo.listAssertionsByRunInternal(runId))
      rows should have size 2
      rows.map(_.kind) should contain allOf ("notNull", "rowCountMin")
      val notNullRow = rows.find(_.kind == "notNull").get
      notNullRow.runId    shouldBe runId.value
      notNullRow.stepId   shouldBe "step-1"
      notNullRow.field    shouldBe Some("email")
      notNullRow.severity shouldBe "error"
      notNullRow.passed   shouldBe true
      notNullRow.observed shouldBe Some("0 nulls")
      notNullRow.message  shouldBe None
      val rowCountRow = rows.find(_.kind == "rowCountMin").get
      rowCountRow.field   shouldBe None
      rowCountRow.passed  shouldBe false
      rowCountRow.message shouldBe Some("below minimum")
    }

    "insertAssertions is a no-op for an empty results sequence" in {
      val pid   = seedPipeline()
      val runId = PipelineRunId(UUID.randomUUID().toString)
      await(pipelineRunRepo.insertRun(runId, pid, Instant.now(), systemUser))

      await(pipelineRunRepo.insertAssertions(runId, Vector.empty))

      await(pipelineRunRepo.listAssertionsByRunInternal(runId)) shouldBe empty
    }

    "listAssertionsByRun (owner-scoped) returns the persisted results for the owning user" in {
      val pid   = seedPipeline()
      val runId = PipelineRunId(UUID.randomUUID().toString)
      await(pipelineRunRepo.insertRun(runId, pid, Instant.now(), systemUser))
      await(pipelineRunRepo.insertAssertions(runId, sampleResults()))

      val rows = await(pipelineRunRepo.listAssertionsByRun(runId, systemUser))
      rows should have size 2
    }

    "listAssertionsByRun (owner-scoped) returns empty for a non-owner (CS2 parity)" in {
      val pid   = seedPipeline()
      val runId = PipelineRunId(UUID.randomUUID().toString)
      await(pipelineRunRepo.insertRun(runId, pid, Instant.now(), systemUser))
      await(pipelineRunRepo.insertAssertions(runId, sampleResults()))

      await(pipelineRunRepo.listAssertionsByRun(runId, otherUser)) shouldBe empty
      // Owner's view is unaffected by the non-owner's read attempt.
      await(pipelineRunRepo.listAssertionsByRun(runId, systemUser)) should have size 2
    }

    "listAssertionsByRunInternal (system-context) returns results regardless of caller identity" in {
      val pid   = seedPipeline()
      val runId = PipelineRunId(UUID.randomUUID().toString)
      await(pipelineRunRepo.insertRun(runId, pid, Instant.now(), systemUser))
      await(pipelineRunRepo.insertAssertions(runId, sampleResults()))

      await(pipelineRunRepo.listAssertionsByRunInternal(runId)) should have size 2
    }

    "listAssertionsByRunInternal returns empty for a run with no assertion results" in {
      val pid   = seedPipeline()
      val runId = PipelineRunId(UUID.randomUUID().toString)
      await(pipelineRunRepo.insertRun(runId, pid, Instant.now(), systemUser))

      await(pipelineRunRepo.listAssertionsByRunInternal(runId)) shouldBe empty
    }

    // HEL-904 task 2.10: the `findLatestRunIdByOutputDataTypeIdInternal`
    // describe-block (4 tests) is deleted outright, not adapted -- the
    // method itself was removed (dead: zero production callers survived
    // task 4.1's DataType-service deletion, and its backing
    // `pipelines.output_data_type_id` column is dropped by this same task).

    // HEL-873: `truncated_reads` three-state persistence.
    "insertRunInternal leaves truncated_reads NULL (queued, not-recorded-by-construction)" in {
      val pid   = seedPipeline()
      val runId = PipelineRunId(UUID.randomUUID().toString)
      await(pipelineRunRepo.insertRunInternal(runId, pid, Instant.now()))

      val runs = await(pipelineRunRepo.listByPipelineInternal(pid))
      runs.head.truncatedReads shouldBe None
    }

    "updateRunTerminalInternal persists a non-empty truncated_reads array" in {
      val pid   = seedPipeline()
      val runId = PipelineRunId(UUID.randomUUID().toString)
      await(pipelineRunRepo.insertRunInternal(runId, pid, Instant.now()))
      val payload = """[{"dataSourceName":"ds","rowsRead":1000,"availableRowCount":3303}]"""
      await(pipelineRunRepo.updateRunTerminalInternal(
        runId, "succeeded", Instant.now(), rowCount = Some(1000), errorLog = None, truncatedReadsJson = Some(payload)
      ))

      val runs = await(pipelineRunRepo.listByPipelineInternal(pid))
      // Compared as parsed JSON, not raw string equality -- Postgres's JSONB storage does not
      // preserve key order or whitespace.
      runs.head.truncatedReads.map(_.parseJson) shouldBe Some(payload.parseJson)
      // Red-arm check (systematic-debugging.md): a run that actually persisted the
      // recorded-and-complete literal must NOT read back as this non-empty payload -- confirms
      // the assertion above can fail.
      runs.head.truncatedReads.map(_.parseJson) should not be Some(PipelineRunService.EmptyTruncationJson.parseJson)
    }

    "updateRunTerminalInternal persists the recorded-and-complete literal (not NULL) for a complete run" in {
      val pid   = seedPipeline()
      val runId = PipelineRunId(UUID.randomUUID().toString)
      await(pipelineRunRepo.insertRunInternal(runId, pid, Instant.now()))
      await(pipelineRunRepo.updateRunTerminalInternal(
        runId, "succeeded", Instant.now(), rowCount = Some(5), errorLog = None, truncatedReadsJson = Some(PipelineRunService.EmptyTruncationJson)
      ))

      val runs = await(pipelineRunRepo.listByPipelineInternal(pid))
      // Compared as parsed JSON (Postgres JSONB does not preserve key order/whitespace) --
      // `EmptyTruncationJson` is the OBJECT encoding, `{"primaryAvailableRowCount":null,
      // "reads":[]}`, not a bare `"[]"` (evaluation-2.md item 2: a bare array is NOT this
      // column's recorded-and-complete shape and would decode to not-recorded on read).
      runs.head.truncatedReads.map(_.parseJson) shouldBe Some(PipelineRunService.EmptyTruncationJson.parseJson)
      runs.head.truncatedReads should not be None
    }

    "updateRunTerminalInternal persists the recorded-and-complete literal (not NULL) for a failed run" in {
      val pid   = seedPipeline()
      val runId = PipelineRunId(UUID.randomUUID().toString)
      await(pipelineRunRepo.insertRunInternal(runId, pid, Instant.now()))
      await(pipelineRunRepo.updateRunTerminalInternal(
        runId, "failed", Instant.now(), rowCount = None, errorLog = Some("boom"), truncatedReadsJson = Some(PipelineRunService.EmptyTruncationJson)
      ))

      val runs = await(pipelineRunRepo.listByPipelineInternal(pid))
      runs.head.status          shouldBe "failed"
      runs.head.rowCount        shouldBe None
      runs.head.truncatedReads.map(_.parseJson)  shouldBe Some(PipelineRunService.EmptyTruncationJson.parseJson)
    }

    "insertDryRunInternal over a truncated source persists a recorded, non-empty signal" in {
      val pid     = seedPipeline()
      val runId   = PipelineRunId(UUID.randomUUID().toString)
      val payload = """[{"dataSourceName":"ds","rowsRead":1000,"availableRowCount":3303}]"""
      await(pipelineRunRepo.insertDryRunInternal(runId, pid, Instant.now(), rowCount = 1000, truncatedReadsJson = payload))

      val runs = await(pipelineRunRepo.listByPipelineInternal(pid))
      runs.head.status         shouldBe "dry_run"
      runs.head.truncatedReads.map(_.parseJson) shouldBe Some(payload.parseJson)
    }

    "a row with a NULL truncated_reads column (pre-existing shape) reads back as not-recorded" in {
      import PostgresProfile.api._
      val pid   = seedPipeline()
      val runId = UUID.randomUUID().toString
      // Inserted directly, bypassing every repository method -- exercises the REAL historical
      // shape a pre-HEL-873 row has, not a repository-mediated approximation of it.
      await(db.run(sqlu"""
        INSERT INTO pipeline_runs (id, pipeline_id, status, started_at, completed_at, row_count, trigger_source)
        VALUES ($runId, ${pid.value}, 'succeeded', now(), now(), 500, 'manual')
      """))

      val runs = await(pipelineRunRepo.listByPipelineInternal(pid))
      runs.head.truncatedReads shouldBe None
    }
  }
}
