package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.testkit.VerifiedEmbeddedPostgres
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext}

/** HEL-1963 design D6 behavioural half (the heap half is `SqlReadHeapSpec`, gated): every realistic shape R1-R8 reads through the production path
 *  with the SAME rows as before the change (identity digests recorded on main's code path, `evidence/before-heap.txt`, never re-recorded to make
 *  this pass), and the boundary shapes B1 and B2 sit just under the per-read budget while their over variants are refused. B1/B2 sizes are
 *  provisional until the AFTER fit. */
class SqlReadShapesSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private implicit val ec: ExecutionContext = ExecutionContext.global
  private var pg: EmbeddedPostgres = _
  override def beforeAll(): Unit = pg = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder())
  override def afterAll(): Unit  = pg.close()

  private def read(shape: SqlReadShapes.Shape) =
    Await.result(SqlConnectorDriver.execute(SqlReadMeasure.configFor(pg.getPort, shape.query), shape.rowCap, isBlocked = SqlReadMeasure.admitLocalhost), 5.minutes)

  private val digests = Map(
    "R1" -> "89d285b217c0272348691e0e519acec7a6b900ce14ec834882449b237a613b2b",
    "R2" -> "84389ac7352120f14f340158da0fc1cf3f22981c0496141f7f0cf6b86f74096b",
    "R3" -> "384500abf25479d7b5c5a125b80197259b2cf93ced821e17aab8a931deca8a74",
    "R4" -> "91e52e47d822e661c434922e506e91c5c0ca6379501f60739ad4914e4f9f4faf",
    "R5" -> "6eeab705e2f569c2e846a844fba2b05130fc4d72a882371fd6d03c34a9aa1dbb",
    "R6" -> "ad51a765609bc0e9b0a4884170e6883447dee9dc23ffd0d7de6f916481cc6e51",
    "R7" -> "9009fb6b029558d1205a492f04fffd062ef50b3be720aa242746a67412aa1e11",
    "R8" -> "59f7c45cc1ed9e9d6828f15aa3e748713e4c4995bde29b01e188667b57cd1f6c"
  )

  "The realistic shapes" should {
    SqlReadShapes.realistic.foreach { shape =>
      val id = shape.name.takeWhile(_ != ' ')
      s"read $id unchanged: same rows, same order, same digest" in {
        val Right(rows) = read(shape)
        rows.size shouldBe shape.rowCap
        SqlReadMeasure.digestOf(rows) shouldBe digests(id)
      }
    }
  }

  "The boundary shapes (provisional sizes)" should {
    "admit B1 and B2 just under the budget" in {
      read(SqlReadShapes.b1(3000)).map(_.size) shouldBe Right(25000)
      read(SqlReadShapes.b2(28)).map(_.size) shouldBe Right(25000)
    }
    "refuse B1-over and B2-over with the budget message" in {
      read(SqlReadShapes.b1(3250)).map(_.size) shouldBe Left(SourceReadLimits.sqlBudgetMessage(SourceReadLimits.SqlReadBudgetBytes))
      read(SqlReadShapes.b2(32)).map(_.size) shouldBe Left(SourceReadLimits.sqlBudgetMessage(SourceReadLimits.SqlReadBudgetBytes))
    }
  }

  "The worst shapes the ticket names" should {
    "refuse W6 (500 documents of 70 KiB) by the batch limit and W2 (10 text columns of 2 KiB over 25,001 rows) by the budget" in {
      read(SqlReadShapes.W6).map(_.size) shouldBe Left(SourceReadLimits.sqlPostgresFetchMessage(SourceReadLimits.SqlFetchBufferBytes))
      read(SqlReadShapes.W2).map(_.size) shouldBe Left(SourceReadLimits.sqlBudgetMessage(SourceReadLimits.SqlReadBudgetBytes))
    }
  }
}
