package com.helio.services.twitch

import com.helio.domain.model.UserId
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.twitch.{PreparedTwitchTokens, TwitchGrantRepository}
import com.helio.testsupport.twitch.{FakeReply, TwitchFixture}
import org.apache.pekko.http.scaladsl.model.HttpMethods
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._

import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.{Future, Promise}
import scala.concurrent.duration._

/** HEL-2257 tasks 5.2 and 5.3: single flight across two instances with separate database pools, over a fake that accepts each refresh token
 *  once, and the process-death case. */
class TwitchRefreshSpec extends AnyWordSpec with Matchers with TwitchFixture {

  private def user = UserId(ownerA)
  private def access(p: TwitchTokenProvider, within: FiniteDuration = 10.seconds) = p.access(user, within.fromNow)

  private class StoreHook(context: DbContext, hook: Int => Option[Future[Boolean]])
      extends TwitchGrantRepository(context, new ConnectorCredentialRepository(context, keyedBackend)(testEc))(testEc) {
    val attempts = new AtomicInteger(0)
    override def storeRefreshed(u: UserId, startedFrom: UUID, tokens: PreparedTwitchTokens, expiresIn: Long): Future[Boolean] =
      hook(attempts.incrementAndGet()).getOrElse(super.storeRefreshed(u, startedFrom, tokens, expiresIn))
  }

  "an expired access token" should {
    "be refreshed unseen, and the new refresh token stored" in {
      connect()
      val id = createSource()
      expireAccess()
      rows(preview(id)).head.fields should contain key "live"
      fake.refreshCalls should have size 1
      expireAccess()
      rows(preview(id))
      fake.refreshCalls should have size 2
      count("connector_credentials") shouldBe 2
    }

    "cause exactly one refresh for 8 reads over two instances" in {
      connect()
      expireAccess()
      fake.tokenDelayMillis = 700
      val one = provider(grantRepo(newContext()))
      val two = provider(grantRepo(newContext()))
      val all = await(Future.sequence((1 to 8).map(i => access(if (i % 2 == 0) one else two))))
      all.foreach(r => r.isRight shouldBe true)
      all.map(_.map(_.token)).distinct should have size 1
      fake.refreshCalls should have size 1
    }

    "keep the grant when Twitch refuses the client" in {
      connect()
      expireAccess()
      fake.refreshOverride = Some(FakeReply(400, """{"status":400,"message":"invalid client"}"""))
      await(access(provider(grantRepo(ctx)))) shouldBe Left(TwitchFailure.Unavailable)
      fake.refreshOverride = Some(FakeReply(403, """{"status":403,"message":"invalid client secret"}"""))
      await(access(provider(grantRepo(ctx)))) shouldBe Left(TwitchFailure.Unavailable)
      reconnectNeeded() shouldBe false
      fake.refreshOverride = None
      await(access(provider(grantRepo(ctx)))).isRight shouldBe true
    }

    "make a waiter fail with a refresh that failed, without sending another" in {
      connect()
      expireAccess()
      fake.refreshOverride = Some(FakeReply(500, "{}", delayMillis = 800))
      val one = provider(grantRepo(newContext()))
      val two = provider(grantRepo(newContext()))
      val all = await(Future.sequence(Seq(access(one), access(two))))
      all shouldBe Seq(Left(TwitchFailure.Unavailable), Left(TwitchFailure.Unavailable))
      fake.refreshCalls should have size 1
    }

    "store nothing when the user disconnects during the refresh" in {
      connect()
      expireAccess()
      fake.tokenDelayMillis = 800
      val reading = access(provider(grantRepo(newContext())))
      Thread.sleep(300)
      send(request(HttpMethods.DELETE, "/api/twitch/oauth")).status shouldBe 204
      await(reading) shouldBe Left(TwitchFailure.NotConnected)
      count("twitch_grants") shouldBe 0
      count("connector_credentials") shouldBe 0
      fake.seenAt("/oauth2/revoke").size should be >= 2
    }

    "retry a failed store twice" in {
      connect()
      expireAccess()
      val repo = new StoreHook(newContext(), n => if (n <= 2) Some(Future.failed(new RuntimeException("db"))) else None)
      await(access(provider(repo))).isRight shouldBe true
      repo.attempts.get shouldBe 3
      reconnectNeeded() shouldBe false
    }

    "store the new token even when the read's deadline passes first" in {
      connect()
      expireAccess()
      fake.tokenDelayMillis = 900
      await(access(provider(grantRepo(newContext())), 200.millis)) shouldBe Left(TwitchFailure.Unavailable)
      Thread.sleep(1500)
      sql(sql"SELECT (access_expires_at > now())::text FROM twitch_grants".as[String].head) shouldBe "true"
      fake.refreshCalls should have size 1
    }
  }

  "a backend that stops after Twitch rotated and before the store" should {
    "end at reconnect once the lease expires, and send nothing after that" in {
      connect()
      expireAccess()
      val dying = new StoreHook(newContext(), _ => Some(Promise[Boolean]().future))
      access(provider(dying), 500.millis)
      Thread.sleep(1500)
      fake.refreshCalls should have size 1
      sql(sqlu"UPDATE twitch_grants SET refresh_lease_until = now() - interval '1 second'")
      val next = provider(grantRepo(newContext()))
      await(access(next)) shouldBe Left(TwitchFailure.Reconnect)
      fake.refreshCalls should have size 2
      reconnectNeeded() shouldBe true
      val before = fake.seen.size
      await(access(next)) shouldBe Left(TwitchFailure.Reconnect)
      fake.seen.size shouldBe before
    }
  }
}
