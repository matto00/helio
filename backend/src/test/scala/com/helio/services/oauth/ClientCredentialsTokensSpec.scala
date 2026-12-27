package com.helio.services.oauth

import com.helio.domain.connectors.{ClientCredentialsSettings, ClientCredentialsTokenSource, IssuedToken}
import com.helio.domain.model._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.time.Instant
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.{AtomicInteger, AtomicLong}
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future, Promise}
import scala.jdk.CollectionConverters._

/** HEL-595 D3: one token per Connector and version, one fetch at a time, nothing kept after a failure. */
class ClientCredentialsTokensSpec extends AnyWordSpec with Matchers {

  private val settings = ClientCredentialsSettings("https://t.test/x", "id", None, "basic")

  private final class Harness(maxEntries: Int = 1000) {
    val now     = new AtomicLong(0L)
    val calls   = new AtomicInteger(0)
    val pending = new ConcurrentLinkedQueue[Promise[Either[String, FetchedToken]]]()
    val decrypted = new AtomicInteger(0)
    @volatile var hold = false

    val tokens = new ClientCredentialsTokens(
      (_, _, secret) => {
        val n = calls.incrementAndGet()
        if (hold) { val p = Promise[Either[String, FetchedToken]](); pending.add(p); p.future }
        else Future.successful(Right(FetchedToken(s"tok-$n-$secret", 1.hour)))
      },
      () => now.get, maxEntries
    )(ExecutionContext.parasitic) // the fetch starts on the asking thread, so a case can count it at once

    def connector(id: String = "c1", credential: String = "cred-1"): Connector =
      Connector(ConnectorId(id), UserId("u"), id, "rest_api", "https://a.test", "{}", Some(ConnectorCredentialId(credential)), Instant.EPOCH, Instant.EPOCH)

    def ask(c: Connector = connector(), s: ClientCredentialsSettings = settings): Future[Either[String, IssuedToken]] =
      tokens.token(c, s, () => { decrypted.incrementAndGet(); Future.successful(Right("sec")) })

    def get(c: Connector = connector(), s: ClientCredentialsSettings = settings): IssuedToken = Await.result(ask(c, s), 5.seconds).toOption.get

    def advance(d: FiniteDuration): Unit = { now.addAndGet(d.toNanos); () }

    def complete(token: String): Unit = { pending.poll().success(Right(FetchedToken(token, 1.hour))); () }
  }

  "ClientCredentialsTokens" should {

    "fetch once, then serve from the cache without decrypting, until the margin before expiry" in {
      val h = new Harness
      h.get().fromCache shouldBe false
      h.get().fromCache shouldBe true
      h.calls.get shouldBe 1
      h.decrypted.get shouldBe 1
      h.advance(1.hour - ClientCredentialsTokenSource.LongestRead - 1.second)
      h.get().fromCache shouldBe true
      h.advance(1.second)
      h.get().fromCache shouldBe false
      h.calls.get shouldBe 2
    }

    "give up a short-lived token at half its life" in {
      val h = new Harness
      val short = new ClientCredentialsTokens((_, _, _) => { h.calls.incrementAndGet(); Future.successful(Right(FetchedToken("t", 100.seconds))) }, () => h.now.get)
      def ask() = Await.result(short.token(h.connector(), settings, () => Future.successful(Right("s"))), 5.seconds).toOption.get
      ask()
      h.advance(49.seconds)
      ask().fromCache shouldBe true
      h.advance(1.second)
      ask().fromCache shouldBe false
    }

    "share one fetch among concurrent reads, each counted as new" in {
      val h = new Harness
      h.hold = true
      val all = Vector.fill(5)(h.ask())
      h.calls.get shouldBe 1
      h.complete("shared")
      val got = Await.result(Future.sequence(all), 5.seconds).map(_.toOption.get)
      got.map(_.value).distinct shouldBe Vector("shared")
      got.map(_.fromCache).distinct shouldBe Vector(false)
    }

    "share a failure with its waiters and ask again next time" in {
      val h = new Harness
      h.hold = true
      val all = Vector.fill(3)(h.ask())
      h.pending.poll().success(Left("nope"))
      Await.result(Future.sequence(all), 5.seconds).distinct shouldBe Vector(Left("nope"))
      h.hold = false
      h.get()
      h.calls.get shouldBe 2
    }

    "never serve a token of another credential or settings, even from a fetch in progress" in {
      val h = new Harness
      h.hold = true
      val old = h.ask(h.connector(credential = "cred-1"))
      val next = h.ask(h.connector(credential = "cred-2"))
      h.calls.get shouldBe 2
      h.complete("old")
      h.complete("new")
      Await.result(old, 5.seconds).map(_.value) shouldBe Right("old")
      Await.result(next, 5.seconds).map(_.value) shouldBe Right("new")
      h.hold = false
      h.get(h.connector(credential = "cred-2")).value shouldBe "new"
      h.get(h.connector(credential = "cred-2"), settings.copy(scope = Some("x"))).value should not be "new"
    }

    "drop a refused token only while it still holds it" in {
      val h     = new Harness
      val first = h.get()
      h.tokens.refused(h.connector(), first)
      val second = h.get()
      second.value should not be first.value
      h.tokens.refused(h.connector(), first)
      h.get().value shouldBe second.value
    }

    "hold at most its bound, dropping expired entries first and then the least recently used" in {
      val h = new Harness(maxEntries = 2)
      h.get(h.connector("a"))
      h.get(h.connector("b"))
      h.get(h.connector("a"))
      h.get(h.connector("c")) // evicts b
      h.calls.get shouldBe 3
      h.get(h.connector("a")).fromCache shouldBe true
      h.get(h.connector("b")).fromCache shouldBe false
    }

    "keep the secret's spellings with the token only, and remove them at its expiry with no further read" in {
      val h      = new Harness
      val timers = new ConcurrentLinkedQueue[(FiniteDuration, Runnable)]()
      val tokens = new ClientCredentialsTokens(
        (_, _, _) => Future.successful(Right(FetchedToken("t", 100.seconds))), () => h.now.get,
        later = (after, run) => { timers.add(after -> run); () }
      )(ExecutionContext.parasitic)
      def ask() = Await.result(tokens.token(h.connector(), settings, () => Future.successful(Right("s3c"))), 5.seconds).toOption.get

      ask().redact should contain("s3c")
      val (after, expire) = timers.poll()
      after shouldBe 100.seconds
      expire.run() // early: the token still lives, so the entry stays
      tokens.size shouldBe 1
      h.advance(100.seconds)
      expire.run()
      tokens.size shouldBe 0
    }

    "not let an old expiry remove a newer token" in {
      val h      = new Harness
      val timers = new ConcurrentLinkedQueue[Runnable]()
      val tokens = new ClientCredentialsTokens(
        (_, _, _) => Future.successful(Right(FetchedToken("t", 1.hour))), () => h.now.get,
        later = (_, run) => { timers.add(run); () }
      )(ExecutionContext.parasitic)
      def ask(c: Connector) = Await.result(tokens.token(c, settings, () => Future.successful(Right("s"))), 5.seconds)

      ask(h.connector(credential = "cred-1"))
      h.advance(30.minutes)
      ask(h.connector(credential = "cred-2"))
      h.advance(30.minutes)
      timers.poll().run() // the first token's expiry; the second has half an hour left
      tokens.size shouldBe 1
    }

    "remove the entry when its token is refused" in {
      val h     = new Harness
      val first = h.get()
      h.tokens.size shouldBe 1
      h.tokens.refused(h.connector(), first)
      h.tokens.size shouldBe 0
    }

    "keep nothing for a Connector it is told to forget, and leave the others" in {
      val h = new Harness
      h.get()
      h.get(h.connector("c2"))
      h.tokens.forget(ConnectorId("c1"))
      h.tokens.size shouldBe 1
      h.get().fromCache shouldBe false
      h.get(h.connector("c2")).fromCache shouldBe true
    }

    "not cache the result of a fetch that was in progress when its Connector was forgotten" in {
      val h = new Harness
      h.hold = true
      val waiting = h.ask()
      h.tokens.forget(ConnectorId("c1"))
      h.tokens.size shouldBe 0
      h.complete("late")
      // The read that was waiting still gets its answer; nothing is kept for the next one.
      Await.result(waiting, 5.seconds).map(_.value) shouldBe Right("late")
      h.tokens.size shouldBe 0
      h.hold = false
      h.get().fromCache shouldBe false
      h.calls.get shouldBe 2
    }

    "not show the token from toString" in {
      val h = new Harness
      h.get().toString should not include "tok-1"
    }
  }
}
