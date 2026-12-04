package com.helio.services.pipelines

import com.helio.api.routes.pipelines.RunStatusEvent
import com.helio.domain.model._
import com.helio.domain.steps.{AssertConfig, AssertRule, UpsertMode, UpsertSourceConfig, UpsertTarget}
import com.helio.services.ServiceError
import com.helio.infrastructure.persistence.pipelines._
import com.helio.testkit.TempDirectorySupport
import com.helio.testsupport.DatasetRowsTestSupport
import org.scalatest.{BeforeAndAfterAll, BeforeAndAfterEach}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile
import spray.json._
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.Future
import scala.jdk.CollectionConverters._
import scala.util.{Failure, Success}

/** HEL-1366: a run's terminal SSE event (`succeeded` / `failed` / `dry_run`) must be published
 *  only AFTER the run's durable terminal state is committed.
 *
 *  Deterministic, lock-holding proof (design.md D4) -- never timing-based. Each case holds a
 *  database lock, on its own dedicated JDBC connection outside the service's Hikari pool, that
 *  blocks exactly the write the terminal event must wait for. While the lock is held it asserts
 *  (1) no terminal event reached a registry subscriber, (2) the durable state is still
 *  pre-terminal, (3) the lock is really blocking a service backend (`pg_blocking_pids`, so the
 *  case cannot pass vacuously), and (4) after release the event arrives with the durable state
 *  readable and exactly one terminal event was published. */
class PipelineRunServiceTerminalOrderingSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll with BeforeAndAfterEach with TempDirectorySupport with PipelineRunServiceTerminalOrderingHarnessSupport {

  // ── Cases ────────────────────────────────────────────────────────────────

  "PipelineRunService terminal event ordering (HEL-1366)" should {

    "publish `succeeded` only after the run status AND the materialized snapshots are durable (staged release)" in {
      val fx = seed(withRootOutput = true)
      val h  = harness(fx.pid)
      observerPid // force the observer's connection open before any lock
      // Table lock first, before submit: nothing on the run path before the publish writes node_snapshots.
      val tableLock = hold("node_snapshots table", "LOCK TABLE node_snapshots IN EXCLUSIVE MODE")
      val (rowLock, submitted) = startAndLockRunRow(h, fx)
      val testPids = Set(observerPid, tableLock.pid, rowLock.pid)

      h.gate.success(())
      // HEL-1518: a node's snapshot transaction now starts by locking the run row (FOR SHARE), so while the row lock is
      // held it waits there, one step before the node_snapshots table lock; the table lock blocks it only once the row
      // lock is released (stage 2).
      awaitBlockedBy(rowLock, testPids)
      assertNoTerminalWhileBlocked(h.sub, "pipeline_runs row and node_snapshots locked")
      withClue("run status while both locks are held: ")(runStatus(fx.pid).foreach(s => isTerminalStatus(s) shouldBe false))
      snapshotCount(fx.pid) shouldBe 0

      // Stage 2: release ONLY the row lock; the snapshot replace now reaches the node_snapshots lock and is still blocked.
      rowLock.release()
      val testPids2 = Set(observerPid, tableLock.pid)
      awaitBlockedBy(tableLock, testPids2)
      assertNoTerminalWhileBlocked(h.sub, "node_snapshots still locked after the run-status lock was released")
      snapshotCount(fx.pid) shouldBe 0

      tableLock.release()
      val ev = h.sub.awaitTerminal()
      ev.status shouldBe "succeeded"
      ev.rowCount shouldBe Some(2)
      // Durable at the moment the event is observed.
      runStatus(fx.pid) shouldBe Some("succeeded")
      snapshotCount(fx.pid) shouldBe 2
      await(submitted) shouldBe a[Right[_, _]]
      h.sub.terminals should have size 1
      assertExactlyOneTerminalPublished(h, "succeeded")
    }

    "publish `failed` (execution exception) only after the run's failed status is durable" in {
      val fx = seed()
      val h  = harness(fx.pid, failWith = Some(new RuntimeException("boom")))
      observerPid
      val (rowLock, submitted) = startAndLockRunRow(h, fx)
      finishFailedCase(h, fx, rowLock, submitted, Some("Pipeline execution failed"))
    }

    "publish `failed` (assertion-blocked) only after the run's failed status is durable" in {
      val blocking = AssertRule("rowCountMax", None, JsObject("count" -> JsNumber(1)), "error")
      val fx = seed(extraSteps = f => await(stepRepo.insertInternal(f.pid, "assert", AssertConfig(Vector(blocking)), enabled = true, None, explicitRootId = None)))
      val h  = harness(fx.pid)
      observerPid
      val (rowLock, submitted) = startAndLockRunRow(h, fx)
      finishFailedCase(h, fx, rowLock, submitted, None)
    }

    "publish `failed` (write-back failure) only after the run's failed status is durable" in {
      import PostgresProfile.api._
      val targetId = UUID.randomUUID().toString
      val fx = seed(extraSteps = f => {
        // Target declares no columns, so the source's `name` column is undeclared: the write-back fails.
        await(db.run(DBIO.seq(
          sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
                 VALUES ($targetId, 'ds-target', 'dataset', '{}', ${f.owner.id.value}::uuid, now(), now())""",
          DatasetRowsTestSupport.seedActionsFromRaw(targetId, """{"columns":[],"rows":[]}""")
        )))
        await(stepRepo.insertInternal(f.pid, "upsertsource", UpsertSourceConfig(UpsertTarget.ExistingSource(targetId), UpsertMode.Append),
          enabled = true, None, explicitRootId = None, actingUserId = f.owner.id.value))
      })
      val h = harness(fx.pid)
      observerPid
      val (rowLock, submitted) = startAndLockRunRow(h, fx)
      finishFailedCase(h, fx, rowLock, submitted, Some("upsertsource"))
    }

    "publish `dry_run` only after the dry run's record is durable" in {
      val fx = seed()
      val h  = harness(fx.pid)
      observerPid
      // A dry run inserts its (already terminal) pipeline_runs row only at the end; the FK check
      // takes KEY SHARE on the parent pipelines row, which FOR UPDATE (not FOR NO KEY UPDATE) blocks.
      val parentLock = hold("pipelines row", s"SELECT 1 FROM pipelines WHERE id = '${fx.pid.value}' FOR UPDATE")
      val testPids   = Set(observerPid, parentLock.pid)
      val submitted  = h.service.submit(fx.pid, isDry = true, fx.owner)
      await(h.entered.future)
      h.gate.success(())
      awaitBlockedBy(parentLock, testPids)
      assertNoTerminalWhileBlocked(h.sub, "pipelines row locked")
      withClue("no pipeline_runs row exists for a dry run until insertDryRun: ")(runCount(fx.pid) shouldBe 0)
      parentLock.release()
      val ev = h.sub.awaitTerminal()
      ev.status shouldBe "dry_run"
      // Durable at the moment the event is observed.
      scalar(s"SELECT status FROM pipeline_runs WHERE id = '${ev.runId.get}'") shouldBe Some("dry_run")
      await(submitted) shouldBe a[Right[_, _]]
      h.sub.terminals should have size 1
      assertExactlyOneTerminalPublished(h, "dry_run")
    }

    // The terminal write chain FAILS: a test-only trigger makes the terminal UPDATE of this
    // pipeline's runs raise. The event must still be published exactly once (subscribers are never
    // left waiting) and submit must complete.
    "publish exactly one `failed` event and complete submit even when the terminal write fails (execution exception)" in {
      val fx = seed()
      val h  = harness(fx.pid, failWith = Some(new RuntimeException("boom")))
      withFailingTerminalUpdate(fx.pid) {
        val submitted = h.service.submit(fx.pid, isDry = false, fx.owner)
        await(h.entered.future)
        h.gate.success(())
        val ev = h.sub.awaitTerminal()
        ev.status shouldBe "failed"
        awaitCompleted(submitted)
        assertExactlyOneTerminalPublished(h, "failed")
        withClue("the terminal write really failed (run left non-terminal): ")(runStatus(fx.pid).foreach(s => isTerminalStatus(s) shouldBe false))
      }
    }

    "publish exactly one `succeeded` event and complete submit even when the terminal write fails" in {
      val fx = seed(withRootOutput = true)
      val h  = harness(fx.pid)
      withFailingTerminalUpdate(fx.pid) {
        val submitted = h.service.submit(fx.pid, isDry = false, fx.owner)
        await(h.entered.future)
        h.gate.success(())
        val ev = h.sub.awaitTerminal()
        ev.status shouldBe "succeeded"
        awaitCompleted(submitted)
        assertExactlyOneTerminalPublished(h, "succeeded")
        withClue("the terminal write really failed (run left non-terminal): ")(runStatus(fx.pid).foreach(s => isTerminalStatus(s) shouldBe false))
      }
    }
  }

  // HEL-1370: a submit rejected by the HEL-505 guard must never leave a subscriber holding a
  // `queued` event that no terminal event will ever follow.
  "PipelineRunService guard-rejected submits and write-back exceptions (HEL-1370)" should {

    "publish no event at all for a submit rejected by the rate limit (limit 0), and leave the subscriber open" in {
      val fx = seed()
      val h  = harness(fx.pid, guard = guardFixture(GenerousGuard.copy(rateLimitPerWindow = 0)))
      // limit 0 => always capped, before any DB work; no priming run (its terminal event would remove the subscriber).
      val result = await(h.service.submit(fx.pid, isDry = false, fx.owner))
      result shouldBe a[Left[_, _]]
      result.left.toOption.get shouldBe a[ServiceError.TooManyRequests]
      Thread.sleep(500)
      withClue("a rejected submit must not publish `queued` (nor anything): ") { h.sub.snapshot shouldBe empty }
      // Non-vacuity: the subscriber is still registered and open -- a later event on the pipeline reaches it
      // (published directly: a limit of 0 admits no submit).
      h.registry.publish(fx.pid.value, RunStatusEvent("running", runId = Some("probe")))
      val deadline = System.nanoTime() + 5.seconds.toNanos
      while (h.sub.snapshot.isEmpty && System.nanoTime() < deadline) Thread.sleep(25)
      h.sub.snapshot.map(_.runId) shouldBe Vector(Some("probe"))
    }

    "publish no event for a submit rejected by the concurrency cap; the in-flight run's own terminal still arrives" in {
      val fx = seed()
      val h  = harness(fx.pid, guard = guardFixture(GenerousGuard.copy(maxConcurrent = 1)))
      val runA = h.service.submit(fx.pid, isDry = false, fx.owner)
      await(h.entered.future) // run A admitted (row inserted as queued) and held at the gate
      val runB = await(h.service.submit(fx.pid, isDry = false, fx.owner))
      runB shouldBe a[Left[_, _]]
      runB.left.toOption.get shouldBe a[ServiceError.TooManyRequests]
      Thread.sleep(500)
      val aEvents = h.sub.snapshot
      val aRunIds = aEvents.flatMap(_.runId).toSet
      withClue(s"events seen by the subscriber: $aEvents: ") {
        aRunIds should have size 1
        aEvents.count(_.status == "queued") shouldBe 1
        aEvents.map(_.status) should not contain "failed"
      }
      h.gate.success(())
      val ev = h.sub.awaitTerminal()
      ev.status shouldBe "succeeded"
      ev.runId.toSet shouldBe aRunIds
      await(runA) shouldBe a[Right[_, _]]
    }

    "publish exactly one `failed` event after the failed status is durable when the write-back Future itself fails" in {
      import PostgresProfile.api._
      val targetId = UUID.randomUUID().toString
      val fx = seed(extraSteps = f => {
        // Target declares `name`, so the write-back maps cleanly and reaches the row INSERT (which the trigger refuses).
        await(db.run(DBIO.seq(
          sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
                 VALUES ($targetId, 'ds-target', 'dataset', '{}', ${f.owner.id.value}::uuid, now(), now())""",
          DatasetRowsTestSupport.seedActionsFromRaw(targetId, """{"columns":[{"name":"name","type":"string"}],"rows":[]}""")
        )))
        await(stepRepo.insertInternal(f.pid, "upsertsource", UpsertSourceConfig(UpsertTarget.ExistingSource(targetId), UpsertMode.Append),
          enabled = true, None, explicitRootId = None, actingUserId = f.owner.id.value))
      })
      val h = harness(fx.pid)
      observerPid
      withFailingDatasetRowInsert(targetId) {
        val (rowLock, submitted) = startAndLockRunRow(h, fx)
        val testPids = Set(observerPid, rowLock.pid)
        h.gate.success(())
        // Deterministic ordering proof (as finishFailedCase): the failed-status write is blocked on the row lock.
        awaitBlockedBy(rowLock, testPids)
        assertNoTerminalWhileBlocked(h.sub, "pipeline_runs row locked")
        withClue("run status while the terminal write is blocked: ") {
          runStatus(fx.pid).foreach(s => isTerminalStatus(s) shouldBe false)
        }
        rowLock.release()
        val ev = h.sub.awaitTerminal()
        ev.status shouldBe "failed"
        ev.errorLog.getOrElse("") should include("upsertsource")
        // The generic message must not leak the raw SQL exception (HEL-311).
        ev.errorLog.getOrElse("") should not include "hel1370 test"
        // Durable at the moment the event is observed.
        runStatus(fx.pid) shouldBe Some("failed")
        scalar(s"SELECT last_run_status FROM pipelines WHERE id = '${fx.pid.value}'") shouldBe Some("failed")
        awaitCompleted(submitted)
        // HTTP-visible outcome unchanged: the submit Future still fails with the original exception.
        submitted.value.get match {
          case Failure(_) => succeed
          case Success(r) => fail(s"submit should still fail with the write-back exception, got $r")
        }
        assertExactlyOneTerminalPublished(h, "failed")
      }
    }
  }
}
