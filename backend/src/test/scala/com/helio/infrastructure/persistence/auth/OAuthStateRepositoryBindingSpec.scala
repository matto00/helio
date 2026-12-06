package com.helio.infrastructure.persistence.auth

import com.helio.infrastructure.persistence.DbContext
import com.helio.testkit.VerifiedEmbeddedPostgres
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._

import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-1857 task 1.4: the binding is part of the single consuming statement. A wrong binding deletes nothing (the legitimate
 *  browser's state stays usable), the right binding returns the PKCE verifier exactly once, and a pre-migration row (no
 *  binding, no verifier) is never consumable. */
class OAuthStateRepositoryBindingSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private implicit val ec: ExecutionContext = ExecutionContext.global

  private var embeddedPostgres: EmbeddedPostgres = _
  private var db: JdbcBackend.Database           = _
  private var repo: OAuthStateRepository         = _

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration").load().migrate()
    db   = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(5))
    repo = new OAuthStateRepository(new DbContext(db, db))
  }

  override def afterAll(): Unit = {
    db.close()
    embeddedPostgres.close()
    super.afterAll()
  }

  private def await[T](f: Future[T]): T = Await.result(f, 5.seconds)

  private def rowCount(state: String): Int = await(db.run(sql"SELECT count(*) FROM oauth_states WHERE state = $state".as[Int].head))

  "validateAndConsume with a binding" should {
    "return the stored verifier exactly once for the right binding" in {
      val issued = await(repo.issue())
      issued.codeVerifier.length shouldBe 43
      issued.bindingNonce.length should be >= 22
      await(repo.validateAndConsume(issued.state, issued.bindingNonce)) shouldBe Some(issued.codeVerifier)
      await(repo.validateAndConsume(issued.state, issued.bindingNonce)) shouldBe None
    }

    "delete nothing for a wrong binding, leaving the state usable by the right one" in {
      val issued = await(repo.issue())
      val other  = await(repo.issue())
      await(repo.validateAndConsume(issued.state, other.bindingNonce)) shouldBe None
      await(repo.validateAndConsume(issued.state, "not-a-nonce")) shouldBe None
      rowCount(issued.state) shouldBe 1
      await(repo.validateAndConsume(issued.state, issued.bindingNonce)) shouldBe Some(issued.codeVerifier)
    }

    "store only a hash of the nonce, never the nonce" in {
      val issued = await(repo.issue())
      val hash   = await(db.run(sql"SELECT binding_hash FROM oauth_states WHERE state = ${issued.state}".as[String].head))
      hash should not be issued.bindingNonce
      hash.length shouldBe 64
    }

    "refuse a legacy row with no binding or verifier for any binding, and leave it for expiry" in {
      val state = "legacy-state-without-binding"
      await(db.run(sqlu"INSERT INTO oauth_states (state, expires_at) VALUES ($state, now() + interval '5 minutes')"))
      await(repo.validateAndConsume(state, "")) shouldBe None
      await(repo.validateAndConsume(state, "anything")) shouldBe None
      rowCount(state) shouldBe 1
    }

    "map a row with a binding but no verifier to None, never Some(null)" in {
      val issued = await(repo.issue())
      await(db.run(sqlu"UPDATE oauth_states SET code_verifier = NULL WHERE state = ${issued.state}"))
      await(repo.validateAndConsume(issued.state, issued.bindingNonce)) shouldBe None
    }
  }
}
