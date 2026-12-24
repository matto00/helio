package com.helio.infrastructure.persistence.sources

import com.helio.domain.engine.SchemaField
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.StoredColumns
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.{JdbcBackend, PostgresProfile}

import java.time.Instant
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-2215 D7: a save answers from the vector it wrote. `upsertInferredSchema` reads the row back without the stored column, so the
 *  (possibly 29 MB) column is not parsed again, and every other field still comes from the database. */
class DataSourceUpsertInferredSchemaSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private implicit val ec: ExecutionContext = ExecutionContext.global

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

  "upsertInferredSchema" should {
    "answer with the very vector it wrote" in {
      val ds      = seed()
      val updated = await(repo.upsertInferredSchema(ds.id, schema, Instant.now(), user)).get
      updated.inferredSchema should be theSameInstanceAs schema
    }

    "answer with a source equal to a full read of the saved row, and keep taking every other field from the database" in {
      val ds      = seed()
      val at      = Instant.now()
      val updated = await(repo.upsertInferredSchema(ds.id, schema, at, user)).get
      // HEL-2239 D1: the row read carries no list, so the full read is the row plus the column.
      updated shouldBe await(StoredColumns.attach(repo, await(repo.findByIdInternal(ds.id)))).get
      updated.updatedAt.toEpochMilli shouldBe at.toEpochMilli
      updated.name shouldBe "S"
      updated.tag shouldBe Some("t")
    }

    "answer None for a source the caller cannot write" in {
      await(repo.upsertInferredSchema(DataSourceId(UUID.randomUUID().toString), schema, Instant.now(), user)) shouldBe None
    }
  }
}
