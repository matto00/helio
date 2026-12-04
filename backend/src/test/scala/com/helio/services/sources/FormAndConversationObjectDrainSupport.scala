package com.helio.services.sources

import com.helio.domain.util.Clock
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.sources.StoredObjectDeletionRepository
import com.helio.infrastructure.storage.{FileSystem, ListPage, LocalFileSystem}
import com.helio.testkit.{TempDirectorySupport, VerifiedEmbeddedPostgres}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.{JdbcBackend, PostgresProfile}
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** Shared fixtures and setup of [[FormAndConversationObjectDrainSpec]] (HEL-1975: moved out of the spec's class body,
 *  verbatim apart from `private` -> `protected`). */
trait FormAndConversationObjectDrainSupport extends BeforeAndAfterAll { this: AnyWordSpec with Matchers with TempDirectorySupport =>

  import PostgresProfile.api._
  protected implicit val ec: ExecutionContext = ExecutionContext.global

  protected final class OffsetClock extends Clock {
    @volatile var offsetSeconds: Long = 0L
    def now(): Instant                = Instant.now().plusSeconds(offsetSeconds)
  }

  protected final class FlakyFileSystem(delegate: FileSystem) extends FileSystem {
    @volatile var failDelete = false
    def write(path: String, bytes: Array[Byte]): Future[Unit]                         = delegate.write(path, bytes)
    def read(path: String): Future[Array[Byte]]                                       = delegate.read(path)
    def exists(path: String): Future[Boolean]                                         = delegate.exists(path)
    def list(prefix: String, cursor: Option[String], pageSize: Int): Future[ListPage] = delegate.list(prefix, cursor, pageSize)
    def delete(path: String): Future[Unit] =
      if (failDelete) Future.failed(new IllegalStateException("boom: file delete")) else delegate.delete(path)
  }

  protected var embeddedPostgres: EmbeddedPostgres = _
  protected var db: JdbcBackend.Database           = _
  protected var root: Path                         = _
  protected var fs: FlakyFileSystem                = _
  protected var repo: StoredObjectDeletionRepository = _
  protected var service: StoredObjectDeletionService = _
  protected val clock = new OffsetClock

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load().migrate()
    db      = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    root    = newTempDir("helio-hel1530-drain")
    fs      = new FlakyFileSystem(new LocalFileSystem(root))
    repo    = new StoredObjectDeletionRepository(new DbContext(db, db))
    service = new StoredObjectDeletionService(repo, fs, clock)
  }

  override def afterAll(): Unit = {
    db.close(); embeddedPostgres.close(); super.afterAll()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 20.seconds)
  protected def sql(a: DBIO[_]): Unit     = { await(db.run(a)); () }
  protected def pass(): Int               = await(service.runPass())

  protected def newUser(): String = {
    val id = UUID.randomUUID().toString
    sql(sqlu"""INSERT INTO users (id, email) VALUES ($id::uuid, ${s"$id@example.test"})""")
    id
  }

  protected def object_(key: String): String  = { await(fs.write(key, "x".getBytes(StandardCharsets.UTF_8))); key }
  protected def present(key: String): Boolean = Files.exists(root.resolve(key))

  protected def image(owner: String, key: String): String = {
    val id = UUID.randomUUID().toString
    sql(sqlu"""INSERT INTO image_uploads (id, owner_id, storage_key, mime_type, filename, size_bytes)
               VALUES ($id, $owner::uuid, $key, 'image/png', 'a.png', 1)""")
    id
  }

  protected def dataset(owner: String): String = {
    val id = UUID.randomUUID().toString
    sql(sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
               VALUES ($id, 'ds', 'dataset', '{}'::jsonb, $owner::uuid, now(), now())""")
    id
  }

  protected var seq = 0L
  protected def row(source: String, json: String): String = {
    val id = UUID.randomUUID().toString
    seq += 1
    val s = seq
    sql(sqlu"""INSERT INTO dataset_rows (id, data_source_id, seq, data, created_at, updated_at)
               VALUES ($id, $source, $s, $json::jsonb, now(), now())""")
    id
  }

  protected def conversation(owner: String): (String, String) = {
    val id  = UUID.randomUUID().toString
    val key = object_(s"assistant-conversations/$owner/$id.json")
    sql(sqlu"""INSERT INTO assistant_conversations (id, owner_id, title, gcs_body_ref) VALUES ($id, $owner::uuid, 't', $key)""")
    (id, key)
  }

  protected def formKey(): String = s"form-uploads/${UUID.randomUUID()}.pdf"
  protected def freshImageKey(): String = s"images/${UUID.randomUUID()}.png"
  protected def cell(key: String): String = s"""[1, {"storageKey":"$key","mimeType":"application/pdf","filename":"a.pdf","sizeBytes":1}]"""

  /** `(attempts, claimed_at = infinity, not_before IS NOT NULL, lease_until IS NOT NULL)` of every queue row of `key`. */
  protected def queued(key: String): Vector[(Int, Boolean, Boolean, Boolean)] =
    await(db.run(sql"""SELECT attempts, claimed_at = 'infinity', not_before IS NOT NULL, lease_until IS NOT NULL
                       FROM stored_object_deletions WHERE storage_key = $key""".as[(Int, Boolean, Boolean, Boolean)])).toVector

  protected def notBefore(key: String): Instant =
    await(db.run(sql"SELECT not_before FROM stored_object_deletions WHERE storage_key = $key".as[Timestamp])).head.toInstant

  protected def withOffset[T](seconds: Long)(body: => T): T = {
    clock.offsetSeconds = seconds
    try body finally clock.offsetSeconds = 0L
  }

}
