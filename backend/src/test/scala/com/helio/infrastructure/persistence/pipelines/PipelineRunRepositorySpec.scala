package com.helio.infrastructure.persistence.pipelines

import com.helio.infrastructure.persistence.pipelines.PipelineRunRepository
import com.helio.services.pipelines.PipelineRunService
import com.helio.domain.model.PipelineRunId
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile
import spray.json._

import java.time.Instant
import java.util.UUID

class PipelineRunRepositorySpec extends AnyWordSpec with Matchers with PipelineRunRepositorySupport {

  "PipelineRunRepository" should {

    "insertRun creates a run with queued status" in {
      val pid    = seedPipeline()
      val runId  = PipelineRunId(UUID.randomUUID().toString)
      val now    = Instant.now()
      await(pipelineRunRepo.insertRun(runId, pid, now, systemUser))

      val runs = await(pipelineRunRepo.listByPipeline(pid, systemUser))
      runs should have size 1
      runs.head.id        shouldBe runId.value
      runs.head.pipelineId shouldBe pid.value
      runs.head.status     shouldBe "queued"
      runs.head.completedAt shouldBe None
      runs.head.rowCount    shouldBe None
      runs.head.errorLog    shouldBe None
      runs.head.triggerSource shouldBe "manual"
    }


    "insertRun persists the passed triggerSource (scheduled)" in {
      val pid   = seedPipeline()
      val runId = PipelineRunId(UUID.randomUUID().toString)
      await(pipelineRunRepo.insertRun(runId, pid, Instant.now(), systemUser, triggerSource = "scheduled"))

      val runs = await(pipelineRunRepo.listByPipeline(pid, systemUser))
      runs.head.triggerSource shouldBe "scheduled"
    }

    "insertRunInternal persists the passed triggerSource (external)" in {
      val pid   = seedPipeline()
      val runId = PipelineRunId(UUID.randomUUID().toString)
      await(pipelineRunRepo.insertRunInternal(runId, pid, Instant.now(), triggerSource = "external"))

      val runs = await(pipelineRunRepo.listByPipelineInternal(pid))
      runs.head.triggerSource shouldBe "external"
    }

    "insertDryRun persists triggerSource manual" in {
      val pid   = seedPipeline()
      val runId = PipelineRunId(UUID.randomUUID().toString)
      await(pipelineRunRepo.insertDryRun(runId, pid, Instant.now(), rowCount = 1, systemUser, truncatedReadsJson = PipelineRunService.EmptyTruncationJson))

      val runs = await(pipelineRunRepo.listByPipeline(pid, systemUser))
      runs.head.triggerSource shouldBe "manual"
    }

    "insertDryRunInternal persists triggerSource manual" in {
      val pid   = seedPipeline()
      val runId = PipelineRunId(UUID.randomUUID().toString)
      await(pipelineRunRepo.insertDryRunInternal(runId, pid, Instant.now(), rowCount = 1, truncatedReadsJson = PipelineRunService.EmptyTruncationJson))

      val runs = await(pipelineRunRepo.listByPipelineInternal(pid))
      runs.head.triggerSource shouldBe "manual"
    }

    "updateRunTerminal sets succeeded status with rowCount" in {
      val pid   = seedPipeline()
      val runId = PipelineRunId(UUID.randomUUID().toString)
      val start = Instant.now()
      await(pipelineRunRepo.insertRun(runId, pid, start, systemUser))

      val end = Instant.now()
      await(pipelineRunRepo.updateRunTerminal(runId, "succeeded", end, rowCount = Some(42), errorLog = None, systemUser, truncatedReadsJson = Some(PipelineRunService.EmptyTruncationJson)))

      val runs = await(pipelineRunRepo.listByPipeline(pid, systemUser))
      runs.head.status      shouldBe "succeeded"
      runs.head.completedAt shouldBe defined
      runs.head.rowCount    shouldBe Some(42)
      runs.head.errorLog    shouldBe None
    }

    "updateRunTerminal sets failed status with errorLog" in {
      val pid   = seedPipeline()
      val runId = PipelineRunId(UUID.randomUUID().toString)
      val start = Instant.now()
      await(pipelineRunRepo.insertRun(runId, pid, start, systemUser))

      val end = Instant.now()
      await(pipelineRunRepo.updateRunTerminal(runId, "failed", end, rowCount = None, errorLog = Some("boom"), systemUser, truncatedReadsJson = Some(PipelineRunService.EmptyTruncationJson)))

      val runs = await(pipelineRunRepo.listByPipeline(pid, systemUser))
      runs.head.status   shouldBe "failed"
      runs.head.errorLog shouldBe Some("boom")
      runs.head.rowCount shouldBe None
    }

    "deleteOldRuns retains only the N most recent runs" in {
      val pid = seedPipeline()
      // HEL-1578: runs started inside the last 24h are kept regardless of N, so this
      // keep-N scenario seeds runs older than the window.
      // HEL-1541 D8: seeded as finished runs (an in-flight run is never pruned), the ranking is what this test is about.
      val base = Instant.now().minusSeconds(48L * 3600L)
      for (i <- 1 to 12) insertTerminalRun(pid, base.plusSeconds(i.toLong))

      val before = await(pipelineRunRepo.listByPipeline(pid, systemUser))
      before should have size 12

      await(pipelineRunRepo.deleteOldRuns(pid, systemUser, keepN = 10))

      val after = await(pipelineRunRepo.listByPipeline(pid, systemUser))
      after should have size 10
      // The most recent 10 should be kept (highest startedAt); after is ordered DESC
      // The first element should have the latest startedAt (base + 12s)
      // Compare epoch seconds to avoid nanosecond precision mismatch with DB
      after.head.startedAt.getEpochSecond shouldBe base.plusSeconds(12).getEpochSecond
    }

    "HEL-1578: a busy pipeline keeps a day of runs (40 runs over 20h, all kept)" in {
      val pid  = seedPipeline()
      val now  = Instant.now()
      // 40 runs spread over the last 20 hours (every 30 minutes).
      (0 until 40).foreach { i =>
        val runId = PipelineRunId(UUID.randomUUID().toString)
        await(pipelineRunRepo.insertRun(runId, pid, now.minusSeconds(i.toLong * 1800L), systemUser))
      }
      await(pipelineRunRepo.deleteOldRuns(pid, systemUser, keepN = 10))
      await(pipelineRunRepo.listByPipeline(pid, systemUser)) should have size 40
    }

    "HEL-1578: 15 runs all older than 24h are pruned to the newest 10" in {
      val pid  = seedPipeline()
      val base = Instant.now().minusSeconds(30L * 3600L)
      // HEL-1541 D8: finished runs, since an in-flight run is exempt from the prune.
      (1 to 15).foreach(i => insertTerminalRun(pid, base.plusSeconds(i.toLong)))
      await(pipelineRunRepo.deleteOldRuns(pid, systemUser, keepN = 10))
      val after = await(pipelineRunRepo.listByPipeline(pid, systemUser))
      after should have size 10
      after.head.startedAt.getEpochSecond shouldBe base.plusSeconds(15).getEpochSecond
    }

    "HEL-1578: the cap bounds a very busy pipeline (350 runs inside 24h keep the newest 300)" in {
      val pid = seedPipeline()
      val now = Instant.now()
      // HEL-1541 D8: finished runs, since an in-flight run is exempt from the prune (ranking is still what is tested).
      (0 until 350).foreach(i => insertTerminalRun(pid, now.minusSeconds(i.toLong * 60L)))
      await(pipelineRunRepo.deleteOldRuns(pid, systemUser, keepN = 10))
      val after = await(pipelineRunRepo.listByPipeline(pid, systemUser))
      after should have size 300
      after.head.startedAt.getEpochSecond shouldBe now.getEpochSecond
      after.last.startedAt.getEpochSecond shouldBe now.minusSeconds(299L * 60L).getEpochSecond
    }

    "HEL-1541: deleteOldRuns never deletes an in-flight (completed_at NULL) run, outside the newest 10 and the 24 h window, while finished ones are" in {
      val pid  = seedPipeline()
      val base = Instant.now().minusSeconds(48L * 3600L)
      val open = PipelineRunId(UUID.randomUUID().toString)
      await(pipelineRunRepo.insertRun(open, pid, base, systemUser)) // the OLDEST run, still queued
      val finished = (1 to 14).map(i => insertTerminalRun(pid, base.plusSeconds(i.toLong)))
      await(pipelineRunRepo.deleteOldRuns(pid, systemUser, keepN = 10))
      val ids = await(pipelineRunRepo.listByPipeline(pid, systemUser)).map(_.id).toSet
      ids should contain(open.value)
      ids.intersect(finished.map(_.value).toSet) shouldBe finished.drop(4).map(_.value).toSet // the 4 oldest finished runs are gone
    }

    "HEL-1541: deleteOldRuns keeps an in-flight run ranked beyond the 300 cap" in {
      import PostgresProfile.api._
      val pid  = seedPipeline()
      val open = UUID.randomUUID().toString
      await(db.run(DBIO.seq(
        sqlu"""INSERT INTO pipeline_runs (id, pipeline_id, status, started_at, completed_at, trigger_source)
               VALUES ($open, ${pid.value}, 'queued', now() - interval '23 hours', NULL, 'manual')""",
        sqlu"""INSERT INTO pipeline_runs (id, pipeline_id, status, started_at, completed_at, trigger_source)
               SELECT gen_random_uuid()::text, ${pid.value}, 'succeeded', now() - g * interval '1 second', now() - g * interval '1 second', 'manual'
               FROM generate_series(1, 310) g"""
      )))
      await(pipelineRunRepo.deleteOldRuns(pid, systemUser, keepN = 10))
      val after = await(pipelineRunRepo.listByPipeline(pid, systemUser))
      after.map(_.id) should contain(open)
      after should have size 301 // the 300 newest finished runs plus the in-flight one, which ranks 311th (beyond the cap) but is exempt
    }

    "listByPipeline returns runs ordered by startedAt DESC" in {
      val pid = seedPipeline()
      val base = Instant.now()
      val ids = (1 to 3).map { i =>
        val runId = PipelineRunId(UUID.randomUUID().toString)
        await(pipelineRunRepo.insertRun(runId, pid, base.plusSeconds(i.toLong), systemUser))
        runId.value
      }

      val runs = await(pipelineRunRepo.listByPipeline(pid, systemUser))
      runs should have size 3
      runs.head.startedAt.isAfter(runs(1).startedAt) shouldBe true
      runs(1).startedAt.isAfter(runs(2).startedAt)   shouldBe true
      // Corresponds to ids(2), ids(1), ids(0)
      runs.map(_.id) shouldBe Seq(ids(2), ids(1), ids(0))
    }

    "listByPipeline returns empty for a pipeline with no runs" in {
      val pid  = seedPipeline()
      val runs = await(pipelineRunRepo.listByPipeline(pid, systemUser))
      runs shouldBe empty
    }

    "insertDryRun inserts a row with status dry_run and non-null completedAt" in {
      val pid    = seedPipeline()
      val runId  = PipelineRunId(UUID.randomUUID().toString)
      val now    = Instant.now()
      await(pipelineRunRepo.insertDryRun(runId, pid, now, rowCount = 3, systemUser, truncatedReadsJson = PipelineRunService.EmptyTruncationJson))

      val runs = await(pipelineRunRepo.listByPipeline(pid, systemUser))
      runs should have size 1
      runs.head.id          shouldBe runId.value
      runs.head.pipelineId  shouldBe pid.value
      runs.head.status      shouldBe "dry_run"
      runs.head.completedAt shouldBe defined
      runs.head.rowCount    shouldBe Some(3)
      runs.head.errorLog    shouldBe None
    }

    "deleteOldDryRuns retains only the N most recent dry-run rows" in {
      val pid  = seedPipeline()
      val base = Instant.now()
      for (i <- 1 to 12) {
        val runId = PipelineRunId(UUID.randomUUID().toString)
        await(pipelineRunRepo.insertDryRun(runId, pid, base.plusSeconds(i.toLong), rowCount = i, systemUser, truncatedReadsJson = PipelineRunService.EmptyTruncationJson))
      }

      val before = await(pipelineRunRepo.listByPipeline(pid, systemUser))
      before should have size 12
      before.map(_.status).distinct shouldBe Seq("dry_run")

      await(pipelineRunRepo.deleteOldDryRuns(pid, systemUser, keepN = 10))

      val after = await(pipelineRunRepo.listByPipeline(pid, systemUser))
      after should have size 10
      // Most recent 10 are kept; the first (DESC) should be base + 12s
      after.head.startedAt.getEpochSecond shouldBe base.plusSeconds(12).getEpochSecond
      after.map(_.status).distinct shouldBe Seq("dry_run")
    }

    "deleteOldDryRuns does not affect normal run records" in {
      val pid  = seedPipeline()
      val base = Instant.now()
      // Insert 5 normal runs and 12 dry-run rows
      for (i <- 1 to 5) {
        val runId = PipelineRunId(UUID.randomUUID().toString)
        await(pipelineRunRepo.insertRun(runId, pid, base.plusSeconds(i.toLong), systemUser))
      }
      for (i <- 1 to 12) {
        val runId = PipelineRunId(UUID.randomUUID().toString)
        await(pipelineRunRepo.insertDryRun(runId, pid, base.plusSeconds((100 + i).toLong), rowCount = i, systemUser, truncatedReadsJson = PipelineRunService.EmptyTruncationJson))
      }

      await(pipelineRunRepo.deleteOldDryRuns(pid, systemUser, keepN = 10))

      val after = await(pipelineRunRepo.listByPipeline(pid, systemUser))
      // 5 normal + 10 dry-run = 15 total
      after should have size 15
      after.count(_.status == "dry_run") shouldBe 10
      after.count(_.status != "dry_run") shouldBe 5
    }
  }
}
