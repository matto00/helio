package com.helio.services.twitch

import com.helio.domain.model.UserId
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.twitch.{PreparedTwitchTokens, TwitchGrantRepository}
import com.helio.testsupport.twitch.TwitchFixture
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._

import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.Future
import scala.concurrent.duration._

/** HEL-2257 D5, D6: what happens when another instance moves the grant while a read is in the middle of it. */
class TwitchRaceSpec extends AnyWordSpec with Matchers with TwitchFixture {

  private def user                        = UserId(ownerA)
  private def read(p: TwitchTokenProvider) = p.access(user, 13.seconds.fromNow)

  private abstract class Repo(context: DbContext)
      extends TwitchGrantRepository(context, new ConnectorCredentialRepository(context, keyedBackend)(testEc))(testEc)

  private def storedAccessToken(): Option[String] = {
    val repo = grantRepo(ctx)
    await(repo.find(user).flatMap(g => repo.readToken(user, g.get.accessCredentialId.get))(testEc))
  }

  "reads waiting on the lease of a backend that died" should {
    "all succeed once it expires, with one refresh" in {
      connect()
      expireAccess()
      sql(sqlu"UPDATE twitch_grants SET refresh_lease_id = gen_random_uuid(), refresh_lease_until = now() + interval '2 seconds'")
      fake.tokenDelayMillis = 800
      val one = provider(grantRepo(newContext()))
      val two = provider(grantRepo(newContext()))
      val all = await(Future.sequence((1 to 8).map(i => read(if (i % 2 == 0) one else two))))
      all.map(_.fold(_.toString, _ => "token")) shouldBe Vector.fill(8)("token")
      fake.refreshCalls should have size 1
    }
  }

  "a store whose commit reply is lost" should {
    "recognise its own write: one refresh, no revoke, and the stored token is returned" in {
      connect()
      expireAccess()
      val attempts = new AtomicInteger(0)
      val repo = new Repo(newContext()) {
        override def storeRefreshed(u: UserId, startedFrom: UUID, tokens: PreparedTwitchTokens, expiresIn: Long): Future[Boolean] =
          super.storeRefreshed(u, startedFrom, tokens, expiresIn).flatMap { stored =>
            if (attempts.incrementAndGet() == 1) Future.failed(new RuntimeException("reply lost")) else Future.successful(stored)
          }(testEc)
      }
      val got = await(read(provider(repo)))
      attempts.get shouldBe 2
      fake.refreshCalls should have size 1
      fake.seenAt("/oauth2/revoke") shouldBe empty
      got.map(_.token).toOption shouldBe storedAccessToken()
      count("connector_credentials") shouldBe 2
    }
  }

  /** A validation of the old token is still out when another read stores a new generation. */
  private def refreshWhileChecking(): Future[Either[TwitchFailure, TwitchAccess]] = {
    fake.validateDelayMillis = 1500
    val checking = read(provider(grantRepo(newContext())))
    Thread.sleep(500)
    expireAccess()
    await(read(provider(grantRepo(newContext())))).isRight shouldBe true
    checking
  }

  "a validation answered after the grant got a new generation" should {
    "not expire the new access token on a late 401" in {
      connect()
      staleValidation()
      fake.killAccessTokens()
      val got = await(refreshWhileChecking())
      got.isRight shouldBe true
      fake.refreshCalls should have size 1
      sql(sql"SELECT (access_expires_at > now() + interval '1 hour')::text FROM twitch_grants".as[String].head) shouldBe "true"
    }

    "not write its login or its time on a late 200" in {
      connect()
      staleValidation()
      fake.validateDelayMillis = 1500
      val checking = read(provider(grantRepo(newContext())))
      Thread.sleep(500)
      expireAccess()
      await(read(provider(grantRepo(newContext())))).isRight shouldBe true
      sql(sqlu"UPDATE twitch_grants SET login = 'renamed_since', last_validated_at = now() - interval '10 minutes'")
      await(checking).isRight shouldBe true
      sql(sql"SELECT login FROM twitch_grants".as[String].head) shouldBe "renamed_since"
      sql(sql"SELECT (last_validated_at < now() - interval '9 minutes')::text FROM twitch_grants".as[String].head) shouldBe "true"
    }
  }

  "a credential row that vanishes between reading the grant and decrypting it" should {
    def vanishingOnce(): TwitchGrantRepository = {
      val first = new AtomicInteger(0)
      new Repo(newContext()) {
        override def readToken(u: UserId, id: UUID): Future[Option[String]] =
          if (first.getAndIncrement() == 0) Future.successful(None) else super.readToken(u, id)
      }
    }

    "make a refresh read the grant again" in {
      connect()
      expireAccess()
      await(read(provider(vanishingOnce()))).isRight shouldBe true
    }

    "make a validation read the grant again" in {
      connect()
      staleValidation()
      await(read(provider(vanishingOnce()))).isRight shouldBe true
    }
  }
}
