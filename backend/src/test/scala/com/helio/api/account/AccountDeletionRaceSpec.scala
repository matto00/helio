package com.helio.api.account

import com.helio.domain.model._
import com.helio.infrastructure.persistence.account.AccountClosedException
import com.helio.infrastructure.persistence.auth.{ConnectorCredentialRepository, EmailLinkTokenRepository, MfaRepository, ResourcePermissionRepository, UserRepository}
import com.helio.infrastructure.persistence.sharing.ShareTokenRepository
import com.helio.infrastructure.persistence.sources.{ConnectorCompletionTokenRepository, ConnectorRepository}
import com.helio.services.ServiceError
import com.helio.services.auth.{EmailLinkPurpose, EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.services.sources.ConnectorCompletionService
import com.helio.testsupport.AccountDeletionHarness
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import slick.jdbc.PostgresProfile.api._

import java.time.Instant
import java.util.UUID
import scala.concurrent.Future

/** HEL-562 D4: a writer that was already in progress when the deletion request took the user row waits for it and then writes
 *  nothing. Each case holds the row as the request does, starts the writer, waits until it is blocked, and only then closes
 *  the account, so a writer without the guard (or one that checked before waiting) is seen to write. */
class AccountDeletionRaceSpec extends AccountDeletionHarness {

  private def whileClosing[A](userId: String)(writer: => Future[A]): Future[A] = {
    val request = superDb.source.createConnection()
    request.setAutoCommit(false)
    val statement = request.createStatement()
    statement.execute(s"SELECT 1 FROM users WHERE id = '$userId' FOR UPDATE")
    val started  = writer
    val deadline = System.nanoTime() + 5000000000L
    while (!started.isCompleted && count("pg_stat_activity WHERE wait_event_type = 'Lock'") == 0 && System.nanoTime() < deadline) Thread.sleep(20)
    statement.execute(s"UPDATE users SET email = 'deleted-${UUID.randomUUID()}@deleted.invalid', password_hash = NULL, google_id = NULL, avatar_url = NULL, deletion_requested_at = now() WHERE id = '$userId'")
    request.commit(); request.close()
    started
  }

  private def refused[A](writer: Future[A]): Unit = {
    an[AccountClosedException] should be thrownBy await(writer)
    ()
  }

  private def session(userId: String) = UserSession(UUID.randomUUID().toString, UserId(userId), Instant.now(), Instant.now().plusSeconds(60))

  private def seedDashboard(owner: String): String = {
    val id = UUID.randomUUID().toString
    text(s"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id)
             VALUES ('$id', 'd', '$owner', now(), now(), '{}', '{}', '$owner') RETURNING id""")
    id
  }

  private def grant(dashboard: String, grantee: String) =
    ResourcePermission("dashboard", dashboard, Some(UserId(grantee)), Role.Viewer, Instant.now())

  "A write in progress when the account asks to be deleted" should {

    "make no session" in {
      val user = register("race-session")
      refused(whileClosing(user.id)(new UserRepository(superDb).createSession(session(user.id))))
      count(s"user_sessions WHERE user_id = '${user.id}'") shouldBe 1
    }

    "make no second-factor challenge, and no session from one" in {
      val user = register("race-mfa")
      val repo = new MfaRepository(superDb)
      val challenge = MfaLoginChallenge(UserId(user.id), "challenge-token", 0, Instant.now(), Instant.now().plusSeconds(60))
      await(repo.createChallenge(challenge.copy(token = "earlier")))

      await(whileClosing(user.id)(repo.exchangeChallengeForSession("earlier", session(user.id)))) shouldBe false
      refused(repo.createChallenge(challenge))
      count(s"mfa_login_challenges WHERE user_id = '${user.id}'") shouldBe 0
    }

    "give the blanked row none of its old Google values back" in {
      val user = register("race-google")
      val repo = new UserRepository(superDb)
      val found = await(repo.findById(UserId(user.id))).get
      await(whileClosing(user.id)(repo.updateReturningGoogleUser(found, Some("https://picture"), ownerEligible = true, markVerified = true)))
      text(s"SELECT coalesce(avatar_url, '-') || ' ' || tier || ' ' || coalesce(email_verified_at::text, '-') FROM users WHERE id = '${user.id}'") shouldBe
        Vector("- free -")
    }

    "make no share link" in {
      val user = register("race-link")
      val token = ShareToken(ShareTokenId(UUID.randomUUID().toString), DashboardId(seedDashboard(user.id)), UserId(user.id), "h-race", None, None, Instant.now())
      refused(whileClosing(user.id)(new ShareTokenRepository(ctx).insert(token)))
      count(s"share_tokens WHERE user_id = '${user.id}'") shouldBe 0
    }

    "make no sharing grant, from the closing account or to it" in {
      val closing = register("race-grantee")
      val other   = register("race-granter")
      val repo    = new ResourcePermissionRepository(ctx)
      refused(whileClosing(closing.id)(repo.insert(grant(seedDashboard(other.id), closing.id))))
      refused(repo.insert(grant(seedDashboard(closing.id), other.id)))
      count(s"resource_permissions WHERE grantee_id IN ('${closing.id}', '${other.id}')") shouldBe 0
    }

    "mint no completion link for a pending connector" in {
      implicit val typed: ActorSystem[Nothing] = system.toTyped
      val user      = register("race-completion")
      val connector = UUID.randomUUID().toString
      run(sqlu"""INSERT INTO connectors (id, owner_id, name, kind, base_url)
                 VALUES ($connector::uuid, ${user.id}::uuid, 'pending', 'rest_api', 'https://pending.example')""")
      val connectors = new ConnectorRepository(ctx, new ConnectorCredentialRepository(ctx, new EncryptedSecretBackend(new EnvMasterKeyProvider())))
      val service    = new ConnectorCompletionService(connectors, new ConnectorCompletionTokenRepository(ctx))
      await(whileClosing(user.id)(service.ownerRemint(ConnectorId(connector), AuthenticatedUser(UserId(user.id))))) shouldBe
        Left(ServiceError.NotFound("Connector not found"))
      count(s"connector_completion_tokens WHERE user_id = '${user.id}'") shouldBe 0
    }

    "issue no email link" in {
      val user = register("race-mail")
      run(sqlu"DELETE FROM email_link_tokens")
      val repo   = new EmailLinkTokenRepository(ctx)
      val limits = EmailLinkTokenRepository.IssueLimits(0, 5, 3600)
      await(whileClosing(user.id)(repo.issue(UserId(user.id), EmailLinkPurpose.ResetPassword, "h-mail", limits))) shouldBe EmailLinkTokenRepository.NoSuchUser
      count("email_link_tokens") shouldBe 0
    }
  }
}
