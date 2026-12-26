package com.helio.infrastructure.persistence.sources

import com.helio.domain.model._
import com.helio.domain.steps.{UpsertMode, UpsertSourceConfig, UpsertTarget}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.PipelineStepRepository
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.DatasetRowsTestSupport
import com.helio.testsupport.StorableValues._
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._

import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-2270: an `upsertsource` write whose cell or column name could not be read back fails, naming row and field, and commits
 *  nothing, into an existing dataset and into a new-source target. */
class UpsertStorableValueSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private implicit val ec: ExecutionContext = ExecutionContext.global

  private var embeddedPostgres: EmbeddedPostgres   = _
  private var db: JdbcBackend.Database             = _
  private var dataSourceRepo: DataSourceRepository = _
  private var stepRepo: PipelineStepRepository     = _

  private val ownerId = "00000000-0000-0000-0000-000000000001"
  private val owner   = AuthenticatedUser(UserId(ownerId))

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    db             = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    val ctx        = new DbContext(db, db)
    dataSourceRepo = new DataSourceRepository(ctx)
    stepRepo       = new PipelineStepRepository(ctx)
  }

  override def afterAll(): Unit = { db.close(); embeddedPostgres.close() }

  private def await[T](f: Future[T]): T = Await.result(f, 30.seconds)

  private def seedTarget(): String = {
    val id = UUID.randomUUID().toString
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
             VALUES ($id, 'ds-target', 'dataset', '{}', $ownerId, now(), now())""",
      DatasetRowsTestSupport.seedActionsFromRaw(id, """{"columns":[{"name":"note","type":"string"},{"name":"amount","type":"float"}],"rows":[["kept",1]]}""")
    )))
    id
  }

  private def rowCount(id: String): Int = await(db.run(sql"SELECT count(*) FROM dataset_rows WHERE data_source_id = $id".as[Int].head))

  private def newSourceStep(target: String): PipelineStepId = {
    val pid    = UUID.randomUUID().toString
    val root   = seedTarget()
    val stepId = UUID.randomUUID().toString
    val config = s"""{"target":{"kind":"newSource","name":"$target"},"mode":"append"}"""
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pid, 'p', $ownerId, now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pid, $pid, $root, 0)""",
      sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, created_at, updated_at, root_id)
             VALUES ($stepId, $pid, 0, 'upsertsource', $config::text, now(), now(), $pid)"""
    )))
    PipelineStepId(stepId)
  }

  private def datasetsNamed(name: String): Int = await(db.run(sql"SELECT count(*) FROM data_sources WHERE name = $name".as[Int].head))

  private def stepConfig(id: PipelineStepId): String = await(db.run(sql"SELECT config FROM pipeline_steps WHERE id = ${id.value}".as[String].head))

  private val unstorable: Seq[(String, Map[String, Any], String)] = Seq(
    ("U+FFFF", Map("note" -> s"x${RawChar}y", "amount" -> 1.0), s"row 1: field 'note' — $CharacterReason"),
    ("an extreme number", Map("note" -> "ok", "amount" -> BigDecimal("1e500")), s"row 1: field 'amount' — $NumberReason")
  )

  private val good: Map[String, Any] = Map("note" -> "ok", "amount" -> 2.0)

  unstorable.foreach { case (label, bad, message) =>
    s"a write holding $label" should {
      "fail into an existing dataset, which keeps its rows" in {
        val target = seedTarget()
        val write  = PendingWrite("s", UpsertSourceConfig(UpsertTarget.ExistingSource(target), UpsertMode.Replace), Seq(good, bad))
        await(dataSourceRepo.applyWriteBacks(owner, Vector(write), stepRepo, maxRows = 500)) shouldBe Left(message)
        rowCount(target) shouldBe 1
      }

      "fail a new-source target, creating no dataset and leaving the step's target" in {
        val name   = s"new-$label"
        val stepId = newSourceStep(name)
        val before = stepConfig(stepId)
        val write  = PendingWrite(stepId.value, UpsertSourceConfig(UpsertTarget.NewSource(name), UpsertMode.Append), Seq(good, bad))
        await(dataSourceRepo.applyWriteBacks(owner, Vector(write), stepRepo, maxRows = 500)) shouldBe Left(message)
        datasetsNamed(name) shouldBe 0
        stepConfig(stepId) shouldBe before
      }
    }
  }

  "a new-source target whose column name holds U+FFFF" should {
    "fail naming the position and not the name" in {
      val stepId = newSourceStep("bad-name")
      val write  = PendingWrite(stepId.value, UpsertSourceConfig(UpsertTarget.NewSource("bad-name"), UpsertMode.Append), Seq(Map(s"x$RawChar" -> "v")))
      await(dataSourceRepo.applyWriteBacks(owner, Vector(write), stepRepo, maxRows = 500)) shouldBe Left(s"field 1: the name contains $CharacterTail")
      datasetsNamed("bad-name") shouldBe 0
    }
  }

  "a first run of a new-source target" should {
    "still create the dataset when a column mixes numbers and strings, or holds objects" in {
      Seq("mixed" -> Seq[Map[String, Any]](Map("c" -> 1), Map("c" -> "two")), "objects" -> Seq[Map[String, Any]](Map("c" -> Map("k" -> "v")))).foreach {
        case (name, rows) =>
          val stepId = newSourceStep(name)
          val write  = PendingWrite(stepId.value, UpsertSourceConfig(UpsertTarget.NewSource(name), UpsertMode.Append), rows)
          await(dataSourceRepo.applyWriteBacks(owner, Vector(write), stepRepo, maxRows = 500)) shouldBe Right(())
          datasetsNamed(name) shouldBe 1
      }
    }
  }
}
