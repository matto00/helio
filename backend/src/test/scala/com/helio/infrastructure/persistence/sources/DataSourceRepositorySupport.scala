package com.helio.infrastructure.persistence.sources

import com.helio.testsupport.UserSeeding
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.domain.engine.SchemaField
import com.helio.domain.model._
import spray.json.DefaultJsonProtocol._
import spray.json._
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend

import java.time.Instant
import java.util.UUID
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.concurrent.duration.DurationInt

trait DataSourceRepositorySupport extends BeforeAndAfterAll { this: AnyWordSpec with Matchers =>


  implicit val ec: ExecutionContext = ExecutionContext.global

  protected var embeddedPostgres: EmbeddedPostgres = _
  protected var db: JdbcBackend.Database           = _
  protected var repo: DataSourceRepository         = _

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))

    Flyway
      .configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load()
      .migrate()

    db   = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    repo = new DataSourceRepository(new DbContext(db, db))

    // HEL-1347: data_sources.owner_id is a real foreign key to users now, so the owners must exist.
    UserSeeding.seedUsers(db, owner1, owner2)
  }

  override def afterAll(): Unit = {
    db.close()
    embeddedPostgres.close()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 5.seconds)

  protected def cleanDb(): Unit = {
    import slick.jdbc.PostgresProfile.api._
    await(db.run(sqlu"DELETE FROM data_sources"))
  }

  protected val owner1 = UserId(UUID.randomUUID().toString)
  protected val owner2 = UserId(UUID.randomUUID().toString)
  protected val user1  = AuthenticatedUser(owner1)
  protected val user2  = AuthenticatedUser(owner2)


  protected def newDatasetSource(name: String, declared: Vector[DatasetFieldDeclaration], rows: Vector[Vector[JsValue]]): DataSourceId = {
    val now    = Instant.now()
    val source = DatasetSource(DataSourceId(UUID.randomUUID().toString), name, owner1, now, now)
    val schema = declared.map(f => SchemaField(f.name, DataFieldType.asString(f.fieldType)))
    await(repo.insertDatasetSource(source, declared, rows, schema, user1))
    source.id
  }
}
