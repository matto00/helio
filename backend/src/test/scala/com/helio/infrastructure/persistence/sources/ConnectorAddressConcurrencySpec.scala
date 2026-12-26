package com.helio.infrastructure.persistence.sources

import com.helio.api.protocols.sources.UpdateConnectorRequest
import com.helio.domain.model._
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.services.ServiceError
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.services.sources.ConnectorEntityService
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._

import java.net.InetAddress
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, Future}
import scala.util.Success

/** HEL-2274: a move is decided on the locked row. A separate superuser connection holds the row lock, so each overlap is exact:
 *  the request under test has read the row, is waiting for the lock, and only then sees the other writer's change. */
class ConnectorAddressConcurrencySpec extends AnyWordSpec with Matchers with ConnectorRepositorySupport {

  private val Home = "https://api.example.test"
  private val Away = "https://other.example.test"

  private def service(r: ConnectorRepository = repo) =
    new ConnectorEntityService(r, resolveHost = _ => Success(Array(InetAddress.getByName("93.184.216.34"))))

  private def create(user: AuthenticatedUser): Connector =
    await(repo.create(user.id, "conn", DataSourceKind.RestApi, Home, """{"authType":"bearer"}""", "made-up-stored-value", "cred"))

  private def stored(c: Connector, user: AuthenticatedUser): Connector = await(repo.findByIdOwned(c.id, user)).get

  private def awaitLockWaiter(): Boolean = {
    val probe = embeddedPostgres.getPostgresDatabase.getConnection
    try {
      val stmt     = probe.prepareStatement("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND query ~* 'connectors'")
      val deadline = System.nanoTime() + 10.seconds.toNanos
      var blocked  = false
      while (!blocked && System.nanoTime() < deadline) {
        val rs = stmt.executeQuery()
        rs.next()
        blocked = rs.getInt(1) >= 1
        rs.close()
        if (!blocked) Thread.onSpinWait()
      }
      blocked
    } finally probe.close()
  }

  /** Runs `request` while another transaction holds the row and moves the Connector to `Away` with a new credential. */
  private def overlappingMove[T](c: Connector, user: AuthenticatedUser)(request: => Future[T]): (T, ConnectorCredentialId) = {
    val moved  = await(credentialRepo.create(user.id, "moved", "made-up-moved-value")).id
    val holder = embeddedPostgres.getPostgresDatabase.getConnection
    try {
      holder.setAutoCommit(false)
      val update = holder.prepareStatement("UPDATE connectors SET base_url = ?, credential_id = ?::uuid WHERE id = ?::uuid")
      update.setString(1, Away)
      update.setString(2, moved.value)
      update.setString(3, c.id.value)
      update.executeUpdate()
      val pending = request
      withClue("the request never waited for the row lock: ")(awaitLockWaiter() shouldBe true)
      holder.commit()
      (Await.result(pending, 10.seconds), moved)
    } finally holder.close()
  }

  "a rename that overlaps a move" should {
    "leave the new name, the new address and the credential entered for it" in {
      val user = AuthenticatedUser(freshUser())
      val c    = create(user)
      val (result, moved) = overlappingMove(c, user)(service().update(c.id, UpdateConnectorRequest(Some("renamed"), None, None), user))
      result.isRight shouldBe true
      val now = stored(c, user)
      now.name shouldBe "renamed"
      now.baseUrl shouldBe Away
      now.credentialId shouldBe Some(moved)
    }
  }

  "a path change that overlaps a move" should {
    "be decided against the address now stored" in {
      val user = AuthenticatedUser(freshUser())
      val c    = create(user)
      val (result, moved) = overlappingMove(c, user)(service().update(c.id, UpdateConnectorRequest(None, Some(s"$Home/v2"), None), user))
      result.left.toOption.get shouldBe a[ServiceError.BadRequest]
      stored(c, user).baseUrl shouldBe Away
      stored(c, user).credentialId shouldBe Some(moved)
    }
  }

  "a rotation that overlaps a move" should {
    "answer a conflict and not bind the credential to the new address" in {
      val user = AuthenticatedUser(freshUser())
      val c    = create(user)
      val (result, moved) = overlappingMove(c, user)(service().rotateCredential(c.id, "made-up-next-value", user, expectedBaseUrl = Some(Home)))
      result.left.toOption.get shouldBe a[ServiceError.Conflict]
      stored(c, user).credentialId shouldBe Some(moved)
      await(credentialRepo.list(user.id)).map(_.id).toSet shouldBe Set(moved, c.credentialId.get)
    }

    "answer a conflict when it names only a new path on the address it was read at" in {
      val user = AuthenticatedUser(freshUser())
      val c    = create(user)
      val (result, moved) = overlappingMove(c, user)(service().rotateCredential(c.id, "made-up-next-value", user, Some(s"$Home/v2")))
      result.left.toOption.get shouldBe a[ServiceError.Conflict]
      stored(c, user).baseUrl shouldBe Away
      stored(c, user).credentialId shouldBe Some(moved)
    }
  }

  "a read made before a move" should {
    "be left with the old address and a credential that no longer resolves" in {
      val user   = AuthenticatedUser(freshUser())
      val c      = create(user)
      val before = stored(c, user)
      await(service().rotateCredential(c.id, "made-up-next-value", user, Some(Away))).isRight shouldBe true
      before.baseUrl shouldBe Home
      await(credentialRepo.decryptForUse(before.credentialId.get, user.id)) shouldBe None
      stored(c, user).baseUrl shouldBe Away
      await(credentialRepo.decryptForUse(stored(c, user).credentialId.get, user.id)) shouldBe Some("made-up-next-value")
    }
  }

  "a move that fails while writing" should {
    "keep the old address and the old, still resolvable credential" in {
      val failing = new ConnectorCredentialRepository(ctx, new EncryptedSecretBackend(new EnvMasterKeyProvider(testEnv))) {
        override def deleteAction(id: ConnectorCredentialId): DBIO[Int] =
          super.deleteAction(id).flatMap(_ => DBIO.failed(new RuntimeException("simulated failure after the delete")))
      }
      val user = AuthenticatedUser(freshUser())
      val c    = create(user)
      a[RuntimeException] should be thrownBy
        await(service(new ConnectorRepository(ctx, failing)).rotateCredential(c.id, "made-up-next-value", user, Some(Away)))
      stored(c, user).baseUrl shouldBe Home
      stored(c, user).credentialId shouldBe c.credentialId
      await(credentialRepo.list(user.id)).map(_.id) shouldBe Seq(c.credentialId.get)
      await(credentialRepo.decryptForUse(c.credentialId.get, user.id)) shouldBe Some("made-up-stored-value")
    }
  }
}
