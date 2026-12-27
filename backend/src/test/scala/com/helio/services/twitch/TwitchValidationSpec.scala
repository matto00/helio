package com.helio.services.twitch

import com.helio.domain.model.{UserId, UserTier}
import com.helio.testsupport.twitch.{FakeReply, TwitchFixture}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._

import java.util.UUID
import scala.concurrent.Future
import scala.concurrent.duration._

/** HEL-2257 task 5.5: validation is claimed in the database, spread out, and never costs a grant on a network failure or 5xx. */
class TwitchValidationSpec extends AnyWordSpec with Matchers with TwitchFixture {

  private def user = UserId(ownerA)

  private def pass(tiers: Set[UserTier] = Set(UserTier.Owner)): TwitchValidationPass = {
    val repo = grantRepo(newContext())
    new TwitchValidationPass(repo, provider(repo), () => tiers)
  }

  private def read(p: TwitchTokenProvider) = p.access(user, 12.seconds.fromNow)

  /** `n` grants of fresh owner-tier users whose tokens the fake accepts, all due. */
  private def seedDue(n: Int): Unit = {
    connect()
    for (_ <- 1 until n) {
      val id = UUID.randomUUID().toString
      sql(sqlu"INSERT INTO users (id, email, created_at, tier) VALUES ($id::uuid, ${id + "@hel2257.test"}, now(), 'owner')")
      sql(sqlu"""INSERT INTO connector_credentials (id, user_id, name, key_id, wrapped_data_key, nonce_dek, ciphertext, nonce_value, created_at, updated_at)
                 SELECT gen_random_uuid(), $id::uuid, name, key_id, wrapped_data_key, nonce_dek, ciphertext, nonce_value, now(), now()
                 FROM connector_credentials WHERE user_id = $ownerA::uuid""")
      sql(sqlu"""INSERT INTO twitch_grants (user_id, twitch_user_id, login, scopes, refresh_credential_id, access_credential_id, access_expires_at, last_validated_at)
                 SELECT $id::uuid, twitch_user_id, login, scopes,
                   (SELECT id FROM connector_credentials WHERE user_id = $id::uuid AND name = 'twitch:refresh'),
                   (SELECT id FROM connector_credentials WHERE user_id = $id::uuid AND name = 'twitch:access'),
                   access_expires_at, now() FROM twitch_grants WHERE user_id = $ownerA::uuid""")
    }
    sql(sqlu"UPDATE twitch_grants SET last_validated_at = now() - interval '2 hours', validation_attempted_at = NULL")
    fake.requests.clear()
  }

  "the background pass" should {
    "validate each token exactly once across two instances with a slow Twitch" in {
      seedDue(12)
      fake.validateDelayMillis = 200
      val made = await(Future.sequence(Seq(pass().run(), pass().run())))
      made.sum shouldBe 12
      fake.validateCalls should have size 12
    }

    "drain a backlog of 120 at most 50 a pass" in {
      seedDue(120)
      val one = pass()
      await(one.run()) shouldBe 50
      fake.validateCalls should have size 50
      await(one.run()) shouldBe 50
      await(one.run()) shouldBe 20
      await(one.run()) shouldBe 0
      fake.validateCalls should have size 120
    }

    "skip expired tokens, fresh tokens and owners whose tier is off" in {
      seedDue(1)
      expireAccess()
      await(pass().run()) shouldBe 0
      sql(sqlu"UPDATE twitch_grants SET access_expires_at = now() + interval '1 hour'")
      await(pass(Set.empty).run()) shouldBe 0
      await(pass(Set(UserTier.Free)).run()) shouldBe 0
      fake.seen shouldBe empty
      await(pass().run()) shouldBe 1
      await(pass().run()) shouldBe 0
    }

    "make no query and no call with no Twitch settings, whatever the flag says" in {
      seedDue(1)
      val unconfigured = buildRoutes(twitch = TwitchSettings(secretBackend = Some(keyedBackend)))
      await(unconfigured.twitchValidationPass.run()) shouldBe 0
      fake.seen shouldBe empty
      sql(sql"SELECT count(*) FROM twitch_grants WHERE validation_attempted_at IS NOT NULL".as[Int].head) shouldBe 0
    }

    "keep the grant on a 5xx and try again later" in {
      seedDue(1)
      fake.validateOverride = Some(FakeReply(503, "{}"))
      await(pass().run()) shouldBe 1
      reconnectNeeded() shouldBe false
      await(pass().run()) shouldBe 0
      sql(sqlu"UPDATE twitch_grants SET validation_attempted_at = now() - interval '6 minutes'")
      fake.validateOverride = None
      await(pass().run()) shouldBe 1
      sql(sql"SELECT (last_validated_at > now() - interval '1 minute')::text FROM twitch_grants".as[String].head) shouldBe "true"
    }

    "refresh once when Twitch refuses the token" in {
      seedDue(1)
      fake.killAccessTokens()
      await(pass().run()) shouldBe 1
      fake.refreshCalls should have size 1
      reconnectNeeded() shouldBe false
    }
  }

  "a read of a token last validated over 55 minutes ago" should {
    "validate it before using it" in {
      connect(); staleValidation(); fake.requests.clear()
      await(read(provider(grantRepo(ctx)))).isRight shouldBe true
      fake.validateCalls should have size 1
    }

    "fail with a check that got a 5xx, and the next read makes its own and succeeds" in {
      connect(); staleValidation(); fake.requests.clear()
      fake.validateOverride = Some(FakeReply(500, "{}", delayMillis = 700))
      val one = provider(grantRepo(newContext()))
      val two = provider(grantRepo(newContext()))
      await(Future.sequence(Seq(read(one), read(two)))) shouldBe Seq(Left(TwitchFailure.Unavailable), Left(TwitchFailure.Unavailable))
      fake.validateCalls should have size 1
      fake.validateOverride = None
      await(read(one)).isRight shouldBe true
      fake.validateCalls should have size 2
    }

    "fail with a check that timed out" in {
      connect(); staleValidation(); fake.requests.clear()
      fake.validateDelayMillis = 7000
      await(read(provider(grantRepo(ctx)))) shouldBe Left(TwitchFailure.Unavailable)
      reconnectNeeded() shouldBe false
    }

    "make one refresh for several waiting reads when the check gets a 401" in {
      connect(); staleValidation(); fake.requests.clear()
      fake.killAccessTokens()
      fake.validateDelayMillis = 600
      val one = provider(grantRepo(newContext()))
      val two = provider(grantRepo(newContext()))
      val all = await(Future.sequence(Seq(read(one), read(two), read(one), read(two))))
      all.foreach(_.isRight shouldBe true)
      fake.refreshCalls should have size 1
    }

    "give every waiting read the reconnect message when that refresh token is refused" in {
      connect(); staleValidation(); fake.requests.clear()
      fake.revokeAll()
      fake.validateDelayMillis = 600
      val one = provider(grantRepo(newContext()))
      val two = provider(grantRepo(newContext()))
      val all = await(Future.sequence(Seq(read(one), read(two), read(one), read(two))))
      all.distinct shouldBe Seq(Left(TwitchFailure.Reconnect))
      fake.refreshCalls should have size 1
    }

    "leave a replaced grant alone when the old check answers late" in {
      connect(); staleValidation(); fake.requests.clear()
      fake.validateDelayMillis = 900
      val old = read(provider(grantRepo(newContext())))
      Thread.sleep(300)
      fake.validateDelayMillis = 0
      fake.userId = "2002"; fake.login = "streamer_two"
      connect()
      sql(sqlu"UPDATE twitch_grants SET last_validated_at = now() - interval '10 minutes'")
      await(old)
      sql(sql"SELECT login FROM twitch_grants".as[String].head) shouldBe "streamer_two"
      sql(sql"SELECT (last_validated_at < now() - interval '9 minutes')::text FROM twitch_grants".as[String].head) shouldBe "true"
    }
  }
}
