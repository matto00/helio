package com.helio.services.pipelines

import com.helio.api.routes.pipelines.{PipelineRunNotifyBus, PipelineRunRegistry, RunStatusEvent}
import com.helio.domain.engine.{InProcessExecutionBackend, InProcessPipelineEngine, NodeKey, PipelineExecutionBackend, PipelineExecutionOutcome}
import com.helio.domain.model._
import com.helio.api.protocols.pipelines.RunResultResponse
import com.helio.services.ServiceError
import com.helio.infrastructure.persistence.pipelines._
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.spark.PipelineRunCache
import com.helio.testsupport.DatasetRowsTestSupport
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile
import spray.json._
import java.nio.file.Paths
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future, Promise}
import scala.jdk.CollectionConverters._

/** Shared fixtures and DB lifecycle of [[PipelineRunServiceTerminalOrderingSpec]] (HEL-1974: moved out of the spec's class body,
 *  verbatim apart from `private` -> `protected`). */
trait PipelineRunServiceTerminalOrderingHarnessSupport extends PipelineRunServiceTerminalOrderingLockSupport { this: AnyWordSpec with Matchers =>

  // ── Gating backend (delegates to the REAL in-process engine) ─────────────

  protected final class GatingBackend(
      delegate: PipelineExecutionBackend,
      entered: Promise[Unit],
      gate: Future[Unit],
      failWith: Option[Throwable]
  ) extends PipelineExecutionBackend {
    override def supportsWriteBack: Boolean = delegate.supportsWriteBack
    override def execute(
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
      entered.trySuccess(())
      gate.flatMap { _ =>
        failWith match {
          case Some(ex) => Future.failed(ex)
          case None     => delegate.execute(pipeline, roots, steps, dataSourceRepo, assertionSink, truncationSink, retain, onNodeProgress, writeBackSink, ownerUserId)
        }
      }
    }
  }

  /** Publish-level counter. The registry drops a subscriber on its first terminal event, so a
   *  second publish is invisible to `Subscriber`. A second, independent bus on the same Postgres
   *  receives EVERY NOTIFY the service's registry sends (no subscriber removal), so counting there
   *  can really fail on a double publish (HEL-1366 D2). */
  protected final class PublishCounter(pipelineId: String) {
    val terminals = new ConcurrentLinkedQueue[RunStatusEvent]()
    def snapshot: Vector[RunStatusEvent] = terminals.asScala.toVector
  }

  protected final case class Harness(
      service: PipelineRunService,
      registry: PipelineRunRegistry,
      sub: Subscriber,
      counter: PublishCounter,
      entered: Promise[Unit],
      gate: Promise[Unit]
  )

  protected val SettleWindowMs = 1500L

  /** Exactly one terminal event of `status` was PUBLISHED for the run: wait for the first, then a
   *  bounded window in which a duplicate would show up, then assert the count. */
  protected def assertExactlyOneTerminalPublished(h: Harness, status: String): Unit = {
    val deadline = System.nanoTime() + 15.seconds.toNanos
    while (h.counter.snapshot.isEmpty && System.nanoTime() < deadline) Thread.sleep(25)
    Thread.sleep(SettleWindowMs)
    withClue(s"published terminal events: ${h.counter.snapshot}: ") {
      h.counter.snapshot.map(_.status) shouldBe Seq(status)
    }
  }

  protected def harness(
      pipelineId: PipelineId,
      failWith: Option[Throwable] = None,
      guard: Option[(PipelineRunGuardRepository, PipelineRunGuardConfig)] = None
  ): Harness = {
    val url      = embeddedPostgres.getJdbcUrl("postgres", "postgres")
    val bus      = new PipelineRunNotifyBus(db, url, "postgres", "postgres")
    val witness  = new PipelineRunNotifyBus(db, url, "postgres", "postgres")
    openBuses.add(bus); openBuses.add(witness)
    val counter  = new PublishCounter(pipelineId.value)
    witness.onReceive((pid, e) => if (pid == pipelineId.value && RunStatusEvent.isTerminal(e.status)) counter.terminals.add(e))
    val registry = new PipelineRunRegistry(bus)
    val sub      = new Subscriber(registry, pipelineId.value)
    val entered  = Promise[Unit]()
    val gate     = Promise[Unit]()
    val fs       = new LocalFileSystem(Paths.get("/"))
    val real     = new InProcessExecutionBackend(new InProcessPipelineEngine(fs), stepRepo)
    val service = new PipelineRunService(
      pipelineRepo, stepRepo, dataSourceRepo, runRepo, new PipelineRunCache(), registry, fs,
      executionBackend = new GatingBackend(real, entered, gate.future, failWith),
      outputRepo = outputRepo, nodeSnapshotRepo = snapshotRepo,
      pipelineRunGuardRepo = guard.map(_._1).orNull,
      guardConfig = guard.map(_._2).getOrElse(PipelineRunGuardConfig.fromEnv())
    )
    Harness(service, registry, sub, counter, entered, gate)
  }

  // ── Fixtures ─────────────────────────────────────────────────────────────

  protected final case class Fx(owner: AuthenticatedUser, pid: PipelineId, sourceId: String)

  protected def seed(extraSteps: (Fx => Unit) = _ => (), withRootOutput: Boolean = false): Fx = {
    import PostgresProfile.api._
    val owner = AuthenticatedUser(UserId(UUID.randomUUID().toString))
    val dsId  = UUID.randomUUID().toString
    val pid   = UUID.randomUUID().toString
    val payload = """{"columns":[{"name":"name","type":"string"}],"rows":[["alice"],["bob"]]}"""
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO users (id, email, created_at) VALUES (${owner.id.value}::uuid, ${s"${owner.id.value}@test.local"}, now())""",
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
             VALUES ($dsId, 'ds', 'dataset', '{}', ${owner.id.value}::uuid, now(), now())""",
      DatasetRowsTestSupport.seedActionsFromRaw(dsId, payload),
      sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pid, 'pipe', ${owner.id.value}::uuid, now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pid, $pid, $dsId, 0)"""
    )))
    val fx = Fx(owner, PipelineId(pid), dsId)
    extraSteps(fx)
    // Bound to the root so `materializedWrites` is a real `node_snapshots` replace, not a no-op.
    if (withRootOutput)
      await(outputRepo.insertInternal(fx.pid, None, owner.id, "root-out", OutputKind.Table, explicitRootId = Some(PipelineRootId(pid)), actor = AuthenticatedUser(owner.id)))
    fx
  }

  protected def runStatus(pid: PipelineId): Option[String] =
    scalar(s"SELECT status FROM pipeline_runs WHERE pipeline_id = '${pid.value}' ORDER BY started_at DESC LIMIT 1")

  protected def runCount(pid: PipelineId): Int =
    scalar(s"SELECT count(*) FROM pipeline_runs WHERE pipeline_id = '${pid.value}'").get.toInt

  protected def snapshotCount(pid: PipelineId): Int =
    scalar(s"SELECT count(*) FROM node_snapshots WHERE pipeline_id = '${pid.value}'").get.toInt

  protected def isTerminalStatus(s: String) = Set("succeeded", "failed", "dry_run").contains(s)

  /** Shared body for the four real-run `failed`/`succeeded` shapes: submit against the gating
   *  backend, lock the run row once `execute` is entered, then open the gate. Returns the locks
   *  (row lock first) and the in-flight submit. */
  protected def startAndLockRunRow(h: Harness, fx: Fx): (Held, Future[Either[ServiceError, RunResultResponse]]) = {
    val submitted = h.service.submit(fx.pid, isDry = false, fx.owner)
    await(h.entered.future)
    // `execute` is entered, so the run row is already committed (preExec resolved before it).
    val rowLock = hold("pipeline_runs row", s"SELECT 1 FROM pipeline_runs WHERE pipeline_id = '${fx.pid.value}' FOR UPDATE")
    (rowLock, submitted)
  }

  protected def finishFailedCase(h: Harness, fx: Fx, rowLock: Held, submitted: Future[Either[ServiceError, RunResultResponse]], expectedErrorFragment: Option[String]): Unit = {
    val testPids = Set(observerPid, rowLock.pid)
    h.gate.success(())
    awaitBlockedBy(rowLock, testPids)
    assertNoTerminalWhileBlocked(h.sub, "pipeline_runs row locked")
    withClue("run status while the terminal write is blocked: ") {
      runStatus(fx.pid).foreach(s => isTerminalStatus(s) shouldBe false)
    }
    rowLock.release()
    val ev = h.sub.awaitTerminal()
    ev.status shouldBe "failed"
    expectedErrorFragment.foreach(f => ev.errorLog.getOrElse("") should include(f))
    // Durable at the moment the event is observed.
    runStatus(fx.pid) shouldBe Some("failed")
    scalar(s"SELECT last_run_status FROM pipelines WHERE id = '${fx.pid.value}'") shouldBe Some("failed")
    await(submitted)
    h.sub.terminals should have size 1
    assertExactlyOneTerminalPublished(h, "failed")
  }

  /** Test-only BEFORE UPDATE trigger on `pipeline_runs` that raises when a run of `pid` is moved to
   *  a terminal status; dropped afterwards. Autocommit on its own dedicated connection. */
  protected def withFailingTerminalUpdate(pid: PipelineId)(body: => Unit): Unit = {
    val ddl    = openConn(autoCommit = true)
    // Never wait forever behind a lock (DDL queues behind the service's blocked UPDATEs).
    ddl.createStatement().execute("SET lock_timeout = '5s'")
    val suffix = pid.value.replace("-", "")
    val trg    = s"hel1366_fail_terminal_$suffix"
    try {
      ddl.createStatement().execute(
        s"""CREATE OR REPLACE FUNCTION $trg() RETURNS trigger AS $$$$
           |BEGIN
           |  IF NEW.pipeline_id = '${pid.value}' AND NEW.status IN ('succeeded','failed') THEN
           |    RAISE EXCEPTION 'hel1366 test: terminal write refused';
           |  END IF;
           |  RETURN NEW;
           |END $$$$ LANGUAGE plpgsql""".stripMargin)
      ddl.createStatement().execute(s"CREATE TRIGGER $trg BEFORE UPDATE ON pipeline_runs FOR EACH ROW EXECUTE FUNCTION $trg()")
      body
    }
    finally {
      try ddl.createStatement().execute(s"DROP TRIGGER IF EXISTS $trg ON pipeline_runs")
      finally ddl.createStatement().execute(s"DROP FUNCTION IF EXISTS $trg()")
    }
  }

  protected def awaitCompleted(f: Future[_]): Unit =
    withClue("submit never completed after the terminal write failed: ") { Await.ready(f, 20.seconds) }

  /** HEL-1370: test-only BEFORE INSERT trigger on `dataset_rows` that raises for rows of the target
   *  source `dsId`, so the write-back's row write fails with a NON-`IllegalStateException` (a real
   *  SQL error, which `applyWriteBacks` does not recover into a `Left`). Dropped afterwards. */
  protected def withFailingDatasetRowInsert(dsId: String)(body: => Unit): Unit = {
    val ddl    = openConn(autoCommit = true)
    ddl.createStatement().execute("SET lock_timeout = '5s'")
    val trg    = s"hel1370_fail_rows_${dsId.replace("-", "")}"
    try {
      ddl.createStatement().execute(
        s"""CREATE OR REPLACE FUNCTION $trg() RETURNS trigger AS $$$$
           |BEGIN
           |  IF NEW.data_source_id = '$dsId' THEN
           |    RAISE EXCEPTION 'hel1370 test: dataset row write refused';
           |  END IF;
           |  RETURN NEW;
           |END $$$$ LANGUAGE plpgsql""".stripMargin)
      ddl.createStatement().execute(s"CREATE TRIGGER $trg BEFORE INSERT ON dataset_rows FOR EACH ROW EXECUTE FUNCTION $trg()")
      body
    }
    finally {
      try ddl.createStatement().execute(s"DROP TRIGGER IF EXISTS $trg ON dataset_rows")
      finally ddl.createStatement().execute(s"DROP FUNCTION IF EXISTS $trg()")
    }
  }

  protected def guardFixture(config: PipelineRunGuardConfig): Option[(PipelineRunGuardRepository, PipelineRunGuardConfig)] =
    Some((new PipelineRunGuardRepository(ctx), config))

  protected val GenerousGuard = PipelineRunGuardConfig(
    rateLimitPerWindow = 1000, rateWindowSeconds = 60, maxConcurrent = 1000,
    concurrencyRetryAfterSeconds = 15, sourceFetchRateLimitPerWindow = 1000)

}
