package com.helio.infrastructure.persistence.pipelines

import com.helio.domain.model.{AuthenticatedUser, PipelineId, UserId}
import com.helio.infrastructure.persistence.panels.LockRaceSupport
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.workspace.WorkspaceTeardownRepository
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend

import scala.concurrent.{Await, Future}
import scala.concurrent.duration._
import scala.util.Try

/** HEL-2265: `node_snapshots` has no foreign key to `pipelines`, so each delete path must remove a pipeline's saved
 *  rows itself. Runs under the NOSUPERUSER / NOBYPASSRLS app role of `LockRaceSupport`: a superuser would hide that a
 *  snapshot delete issued AFTER the pipeline row is gone removes nothing. */
class PipelineDeleteSnapshotRowsSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll with LockRaceSupport {

  private val owner                                 = newId()
  private val viewer                                = newId()
  private var appDb: JdbcBackend.Database           = _
  private var privDb: JdbcBackend.Database          = _
  private var pipelines: PipelineRepository         = _
  private var teardown: WorkspaceTeardownRepository = _

  override def beforeAll(): Unit = {
    startPostgres()
    flyway(None).migrate()
    val su = superConn()
    try { seedUser(su, owner); seedUser(su, viewer) } finally su.close()
    appDb     = racePool(None)
    privDb    = racePool(Some("SET ROLE helio_privileged"))
    val dbCtx = raceDbContext(appDb, privDb)
    pipelines = new PipelineRepository(dbCtx, new DataSourceRepository(dbCtx))
    teardown  = new WorkspaceTeardownRepository(dbCtx)
  }

  override def afterAll(): Unit = {
    Try(appDb.close()); Try(privDb.close()); pg.close(); super.afterAll()
  }

  private def user(id: String) = AuthenticatedUser(UserId(id))
  private def await[T](f: Future[T]): T = Await.result(f, 30.seconds)

  /** A pipeline with two saved rows under a step and two under its second root. */
  private def seedPipelineWithRows(tag: Option[String] = None): TwoRootPipeline = {
    val fx   = seedTwoRootPipeline(owner, tag)
    val step = seedRootStep(fx.pipelineId, fx.root1)
    superExec(s"""INSERT INTO node_snapshots (pipeline_id, node_step_id, root_id, row_index, data) VALUES
                 |('${fx.pipelineId}', '$step', NULL, 0, '{}'), ('${fx.pipelineId}', '$step', NULL, 1, '{}'),
                 |('${fx.pipelineId}', NULL, '${fx.root2}', 0, '{}'), ('${fx.pipelineId}', NULL, '${fx.root2}', 1, '{}')""".stripMargin)
    fx
  }

  "deleting a pipeline" should {
    "leave none of its saved rows, step-bound or root-bound, and keep other pipelines' rows" in {
      val (doomed, kept) = (seedPipelineWithRows(), seedPipelineWithRows())
      savedRows(doomed.pipelineId) shouldBe 4
      await(pipelines.delete(PipelineId(doomed.pipelineId), user(owner))) shouldBe true
      withClue("saved rows left behind by PipelineRepository.delete: ")(savedRows(doomed.pipelineId) shouldBe 0)
      savedRows(kept.pipelineId) shouldBe 4
    }

    "leave none of the saved rows of the pipelines a tag teardown deletes" in {
      val tag            = s"t-${newId()}"
      val (first, other) = (seedPipelineWithRows(Some(tag)), seedPipelineWithRows(Some(tag)))
      val kept           = seedPipelineWithRows()
      val outcome        = await(teardown.teardown(tag, dryRun = false, user(owner)))
      outcome.committed shouldBe true
      outcome.pipelinesDeleted shouldBe 2
      withClue("saved rows left behind by the teardown: ")((savedRows(first.pipelineId), savedRows(other.pipelineId)) shouldBe ((0, 0)))
      savedRows(kept.pipelineId) shouldBe 4
    }

    "keep the saved rows on a teardown dry run" in {
      val tag = s"t-${newId()}"
      val fx  = seedPipelineWithRows(Some(tag))
      await(teardown.teardown(tag, dryRun = true, user(owner))).committed shouldBe false
      savedRows(fx.pipelineId) shouldBe 4
    }

    "keep the saved rows when the teardown is blocked" in {
      val tag = s"t-${newId()}"
      val fx  = seedPipelineWithRows(Some(tag))
      // A tagged source that an untagged pipeline roots on blocks the whole batch.
      val outside = seedPipelineWithRows()
      superExec(s"UPDATE data_sources SET tag = '$tag' WHERE id = '${outside.source1}'")
      await(teardown.teardown(tag, dryRun = false, user(owner))).blocked shouldBe true
      savedRows(fx.pipelineId) shouldBe 4
    }

    "keep the pipeline and its saved rows when a viewer grantee calls the delete" in {
      val fx = seedPipelineWithRows()
      superExec(s"INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role) VALUES ('pipeline', '${fx.pipelineId}', '$viewer', 'viewer')")
      await(pipelines.delete(PipelineId(fx.pipelineId), user(viewer))) shouldBe false
      exists("pipelines", fx.pipelineId) shouldBe true
      savedRows(fx.pipelineId) shouldBe 4
    }
  }
}
