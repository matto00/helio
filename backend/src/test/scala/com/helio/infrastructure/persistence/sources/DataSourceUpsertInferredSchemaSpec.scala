package com.helio.infrastructure.persistence.sources

import com.helio.api.protocols.sources.DataSourceConfigCodec
import com.helio.domain.engine.SchemaField
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.StoredColumns
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.concurrent.Eventually
import org.scalatest.matchers.should.Matchers
import org.scalatest.time.{Millis, Seconds, Span}
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.{JdbcBackend, PostgresProfile}

import java.time.Instant
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-2215 D7: a save answers from the vector it wrote. `upsertInferredSchema` reads the row back without the stored column, so the
 *  (possibly 29 MB) column is not parsed again, and every other field still comes from the database. */
class DataSourceUpsertInferredSchemaSpec extends AnyWordSpec with Matchers with Eventually with BeforeAndAfterAll {

  private implicit val ec: ExecutionContext = ExecutionContext.global
  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(10, Seconds), Span(20, Millis))

  private var pg: EmbeddedPostgres = _
  private var db: JdbcBackend.Database = _
  private var repo: DataSourceRepository = _

  private val ownerId = UserId(UUID.randomUUID().toString)
  private val user    = AuthenticatedUser(ownerId)

  override def beforeAll(): Unit = {
    pg = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(pg.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    db   = JdbcBackend.Database.forDataSource(pg.getPostgresDatabase, Some(10))
    repo = new DataSourceRepository(new DbContext(db, db))
    import PostgresProfile.api._
    await(db.run(sqlu"INSERT INTO users (id, email, created_at) VALUES (${ownerId.value}::uuid, ${s"${ownerId.value}@test.local"}, now()) ON CONFLICT DO NOTHING"))
  }

  override def afterAll(): Unit = { db.close(); pg.close() }

  private def await[T](f: Future[T]): T = Await.result(f, 30.seconds)

  private def seed(): DataSource = {
    val now = Instant.now().minusSeconds(60)
    await(repo.insert(RestSource(DataSourceId(UUID.randomUUID().toString), "S", ownerId, now, now, RestApiConfig(connectorId = "c", endpoint = "/e"), Some("t")), user))
  }

  private val schema = Vector(SchemaField("a", "string"), SchemaField("b.c", "integer"), SchemaField("d \"q\" é", "boolean"))

  private def stored(ds: DataSource, at: Instant): DataSource =
    await(repo.upsertInferredSchema(ds, schema, at, user)) match {
      case ColumnsWrite.Stored(source) => source
      case unexpected                  => fail(s"expected Stored, got $unexpected")
    }

  private def blockedBy(pid: Int): Int = {
    import PostgresProfile.api._
    await(db.run(sql"SELECT count(*) FROM pg_stat_activity WHERE #$pid = ANY(pg_blocking_pids(pid))".as[Int])).head
  }

  "upsertInferredSchema" should {
    "answer with the very vector it wrote" in {
      stored(seed(), Instant.now()).inferredSchema should be theSameInstanceAs schema
    }

    "answer with a source equal to a full read of the saved row, and keep taking every other field from the database" in {
      val ds      = seed()
      val at      = Instant.now()
      val updated = stored(ds, at)
      // HEL-2239 D1: the row read carries no list, so the full read is the row plus the column.
      updated shouldBe await(StoredColumns.attach(repo, await(repo.findByIdInternal(ds.id)))).get
      updated.updatedAt.toEpochMilli shouldBe at.toEpochMilli
      updated.name shouldBe "S"
      updated.tag shouldBe Some("t")
    }

    "answer None for a source the caller cannot write" in {
      val absent = seed().asInstanceOf[RestSource].copy(id = DataSourceId(UUID.randomUUID().toString))
      await(repo.upsertInferredSchema(absent, schema, Instant.now(), user)) shouldBe ColumnsWrite.NotFound
    }

    "wait for an edit another connection has not committed, then write nothing" in {
      val ds     = seed()
      val edited = DataSourceConfigCodec.encodeRest(RestApiConfig(connectorId = "c", endpoint = "/edited"))
      val other  = pg.getPostgresDatabase.getConnection
      try {
        other.setAutoCommit(false)
        val update = other.prepareStatement("UPDATE data_sources SET config = ? WHERE id = ?")
        update.setString(1, edited)
        update.setString(2, ds.id.value)
        update.executeUpdate() shouldBe 1
        val holder = {
          val rs = other.createStatement().executeQuery("SELECT pg_backend_pid()")
          rs.next()
          rs.getInt(1)
        }

        val late = repo.upsertInferredSchema(ds, schema, Instant.now(), user)
        eventually(blockedBy(holder) shouldBe 1)
        late.isCompleted shouldBe false
        other.commit()

        await(late) match {
          case ColumnsWrite.SettingsChanged(current) => current.asInstanceOf[RestSource].config.endpoint shouldBe "/edited"
          case unexpected                            => fail(s"expected SettingsChanged, got $unexpected")
        }
        await(StoredColumns.of(repo, ds.id)) shouldBe empty
      } finally other.close()
    }
  }
}
