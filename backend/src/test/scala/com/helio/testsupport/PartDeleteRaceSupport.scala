package com.helio.testsupport

import com.helio.api.JsonProtocols
import com.helio.api.protocols.pipelines.DraftSaveRequest
import com.helio.domain.engine.{InProcessExecutionBackend, InProcessPipelineEngine, NodeKey, PipelineExecutionBackend, PipelineExecutionOutcome}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.panels.LockRaceSupport
import com.helio.infrastructure.persistence.pipelines.{NodeSnapshotRepository, OutputHistoryRepository, OutputRepository, PipelineRepository, PipelineRootRepository, PipelineRunRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.{FileSystem, ListPage}
import com.helio.services.pipelines.PipelineRunService
import com.helio.spark.PipelineRunCache
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import spray.json._

import java.sql.Connection
import scala.concurrent.{Await, ExecutionContext, Future, Promise}
import scala.concurrent.duration._
import scala.util.{Success, Try}

/** HEL-2272: the harness of the late-write races between a run or backfill and a delete of a part of a pipeline.
 *
 *  Every repository runs on the NOSUPERUSER / NOBYPASSRLS app role. The pipeline belongs to `owner`; its first source belongs
 *  to `sourceOwner`, so a source delete cascades into another user's pipeline. Shape: root1 (source1) carries step A, with
 *  Outputs on A and on root1; root2 (source2) carries one Output. The node under test is A, or root1.
 *
 *  Both writers are real: `submit` for a run, `backfillOutputNode` for a backfill. Each is held between its evaluation and
 *  its write by a gate in the execution backend. A side is parked just before it commits by a test-only trigger that waits
 *  on an advisory lock this harness holds. Nothing here sleeps to order two sides: the first side is waited for at that park
 *  (its wait for the harness's own advisory lock), the second for an observed lock wait or a finished future. */
trait PartDeleteRaceSupport extends AnyWordSpec with Matchers with BeforeAndAfterAll with LockRaceSupport with JsonProtocols {

  private val ParkClass = 2272
  private val ParkKey   = 1

  protected val owner       = newId()
  protected val sourceOwner = newId()
  protected val user        = AuthenticatedUser(UserId(owner))
  protected val srcUser     = AuthenticatedUser(UserId(sourceOwner))

  private var pools: Vector[JdbcBackend.Database] = Vector.empty
  private var writerDb: JdbcBackend.Database      = _

  protected var steps: PipelineStepRepository   = _
  protected var outputs: OutputRepository       = _
  protected var roots: PipelineRootRepository   = _
  protected var sources: DataSourceRepository   = _
  protected var deleter: DraftSaveHarness       = _
  protected var deleterCtx: DbContext           = _
  private var runRepo: PipelineRunRepository    = _
  private var runs: PipelineRunService          = _

  /** Completes when the writer has evaluated and is about to write; the writer then waits for `resume`. */
  private final class BackendGate {
    val reached = Promise[Unit]()
    val resume  = Promise[Unit]()
  }
  @volatile private var gate: Option[BackendGate] = None

  private val noFs: FileSystem = new FileSystem {
    def write(path: String, bytes: Array[Byte]): Future[Unit] = Future.successful(())
    def read(path: String): Future[Array[Byte]]               = Future.successful(Array.empty)
    def delete(path: String): Future[Unit]                    = Future.successful(())
    def exists(path: String): Future[Boolean]                 = Future.successful(false)
    def list(prefix: String, cursor: Option[String] = None, pageSize: Int = 1000): Future[ListPage] = Future.successful(ListPage(Seq.empty, None))
  }

  private def gated(real: PipelineExecutionBackend): PipelineExecutionBackend = new PipelineExecutionBackend {
    override def supportsWriteBack: Boolean = real.supportsWriteBack
    def execute(
        pipeline: Pipeline, roots: Vector[(String, DataSource)], steps: Vector[PipelineStep], dataSourceRepo: DataSourceRepository,
        assertionSink: AssertionSink, truncationSink: TruncationSink, retain: Set[NodeKey], onNodeProgress: (NodeKey, Long) => Unit,
        writeBackSink: WriteBackSink, ownerUserId: Option[String]
    )(implicit ec: ExecutionContext): Future[PipelineExecutionOutcome] =
      real.execute(pipeline, roots, steps, dataSourceRepo, assertionSink, truncationSink, retain, onNodeProgress, writeBackSink, ownerUserId)(ec)
        .flatMap(outcome => gate.fold(Future.successful(outcome)) { g => g.reached.trySuccess(()); g.resume.future.map(_ => outcome)(ec) })(ec)
  }

  /** A `DbContext` whose sessions carry `name`, so this side's lock waits can be told from the other's. */
  private def side(name: String): (DbContext, JdbcBackend.Database) = {
    val app  = racePool(None, Some(s"$name-app"))
    val priv = racePool(Some("SET ROLE helio_privileged"), Some(s"$name-priv"))
    pools = pools ++ Vector(app, priv)
    (raceDbContext(app, priv), priv)
  }

  override def beforeAll(): Unit = {
    startPostgres()
    flyway(None).migrate()
    val su = superConn()
    try {
      seedUser(su, owner); seedUser(su, sourceOwner)
      exec(su, s"""CREATE FUNCTION hel2272_park() RETURNS trigger LANGUAGE plpgsql AS $$$$
                  |BEGIN PERFORM pg_advisory_xact_lock_shared($ParkClass, $ParkKey); RETURN NULL; END $$$$""".stripMargin)
    } finally su.close()

    val (dCtx, _) = side("deleter")
    deleterCtx = dCtx
    sources    = new DataSourceRepository(dCtx)
    steps      = new PipelineStepRepository(dCtx)
    outputs    = new OutputRepository(dCtx)
    roots      = new PipelineRootRepository(dCtx)
    deleter    = new DraftSaveHarness(dCtx)

    val (writerCtx, priv) = side("writer")
    writerDb = priv
    val writerSources = new DataSourceRepository(writerCtx)
    val writerSteps   = new PipelineStepRepository(writerCtx)
    runRepo = new PipelineRunRepository(writerCtx)
    runs = new PipelineRunService(
      new PipelineRepository(writerCtx, writerSources), writerSteps, writerSources, runRepo, new PipelineRunCache(), null, noFs,
      executionBackend = gated(new InProcessExecutionBackend(new InProcessPipelineEngine(noFs), writerSteps)),
      outputRepo = new OutputRepository(writerCtx), nodeSnapshotRepo = new NodeSnapshotRepository(writerCtx),
      outputHistoryRepo = new OutputHistoryRepository(writerCtx)
    )
  }

  override def afterAll(): Unit = {
    pools.foreach(p => Try(p.close())); pg.close(); super.afterAll()
  }

  protected final case class Fx(p: TwoRootPipeline, stepA: String, outA: String, outRoot1: String, outRoot2: String) {
    def id: PipelineId = PipelineId(p.pipelineId)
  }

  protected def seedFx(): Fx = {
    val p = seedTwoRootPipeline(owner)
    Seq(p.source1 -> "alice", p.source2 -> "carol").foreach { case (source, name) =>
      Await.result(writerDb.run(DatasetRowsTestSupport.seedActionsFromRaw(source,
        s"""{"columns":[{"name":"name","type":"string"}],"rows":[["$name"],["${name}2"]]}""")), 30.seconds)
    }
    superExec(s"UPDATE data_sources SET owner_id = '$sourceOwner'::uuid WHERE id = '${p.source1}'")
    val a = newId()
    superExec(s"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id, root_id)
                 |VALUES ('$a', '${p.pipelineId}', 0, 'limit', '{"count":10}', true, now(), now(), NULL, '${p.root1}')""".stripMargin)
    Fx(p, a, seedOutput(owner, p.pipelineId, None, Some(a)), seedOutput(owner, p.pipelineId, Some(p.root1), None),
      seedOutput(owner, p.pipelineId, Some(p.root2), None))
  }

  protected def count(sql: String): Int = {
    val su = superConn()
    try rows(su, sql)(_.getInt(1)).head finally su.close()
  }

  protected def stepRows(fx: Fx): Int = count(s"SELECT count(*) FROM node_snapshots WHERE node_step_id='${fx.stepA}'")
  protected def root1Rows(fx: Fx): Int = count(s"SELECT count(*) FROM node_snapshots WHERE root_id='${fx.p.root1}' AND node_step_id IS NULL")
  protected def historyOf(outputId: String): Int = count(s"SELECT count(*) FROM output_snapshot_history WHERE output_id='$outputId'")

  // ── writers ──────────────────────────────────────────────────────────────────────────────────────────────────────────

  protected sealed trait Writer
  /** A real run, from submit to the end of its success chain. */
  protected case object RunWriter extends Writer
  /** The real Output backfill of step A: no saved row yet, one succeeded run. */
  protected case object BackfillWriter extends Writer

  private def startWriter(writer: Writer, fx: Fx): Future[Any] = writer match {
    case RunWriter => runs.submit(fx.id, isDry = false, user)
    case BackfillWriter =>
      superExec(s"""INSERT INTO pipeline_runs (id, pipeline_id, status, started_at, completed_at, row_count, trigger_source)
                   |VALUES ('${newId()}', '${fx.p.pipelineId}', 'succeeded', now(), now(), 1, 'manual')""".stripMargin)
      runs.backfillOutputNode(fx.id, Some(PipelineStepId(fx.stepA)), user, None)
  }

  // ── deletes ──────────────────────────────────────────────────────────────────────────────────────────────────────────

  protected final case class Delete(label: String, run: Fx => () => Future[Any], emptiesRoot: Boolean)

  protected val outputDelete = Delete("Output delete", fx => () => outputs.deleteWithPanelsInternal(OutputId(fx.outA), user), emptiesRoot = false)
  protected val stepDelete   = Delete("step delete", fx => () => steps.deleteInternal(PipelineStepId(fx.stepA), user), emptiesRoot = false)
  protected val rootRemoval  = Delete("root removal", fx => () => roots.removeRoot(steps, fx.id, PipelineRootId(fx.p.root1), user), emptiesRoot = true)
  protected val sourceDelete = Delete("source delete by another user", fx => () => sources.delete(DataSourceId(fx.p.source1), srcUser), emptiesRoot = true)

  /** The draft is built from the stored definition now, before either side starts. */
  protected val removingSave = Delete("draft save that removes the step", fx => {
    val request = draftWithout(fx, Set(fx.stepA), Set(fx.outA))
    () => deleter.service.save(fx.id, request, user).map(r => r.fold(e => throw new AssertionError(s"save refused: $e"), identity))
  }, emptiesRoot = false)

  protected val deletes: Vector[Delete] = Vector(outputDelete, stepDelete, rootRemoval, sourceDelete, removingSave)

  /** A draft of the stored definition without `stepIds` / `outputIds`, their removal confirmed. */
  protected def draftWithout(fx: Fx, stepIds: Set[String], outputIds: Set[String]): DraftSaveRequest = {
    val summary    = Await.result(deleter.service.read(fx.id, user, includeDefinition = true), 30.seconds).toOption.get
    val definition = summary.definition.get.asJsObject
    def pick(o: JsObject, keys: String*): JsObject = JsObject(o.fields.filter { case (k, v) => keys.contains(k) && v != JsNull })
    def kept(field: String, gone: Set[String]): Vector[JsObject] =
      definition.fields(field).asInstanceOf[JsArray].elements.map(_.asJsObject).filterNot(o => gone(o.fields("id").asInstanceOf[JsString].value))
    def ids(values: Set[String]) = JsArray(values.toVector.map(JsString(_)))
    JsObject(
      "baseFingerprint" -> JsString(summary.fingerprint.get),
      "steps"   -> JsArray(kept("steps", stepIds).map(pick(_, "id", "type", "config", "enabled", "position", "parentStepId", "rootId"))),
      "outputs" -> JsArray(kept("outputs", outputIds).map(pick(_, "id", "name", "kind", "config", "nodeStepId", "rootId"))),
      "confirmCascade" -> JsObject("stepIds" -> ids(stepIds), "outputIds" -> ids(outputIds), "panelIds" -> JsArray(), "alertRuleIds" -> JsArray())
    ).convertTo[DraftSaveRequest]
  }

  // ── interleaves ──────────────────────────────────────────────────────────────────────────────────────────────────────

  private def waiting(appNamePrefix: String): Boolean =
    count(s"SELECT count(*) FROM pg_stat_activity WHERE datname = 'postgres' AND wait_event_type = 'Lock' AND application_name LIKE '$appNamePrefix%'") > 0

  /** `true` once `appNamePrefix` waits on a lock, `false` once its work finished without ever being seen waiting. */
  private def awaitWaitOrDone(appNamePrefix: String, work: Future[Any]): Boolean = {
    val deadline = System.nanoTime() + 20.seconds.toNanos
    while (true) {
      if (work.isCompleted) return false
      if (waiting(appNamePrefix)) return true
      require(System.nanoTime() < deadline, s"'$appNamePrefix' neither waited nor finished (${work.value})")
      Thread.sleep(20)
    }
    false
  }

  protected final case class Outcome(secondWaited: Boolean, writer: Try[Any], delete: Try[Any])

  private def withParkTrigger[A](definition: String, table: String)(body: Connection => A): A = {
    superExec(s"CREATE TRIGGER hel2272_park AFTER $definition EXECUTE FUNCTION hel2272_park()")
    val holder = superConn()
    try {
      exec(holder, s"SELECT pg_advisory_lock($ParkClass, $ParkKey)")
      body(holder)
    } finally {
      holder.close()
      superExec(s"DROP TRIGGER hel2272_park ON $table")
    }
  }

  private def release(holder: Connection): Unit = { exec(holder, s"SELECT pg_advisory_unlock($ParkClass, $ParkKey)"); () }

  private def settle(a: Future[Any], b: Future[Any]): Unit = { Await.ready(a, 30.seconds); Await.ready(b, 30.seconds); () }

  /** The write is parked with everything of node A inserted and not committed; the delete then goes as far as it can. */
  protected def writeFirst(writer: Writer, fx: Fx, delete: Delete): Outcome = {
    val start = delete.run(fx)
    val (table, when) = writer match {
      case RunWriter      => ("output_snapshot_history", s"INSERT ON output_snapshot_history FOR EACH ROW WHEN (NEW.node_step_id = '${fx.stepA}')")
      case BackfillWriter => ("node_snapshots", s"INSERT ON node_snapshots FOR EACH ROW WHEN (NEW.node_step_id = '${fx.stepA}')")
    }
    withParkTrigger(when, table) { holder =>
      val w = startWriter(writer, fx)
      awaitLockWaitOf("writer", w, parkedAt = Some((ParkClass, ParkKey)))
      val d      = start()
      val waited = awaitWaitOrDone("deleter", d)
      release(holder)
      settle(w, d)
      Outcome(waited, w.value.get, d.value.get)
    }
  }

  /** The writer has evaluated; the delete runs up to just before its commit; the writer then tries to write. */
  protected def deleteFirst(writer: Writer, fx: Fx, delete: Delete): Outcome = {
    val start = delete.run(fx)
    val g     = new BackendGate
    gate = Some(g)
    try {
      val w = startWriter(writer, fx)
      Await.result(g.reached.future, 30.seconds)
      withParkTrigger("DELETE ON outputs FOR EACH ROW", "outputs") { holder =>
        val d = start()
        awaitLockWaitOf("deleter", d, parkedAt = Some((ParkClass, ParkKey)))
        g.resume.success(())
        val waited = awaitWaitOrDone("writer", w)
        release(holder)
        settle(w, d)
        Outcome(waited, w.value.get, d.value.get)
      }
    } finally { g.resume.trySuccess(()); gate = None }
  }

  /** A writer that ran to the end: a run answered `Right`, a backfill (which logs and swallows) completed. */
  protected def writerSucceeded(t: Try[Any]): Boolean = t match {
    case Success(Left(_)) => false
    case Success(_)       => true
    case _                => false
  }
}
