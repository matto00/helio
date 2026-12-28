package com.helio.services.pipelines

import com.helio.domain.model.{AuthenticatedUser, PipelineId, PipelineRootId, PipelineRunId, UserId}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.panels.LockRaceSupport
import com.helio.infrastructure.persistence.pipelines.{NodeSnapshotRepository, OutputRepository, PipelineRepository, PipelineRunRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.workspace.WorkspaceTeardownRepository
import com.helio.infrastructure.storage.{FileSystem, ListPage}
import com.helio.spark.PipelineRunCache
import com.helio.testsupport.DatasetRowsTestSupport
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import spray.json.{JsNumber, JsObject}

import scala.concurrent.duration._
import scala.concurrent.{Await, Future}
import scala.util.{Success, Try}

/** HEL-2265: a write of saved rows that is still in flight must not leave rows behind a pipeline delete.
 *
 *  Both writers are real: the run's snapshot write behind `runGuardAction`, and the Output backfill. One side is parked
 *  just before it commits, by a test-only trigger that waits on an advisory lock this spec holds: a write parks after its
 *  rows are inserted, a delete after its pipeline `DELETE`. The other side then either waits on a lock or finishes, and
 *  the spec goes on in both cases, so a missing lock shows as rows left over, never as a failed interleave. */
class PipelineDeleteLateWriteRaceSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll with LockRaceSupport {

  private val ParkClass  = 2265
  private val ParkWrite  = 1
  private val ParkDelete = 2

  private val owner = newId()
  private val user  = AuthenticatedUser(UserId(owner))

  private var pools: Vector[JdbcBackend.Database]   = Vector.empty
  private var pipelines: PipelineRepository         = _
  private var teardown: WorkspaceTeardownRepository = _
  private var writerDb: JdbcBackend.Database        = _
  private var runRepo: PipelineRunRepository        = _
  private var snapshots: NodeSnapshotRepository     = _
  private var backfills: PipelineRunService         = _

  private val noFs: FileSystem = new FileSystem {
    def write(path: String, bytes: Array[Byte]): Future[Unit] = Future.successful(())
    def read(path: String): Future[Array[Byte]]               = Future.successful(Array.empty)
    def delete(path: String): Future[Unit]                    = Future.successful(())
    def exists(path: String): Future[Boolean]                 = Future.successful(false)
    def list(prefix: String, cursor: Option[String] = None, pageSize: Int = 1000): Future[ListPage] = Future.successful(ListPage(Seq.empty, None))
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
      seedUser(su, owner)
      Seq(("node_snapshots", "INSERT", ParkWrite), ("pipelines", "DELETE", ParkDelete)).foreach { case (table, event, key) =>
        exec(su, s"""CREATE FUNCTION hel2265_park_$key() RETURNS trigger LANGUAGE plpgsql AS $$$$
                    |BEGIN PERFORM pg_advisory_xact_lock_shared($ParkClass, $key); RETURN NULL; END $$$$""".stripMargin)
        exec(su, s"CREATE TRIGGER hel2265_park_$key AFTER $event ON $table FOR EACH ROW EXECUTE FUNCTION hel2265_park_$key()")
      }
    } finally su.close()

    val (deleterCtx, _) = side("deleter")
    pipelines = new PipelineRepository(deleterCtx, new DataSourceRepository(deleterCtx))
    teardown  = new WorkspaceTeardownRepository(deleterCtx)

    val (writerCtx, priv) = side("writer")
    writerDb  = priv
    val sources = new DataSourceRepository(writerCtx)
    runRepo   = new PipelineRunRepository(writerCtx)
    snapshots = new NodeSnapshotRepository(writerCtx)
    backfills = new PipelineRunService(
      new PipelineRepository(writerCtx, sources), new PipelineStepRepository(writerCtx), sources, runRepo, new PipelineRunCache(), null, noFs,
      outputRepo = new OutputRepository(writerCtx), nodeSnapshotRepo = snapshots
    )
  }

  override def afterAll(): Unit = {
    pools.foreach(p => Try(p.close())); pg.close(); super.afterAll()
  }

  private def superQuery(sql: String): Int = {
    val su = superConn()
    try rows(su, sql)(_.getInt(1)).head finally su.close()
  }

  private def insertRun(pipelineId: String, status: String, completedAt: String): String = {
    val run = newId()
    superExec(s"""INSERT INTO pipeline_runs (id, pipeline_id, status, started_at, completed_at, row_count, trigger_source)
                 |VALUES ('$run', '$pipelineId', '$status', now(), $completedAt, 1, 'manual')""".stripMargin)
    run
  }

  /** The run's snapshot write as the success chain makes it: the guard first, then the replace for the Outputs on the node.
   *  HEL-2272: the node carries an Output, as every node the chain writes does; with none there is no write to race. */
  private def runWrite(fx: TwoRootPipeline): () => Future[Any] = {
    seedOutput(owner, fx.pipelineId, Some(fx.root1), None)
    val run   = insertRun(fx.pipelineId, "running", "NULL")
    val saved = Vector(JsObject("n" -> JsNumber(1)), JsObject("n" -> JsNumber(2)))
    () => snapshots.replaceForOutputs(fx.pipelineId, None, saved, Some(fx.root1),
      guard = Some(runRepo.runGuardAction(PipelineId(fx.pipelineId), PipelineRunId(run))))
  }

  /** The Output backfill of `root1`: two source rows, one succeeded run, no saved row yet. HEL-2272: the node carries an
   *  Output, as it does whenever production backfills (only an Output create or edit fires it); with none, nothing is
   *  written and this spec would have no write to race. */
  private def backfillWrite(fx: TwoRootPipeline): () => Future[Any] = {
    seedOutput(owner, fx.pipelineId, Some(fx.root1), None)
    Await.result(writerDb.run(DatasetRowsTestSupport.seedActionsFromRaw(fx.source1, """{"columns":[{"name":"name","type":"string"}],"rows":[["alice"],["bob"]]}""")), 30.seconds)
    insertRun(fx.pipelineId, "succeeded", "now()")
    () => backfills.backfillOutputNode(PipelineId(fx.pipelineId), None, user, Some(PipelineRootId(fx.root1)))
  }

  private def waiting(appNamePrefix: String): Boolean =
    superQuery(s"SELECT count(*) FROM pg_stat_activity WHERE datname = 'postgres' AND wait_event_type = 'Lock' AND application_name LIKE '$appNamePrefix%'") > 0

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

  private final case class Outcome(secondWaited: Boolean, first: Try[Any], second: Try[Any])

  /** Parks `first` before its commit, lets `second` run as far as it can, then releases `first`. */
  private def interleave(park: Int, firstName: String, first: () => Future[Any], secondName: String, second: () => Future[Any]): Outcome = {
    val gate = superConn()
    try {
      exec(gate, s"SELECT pg_advisory_lock($ParkClass, $park)")
      val a = first()
      awaitLockWaitOf(firstName, a, parkedAt = Some((ParkClass, park)))
      val b      = second()
      val waited = awaitWaitOrDone(secondName, b)
      exec(gate, s"SELECT pg_advisory_unlock($ParkClass, $park)")
      Await.ready(a, 30.seconds); Await.ready(b, 30.seconds)
      Outcome(waited, a.value.get, b.value.get)
    } finally gate.close()
  }

  private def writeFirst(write: () => Future[Any], delete: () => Future[Any]): Outcome =
    interleave(ParkWrite, "writer", write, "deleter", delete)

  private def deleteFirst(write: () => Future[Any], delete: () => Future[Any]): Outcome =
    interleave(ParkDelete, "deleter", delete, "writer", write)

  private def deletePipeline(fx: TwoRootPipeline): () => Future[Any] = () => pipelines.delete(PipelineId(fx.pipelineId), user)

  /** The row count decides; that the second side waited is checked afterwards. */
  private def noRowsLeft(fx: TwoRootPipeline, outcome: Outcome): Unit = {
    exists("pipelines", fx.pipelineId) shouldBe false
    withClue("saved rows left behind a deleted pipeline: ")(savedRows(fx.pipelineId) shouldBe 0)
    withClue("the second side must wait for the first: ")(outcome.secondWaited shouldBe true)
  }

  private def isRunGone(t: Try[Any]): Boolean = t.failed.toOption.exists(_.isInstanceOf[PipelineRunRepository.RunNoLongerOpen])

  "a pipeline delete racing a run's saved-row write" should {
    "leave no saved rows when the write commits first" in {
      val fx      = seedTwoRootPipeline(owner)
      val outcome = writeFirst(runWrite(fx), deletePipeline(fx))
      noRowsLeft(fx, outcome)
      outcome.first.isSuccess shouldBe true
      outcome.second shouldBe Success(true)
    }

    "leave no saved rows when the delete commits first" in {
      val fx      = seedTwoRootPipeline(owner)
      val outcome = deleteFirst(runWrite(fx), deletePipeline(fx))
      noRowsLeft(fx, outcome)
      outcome.first shouldBe Success(true)
      withClue(s"${outcome.second}: ")(isRunGone(outcome.second) shouldBe true)
    }
  }

  "a pipeline delete racing an Output backfill" should {
    "leave no saved rows when the backfill commits first" in {
      val fx      = seedTwoRootPipeline(owner)
      val outcome = writeFirst(backfillWrite(fx), deletePipeline(fx))
      noRowsLeft(fx, outcome)
      outcome.second shouldBe Success(true)
    }

    "leave no saved rows when the delete commits first" in {
      // HEL-2272: this case has more than the guard behind it. The write also checks that an Output is still on the node, and
      // the delete's own commit removes rows of a node left without one (V174). It stayed green with the guard taken out of
      // `replaceForOutputs`, where the other five cases here went red.
      val fx      = seedTwoRootPipeline(owner)
      val outcome = deleteFirst(backfillWrite(fx), deletePipeline(fx))
      noRowsLeft(fx, outcome)
      outcome.first shouldBe Success(true)
    }
  }

  "a tag teardown racing a run's saved-row write" should {
    def tagged(): (String, TwoRootPipeline, () => Future[Any]) = {
      val tag = s"t-${newId()}"
      val fx  = seedTwoRootPipeline(owner, Some(tag))
      (tag, fx, () => teardown.teardown(tag, dryRun = false, user))
    }

    "leave no saved rows when the write commits first" in {
      val (_, fx, delete) = tagged()
      noRowsLeft(fx, writeFirst(runWrite(fx), delete))
    }

    "leave no saved rows when the teardown commits first" in {
      val (_, fx, delete) = tagged()
      noRowsLeft(fx, deleteFirst(runWrite(fx), delete))
    }
  }
}
