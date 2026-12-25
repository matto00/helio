package com.helio.infrastructure.persistence.pipelines

import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.panels.LockRaceSupport
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend

import java.util.UUID
import scala.concurrent.Await
import scala.concurrent.duration._
import scala.util.Try

/** HEL-2265: [[PipelineDeletion]] called directly. `PipelineRepository.delete` and the teardown check ownership before
 *  they reach it, so only a direct call shows that the helper itself refuses a non-owner. */
class PipelineDeletionHelperSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll with LockRaceSupport {

  private val owner                        = newId()
  private val viewer                       = newId()
  private var appDb: JdbcBackend.Database  = _
  private var privDb: JdbcBackend.Database = _

  override def beforeAll(): Unit = {
    startPostgres()
    flyway(None).migrate()
    val su = superConn()
    try { seedUser(su, owner); seedUser(su, viewer) } finally su.close()
    appDb  = racePool(None)
    privDb = racePool(Some("SET ROLE helio_privileged"))
  }

  override def afterAll(): Unit = {
    Try(appDb.close()); Try(privDb.close()); pg.close(); super.afterAll()
  }

  private def seedPipelineWithRows(): TwoRootPipeline = {
    val fx = seedTwoRootPipeline(owner)
    superExec(s"INSERT INTO node_snapshots (pipeline_id, root_id, row_index, data) VALUES ('${fx.pipelineId}', '${fx.root1}', 0, '{}'), ('${fx.pipelineId}', '${fx.root1}', 1, '{}')")
    fx
  }

  private def delete(ctx: DbContext, as: String, ids: Seq[String], ownerId: String): Int =
    Await.result(ctx.withUserContext(as)(PipelineDeletion.deleteOwnedAction(ids, UUID.fromString(ownerId))), 30.seconds)

  "PipelineDeletion.deleteOwnedAction" should {
    "delete nothing for a viewer grantee on the app role, who the node_snapshots policy would let delete the rows" in {
      val fx = seedPipelineWithRows()
      superExec(s"INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role) VALUES ('pipeline', '${fx.pipelineId}', '$viewer', 'viewer')")
      delete(raceDbContext(appDb, privDb), viewer, Seq(fx.pipelineId), viewer) shouldBe 0
      savedRows(fx.pipelineId) shouldBe 2
      exists("pipelines", fx.pipelineId) shouldBe true
    }

    "delete nothing for a non-owner id on a connection that bypasses RLS" in {
      val fx = seedPipelineWithRows()
      delete(raceDbContext(privDb, privDb), viewer, Seq(fx.pipelineId), viewer) shouldBe 0
      savedRows(fx.pipelineId) shouldBe 2
      exists("pipelines", fx.pipelineId) shouldBe true
    }

    "delete the owner's pipelines of a mixed list with their rows, and only those" in {
      val (mine, theirs) = (seedPipelineWithRows(), seedPipelineWithRows())
      superExec(s"UPDATE pipelines SET owner_id = '$viewer'::uuid WHERE id = '${theirs.pipelineId}'")
      delete(raceDbContext(privDb, privDb), owner, Seq(mine.pipelineId, theirs.pipelineId), owner) shouldBe 1
      (savedRows(mine.pipelineId), savedRows(theirs.pipelineId)) shouldBe ((0, 2))
    }

    "delete nothing for an empty list" in {
      delete(raceDbContext(appDb, privDb), owner, Nil, owner) shouldBe 0
    }
  }
}
