package com.helio.infrastructure.persistence.sources

import com.helio.domain.model._
import com.helio.infrastructure.persistence.auth.{ConnectorCredentialEncryptionFailed, ConnectorCredentialRepository}
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.server.Directives._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._

import java.time.Instant
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.Await

/** Part of the split of `ConnectorRepositorySpec`: see ConnectorRepositorySpec for the shared setup and rationale. */
class ConnectorRepositoryRotationSpec extends AnyWordSpec with Matchers with ConnectorRepositorySupport {



  /** Give-up bound only (C6): the wait ends as soon as the delete is seen lock-waiting. */
  private val RotationBlockedStateWaitDeadline = 10.seconds

  /** True once some backend is waiting on a lock while running the `connector_credentials` delete. */
  private def awaitDeleteBlockedOnLock(): Boolean = {
    val probe = embeddedPostgres.getPostgresDatabase.getConnection
    try {
      val stmt = probe.prepareStatement(
        """SELECT count(*) FROM pg_stat_activity
          |WHERE wait_event_type = 'Lock' AND query ~* 'delete\s+from\s+"?connector_credentials'""".stripMargin
      )
      val deadline = System.nanoTime() + RotationBlockedStateWaitDeadline.toNanos
      var blocked = false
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

  "rotateCredential" should {
    "replaces the plaintext resolvable via decryptForUse and makes the old credential id unresolvable" in {
      val owner     = freshUser()
      val connector = await(
        repo.create(owner, "Rotatable", DataSourceKind.RestApi, "https://rotate.example.com", "{}", "old-plaintext-value", "cred")
      )
      val oldCredentialId = connector.credentialId

      val user     = AuthenticatedUser(owner)
      val rotated  = await(repo.rotateCredential(connector.id, "new-plaintext-value", "rotated cred", user))
      rotated.isRight shouldBe true
      val updatedConnector = rotated.toOption.get

      updatedConnector.credentialId should not be oldCredentialId

      await(credentialRepo.decryptForUse(updatedConnector.credentialId.get, owner)) shouldBe Some("new-plaintext-value")
      await(credentialRepo.get(oldCredentialId.get, owner)) shouldBe None

      // The connectors row itself now points at the new credential id.
      val fetched = await(repo.findByIdOwned(connector.id, user))
      fetched shouldBe defined
      fetched.get.credentialId shouldBe updatedConnector.credentialId
    }

    // HEL-1338 D4: deterministic (not load-dependent) proof that rotation awaits the old
    // credential's delete. A separate superuser connection holds a row lock on the OLD
    // credential, so a DELETE of it cannot complete. Rotation must therefore NOT report
    // success until the lock is released; a fire-and-forget delete would let it return at once.
    "does not return success until the old credential is actually deleted (HEL-1338)" in {
      val owner     = freshUser()
      val connector = await(
        repo.create(owner, "Await-delete", DataSourceKind.RestApi, "https://await-delete.example.com", "{}", "old-secret", "cred")
      )
      val oldCredentialId = connector.credentialId.get
      val user            = AuthenticatedUser(owner)

      val holder = embeddedPostgres.getPostgresDatabase.getConnection
      var released = false
      def release(): Unit = if (!released) { released = true; holder.rollback(); holder.close() }
      try {
        holder.setAutoCommit(false)
        val lockStmt = holder.prepareStatement("SELECT 1 FROM connector_credentials WHERE id = ?::uuid FOR UPDATE")
        lockStmt.setString(1, oldCredentialId.value)
        lockStmt.executeQuery().close()
        lockStmt.close()

        val rotation = repo.rotateCredential(connector.id, "new-secret", "rotated", user)

        // HEL-1341 D5: first wait until the delete is GENUINELY blocked on the row lock, so the
        // pending-window below covers a blocked delete rather than pre-delete work. A state wait
        // (ends the moment the backend shows as Lock-waiting), bounded by a named give-up deadline.
        withClue("the old-credential delete never appeared blocked on a lock: ") {
          awaitDeleteBlockedOnLock() shouldBe true
        }

        // Bounded poll (not a bare sleep): rotation must stay pending for the whole window.
        val deadline = System.nanoTime() + 1500L * 1000000L
        while (System.nanoTime() < deadline && !rotation.isCompleted) Thread.sleep(25)
        withClue("rotation reported success while the old credential's delete was still blocked: ") {
          rotation.isCompleted shouldBe false
        }

        release()
        val rotated = Await.result(rotation, 10.seconds)
        rotated.isRight shouldBe true
        await(credentialRepo.get(oldCredentialId, owner)) shouldBe None
        await(credentialRepo.decryptForUse(oldCredentialId, owner)) shouldBe None
        await(credentialRepo.decryptForUse(rotated.toOption.get.credentialId.get, owner)) shouldBe Some("new-secret")
      } finally {
        release()
      }
    }

    // HEL-1338 D3: the old-credential delete is part of the rotation transaction, so when it
    // fails the whole rotation rolls back -- the Connector keeps its original (still decryptable)
    // credential and the freshly minted credential row does not survive.
    "rolls the whole rotation back when the old-credential delete fails (HEL-1338)" in {
      val failingCredentialRepo = new ConnectorCredentialRepository(
        ctx, new EncryptedSecretBackend(new EnvMasterKeyProvider(testEnv))
      ) {
        override def deleteAction(id: ConnectorCredentialId): DBIO[Int] =
          DBIO.failed(new RuntimeException("simulated old-credential delete failure"))
      }
      val failingRepo = new ConnectorRepository(ctx, failingCredentialRepo)

      val owner     = freshUser()
      val connector = await(
        repo.create(owner, "Rollback target", DataSourceKind.RestApi, "https://rollback.example.com", "{}", "original-secret", "cred")
      )
      val user = AuthenticatedUser(owner)

      val failure = the[RuntimeException] thrownBy
        await(failingRepo.rotateCredential(connector.id, "attempted-new-secret", "rotated", user))
      failure.getMessage should include("simulated old-credential delete failure")

      val fetched = await(repo.findByIdOwned(connector.id, user))
      fetched.get.credentialId shouldBe connector.credentialId
      await(credentialRepo.decryptForUse(connector.credentialId.get, owner)) shouldBe Some("original-secret")
      await(credentialRepo.list(owner)).map(_.id) shouldBe Seq(connector.credentialId.get)
    }

    "returns not-found for another user's Connector, performing no write" in {
      val ownerA = freshUser()
      val ownerB = freshUser()
      val connA  = await(repo.create(ownerA, "A's rotate target", DataSourceKind.RestApi, "https://a-rotate.example.com", "{}", "secret-a", "A cred"))

      val result = await(repo.rotateCredential(connA.id, "attempted-new-value", "cred", AuthenticatedUser(ownerB)))
      result shouldBe Left(ConnectorRotationNotFound)

      // Original credential still resolves under the true owner -- no partial write occurred.
      val stillOwned = await(repo.findByIdOwned(connA.id, AuthenticatedUser(ownerA)))
      stillOwned shouldBe defined
      stillOwned.get.credentialId shouldBe connA.credentialId
    }

    "fails closed with no partial write when no master key is configured" in {
      val backendNoKey = new EncryptedSecretBackend(new EnvMasterKeyProvider(Map.empty))
      val credentialRepoNoKey = new ConnectorCredentialRepository(ctx, backendNoKey)
      val repoNoKey = new ConnectorRepository(ctx, credentialRepoNoKey)

      val owner     = freshUser()
      val connector = await(
        repo.create(owner, "No-key rotate target", DataSourceKind.RestApi, "https://no-key.example.com", "{}", "original-secret", "cred")
      )
      val user = AuthenticatedUser(owner)

      a[ConnectorCredentialEncryptionFailed] should be thrownBy
        await(repoNoKey.rotateCredential(connector.id, "attempted-new-value", "cred", user))

      // No partial write: the connectors row still points at the original credential id, and
      // the original credential is still resolvable via the properly-keyed repo.
      val fetched = await(repo.findByIdOwned(connector.id, user))
      fetched shouldBe defined
      fetched.get.credentialId shouldBe connector.credentialId
      await(credentialRepo.decryptForUse(connector.credentialId.get, owner)) shouldBe Some("original-secret")
    }

    // HEL-824 task 2.6: proves a dependent source picks up rotation transparently -- the
    // pipeline-execution outbound-auth resolution path (findByIdInternal -> decryptForUse)
    // returns the NEW plaintext after rotation, with no re-pointing of the source itself.
    "a dependent rest_api source resolves the NEW plaintext via findByIdInternal + decryptForUse after rotation" in {
      val dsRepo    = new DataSourceRepository(ctx)
      val owner     = freshUser()
      val user      = AuthenticatedUser(owner)
      val connector = await(repo.create(
        ownerId = owner, name = "dep-rotate-conn", kind = "rest_api", baseUrl = "https://dep-rotate.test",
        config = "{}", credentialPlaintext = "before-rotation-secret", credentialName = "dep rotate cred"
      ))
      val source = RestSource(
        id        = DataSourceId(UUID.randomUUID().toString),
        name      = "dependent-source-rotation",
        ownerId   = owner,
        createdAt = Instant.now(),
        updatedAt = Instant.now(),
        config    = RestApiConfig(connectorId = connector.id.value, endpoint = "/data")
      )
      await(dsRepo.insert(source, user))

      await(repo.rotateCredential(connector.id, "after-rotation-secret", "rotated dep cred", user))

      // The pipeline-execution path never re-resolves the source -- it goes straight through
      // the Connector via findByIdInternal, unscoped by design (see that method's own doc).
      val resolvedConnector = await(repo.findByIdInternal(connector.id))
      resolvedConnector shouldBe defined

      val decrypted = await(credentialRepo.decryptForUse(resolvedConnector.get.credentialId.get, owner))
      decrypted shouldBe Some("after-rotation-secret")
    }
  }
}
