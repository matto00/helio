package com.helio.services.sources

import com.helio.domain.model._
import com.helio.domain.util.Clock
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.{ConnectorCompletionTokenRepository, ConnectorRepository}
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._
import java.security.SecureRandom
import java.time.{Duration, Instant}
import java.util.{Base64, UUID}
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** Shared fixtures and DB lifecycle of [[ConnectorCompletionServiceSpec]] (HEL-1975: moved out of the spec's class body,
 *  verbatim apart from `private` -> `protected`). */
trait ConnectorCompletionServiceSupport extends BeforeAndAfterAll { this: AnyWordSpec with Matchers =>

  protected implicit val ec: ExecutionContext = ExecutionContext.global

  protected var embeddedPostgres: EmbeddedPostgres = _
  protected var db: JdbcBackend.Database           = _
  protected var ctx: DbContext                     = _
  protected var connectorRepo: ConnectorRepository = _
  protected var tokenRepo: ConnectorCompletionTokenRepository = _
  protected var service: ConnectorCompletionService = _

  protected def randomKeyB64(): String = {
    val bytes = new Array[Byte](32)
    new SecureRandom().nextBytes(bytes)
    Base64.getEncoder.encodeToString(bytes)
  }

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load()
      .migrate()
    db  = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    ctx = new DbContext(db, db)
    val encryptedBackend = new EncryptedSecretBackend(new EnvMasterKeyProvider(
      Map("CONNECTOR_MASTER_KEY" -> randomKeyB64(), "CONNECTOR_MASTER_KEY_ID" -> "completion-service-spec-key")
    ))
    val credRepo = new ConnectorCredentialRepository(ctx, encryptedBackend)
    connectorRepo = new ConnectorRepository(ctx, credRepo)
    tokenRepo     = new ConnectorCompletionTokenRepository(ctx)
    service       = new ConnectorCompletionService(connectorRepo, tokenRepo, defaultExpiry = Duration.ofMinutes(60))
  }

  override def afterAll(): Unit = {
    db.close()
    embeddedPostgres.close()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 10.seconds)

  /** Expiry is driven by advancing this clock, never by sleeping: the service and the repository
   *  share one instance so the `consume` SQL predicate observes the same "now" as the mint. It
   *  starts at the real time so persisted timestamps stay realistic, and tests advance well past
   *  the expiry because Postgres stores microseconds while `Instant.now()` can carry more. */
  protected final class FakeClock(start: Instant = Instant.now()) extends Clock {
    @volatile private var current: Instant = start
    override def now(): Instant = current
    def advance(by: Duration): Unit = current = current.plus(by)
  }

  protected val shortExpiry = Duration.ofMillis(50)
  protected val pastExpiry  = Duration.ofSeconds(5)

  protected def fakeClockServices(clock: FakeClock): (ConnectorCompletionTokenRepository, ConnectorCompletionService) = {
    val repo = new ConnectorCompletionTokenRepository(ctx, clock)
    (repo, new ConnectorCompletionService(connectorRepo, repo, defaultExpiry = shortExpiry, clock = clock))
  }

  protected def freshUser(label: String): AuthenticatedUser = {
    val id = UUID.randomUUID().toString
    await(ctx.withSystemContext(
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($id::uuid, ${s"$id-$label@completion-service-spec.test"}, now())"""
    ))
    AuthenticatedUser(UserId(id))
  }

}
