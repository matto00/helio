package com.helio.infrastructure.persistence.pipelines

import com.helio.domain.model.{AuthenticatedUser, DataSourceId, OutputId, PipelineStepId, UserId}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.panels.LockRaceSupport
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.dbio.DBIO
import slick.jdbc.JdbcBackend
import spray.json.{JsNumber, JsObject}

import scala.concurrent.{Await, Future}
import scala.concurrent.duration._
import scala.util.Try

/** HEL-2272: deleting a part of a pipeline that stays removes the saved rows of every node left without an Output.
 *
 *  Runs under the NOSUPERUSER / NOBYPASSRLS app role of `LockRaceSupport`: a superuser would hide a delete that matches
 *  nothing under row-level security. Rows are seeded and counted as the superuser.
 *
 *  Fixture: root1 (source1) carries step A with a trunk child B and a tail T; root2 (source2) carries no step. Outputs sit
 *  on A, B, T and on root2; every one of those nodes has two saved rows. */
class PartDeleteSnapshotRowsSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll with LockRaceSupport {

  private val owner       = newId()
  private val sourceOwner = newId()

  private var appDb: JdbcBackend.Database       = _
  private var privDb: JdbcBackend.Database      = _
  private var dbCtx: DbContext                  = _
  private var steps: PipelineStepRepository     = _
  private var outputs: OutputRepository         = _
  private var sources: DataSourceRepository     = _

  override def beforeAll(): Unit = {
    startPostgres()
    flyway(None).migrate()
    val su = superConn()
    try { seedUser(su, owner); seedUser(su, sourceOwner) } finally su.close()
    appDb   = racePool(None)
    privDb  = racePool(Some("SET ROLE helio_privileged"))
    dbCtx   = raceDbContext(appDb, privDb)
    steps   = new PipelineStepRepository(dbCtx)
    outputs = new OutputRepository(dbCtx)
    sources = new DataSourceRepository(dbCtx)
  }

  override def afterAll(): Unit = {
    Try(appDb.close()); Try(privDb.close()); pg.close(); super.afterAll()
  }

  private val actor = AuthenticatedUser(UserId(owner))
  private def await[T](f: Future[T]): T = Await.result(f, 30.seconds)

  private final case class Fx(p: TwoRootPipeline, a: String, b: String, t: String, outA: String, outB: String, outT: String, outR2: String)

  private def childStep(pipelineId: String, parent: String, position: Int): String = {
    val id = newId()
    superExec(s"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id, root_id)
                 |VALUES ('$id', '$pipelineId', $position, 'limit', '{"count":1}', true, now(), now(), '$parent', NULL)""".stripMargin)
    id
  }

  private def saveRows(pipelineId: String, stepId: Option[String], rootId: Option[String]): Unit = {
    val step = stepId.fold("NULL")(s => s"'$s'")
    val root = rootId.fold("NULL")(r => s"'$r'")
    superExec(s"""INSERT INTO node_snapshots (pipeline_id, node_step_id, root_id, row_index, data)
                 |VALUES ('$pipelineId', $step, $root, 0, '{}'), ('$pipelineId', $step, $root, 1, '{}')""".stripMargin)
    ()
  }

  private def seed(): Fx = {
    val p = seedTwoRootPipeline(owner)
    val a = seedRootStep(p.pipelineId, p.root1)
    val b = childStep(p.pipelineId, a, 0)
    val t = childStep(p.pipelineId, a, 1)
    val fx = Fx(p, a, b, t,
      seedOutput(owner, p.pipelineId, None, Some(a)), seedOutput(owner, p.pipelineId, None, Some(b)),
      seedOutput(owner, p.pipelineId, None, Some(t)), seedOutput(owner, p.pipelineId, Some(p.root2), None))
    Seq(a, b, t).foreach(s => saveRows(p.pipelineId, Some(s), None))
    saveRows(p.pipelineId, None, Some(p.root2))
    fx
  }

  private def count(sql: String): Int = {
    val su = superConn()
    try rows(su, sql)(_.getInt(1)).head finally su.close()
  }

  private def stepRowCount(fx: Fx, stepId: String): Int =
    count(s"SELECT count(*) FROM node_snapshots WHERE pipeline_id='${fx.p.pipelineId}' AND node_step_id='$stepId'")

  private def rootRowCount(fx: Fx, rootId: String): Int =
    count(s"SELECT count(*) FROM node_snapshots WHERE pipeline_id='${fx.p.pipelineId}' AND root_id='$rootId' AND node_step_id IS NULL")

  /** Saved rows per node, in the order A, B, T, root2. */
  private def nodes(fx: Fx): (Int, Int, Int, Int) =
    (stepRowCount(fx, fx.a), stepRowCount(fx, fx.b), stepRowCount(fx, fx.t), rootRowCount(fx, fx.p.root2))

  private def deleteOutput(id: String) = await(outputs.deleteWithPanelsInternal(OutputId(id), actor))

  "deleting a step" should {
    "leave no saved row of the step and its side branch, and keep the promoted child's, the other root's and another pipeline's" in {
      val (fx, other) = (seed(), seed())
      await(steps.deleteInternal(PipelineStepId(fx.a), actor))
      exists("pipeline_steps", fx.t) shouldBe false
      withClue("rows of (A, B, T, root2): ")(nodes(fx) shouldBe ((0, 2, 0, 2)))
      nodes(other) shouldBe ((2, 2, 2, 2))
    }
  }

  "deleting an Output" should {
    "leave no saved row of its step-bound node" in {
      val fx = seed()
      deleteOutput(fx.outB)
      withClue("rows of (A, B, T, root2): ")(nodes(fx) shouldBe ((2, 0, 2, 2)))
    }

    "leave no saved row of its root-bound node" in {
      val fx = seed()
      deleteOutput(fx.outR2)
      withClue("rows of (A, B, T, root2): ")(nodes(fx) shouldBe ((2, 2, 2, 0)))
    }

    "leave no saved row when the patch-set undo's delete removes it" in {
      val fx = seed()
      await(outputs.deleteIfUnboundInternal(OutputId(fx.outT), actor)) shouldBe Right(())
      withClue("rows of (A, B, T, root2): ")(nodes(fx) shouldBe ((2, 2, 0, 2)))
    }

    "keep the node's rows while a second Output is on it, and remove them with the last one" in {
      val fx     = seed()
      val second = seedOutput(owner, fx.p.pipelineId, None, Some(fx.b))
      deleteOutput(fx.outB)
      stepRowCount(fx, fx.b) shouldBe 2
      deleteOutput(second)
      withClue("rows of B after its last Output went: ")(stepRowCount(fx, fx.b) shouldBe 0)
    }

    "keep the rows when the deleting transaction rolls back" in {
      val fx   = seed()
      val boom = new RuntimeException("rolled back on purpose")
      val action = outputs.deleteOutputsCoreAction(Seq(fx.outB)).andThen(DBIO.failed(boom))
      Try(await(dbCtx.withSystemContext(action))).failed.map(_.getMessage).toOption shouldBe Some(boom.getMessage)
      exists("outputs", fx.outB) shouldBe true
      stepRowCount(fx, fx.b) shouldBe 2
    }

    "not sweep the rows of an untouched node that already had no Output" in {
      val fx       = seed()
      val leftover = childStep(fx.p.pipelineId, fx.b, 0)
      saveRows(fx.p.pipelineId, Some(leftover), None)
      deleteOutput(fx.outB)
      stepRowCount(fx, leftover) shouldBe 2
    }
  }

  "deleting a source that feeds one of several roots of another user's pipeline" should {
    // root2 gets a single root-level step: the cascade from a root removes root-level steps only, so a root whose steps
    // have children cannot be cascaded away (the parent_step_id foreign key refuses it).
    "leave no saved row of that root or its steps, and keep the other root's" in {
      val fx = seed()
      superExec(s"UPDATE data_sources SET owner_id = '$sourceOwner'::uuid WHERE id = '${fx.p.source2}'")
      val s2     = seedRootStep(fx.p.pipelineId, fx.p.root2)
      val output = seedOutput(owner, fx.p.pipelineId, None, Some(s2))
      saveRows(fx.p.pipelineId, Some(s2), None)
      await(sources.delete(DataSourceId(fx.p.source2), AuthenticatedUser(UserId(sourceOwner)))) shouldBe true
      exists("outputs", output) shouldBe false
      exists("pipelines", fx.p.pipelineId) shouldBe true
      withClue("rows of the removed root's step: ")(stepRowCount(fx, s2) shouldBe 0)
      withClue("rows of (A, B, T, root2): ")(nodes(fx) shouldBe ((2, 2, 2, 0)))
    }
  }

  "a checked write that names neither a step nor a root" should {
    "write nothing and leave the saved rows of every root as they are" in {
      val fx = seed()
      seedOutput(owner, fx.p.pipelineId, Some(fx.p.root1), None)
      saveRows(fx.p.pipelineId, None, Some(fx.p.root1))
      var andThenRan = false
      val written = await(new NodeSnapshotRepository(dbCtx).replaceForOutputs(
        fx.p.pipelineId, None, Seq(JsObject("v" -> JsNumber(1))), None, None,
        _ => { andThenRan = true; DBIO.successful(()) }))
      withClue("rows of (root1, root2): ")((rootRowCount(fx, fx.p.root1), rootRowCount(fx, fx.p.root2)) shouldBe ((2, 2)))
      written shouldBe empty
      andThenRan shouldBe false
    }
  }
}
