package com.helio.api.routes.sources

import com.helio.domain.connectors.{DefaultReadPools, PrincipalSlots, WeightedReadPool}
import com.helio.services.sources.WebhookIngestSettings
import com.helio.services.sources.signing.UnverifiedBodyPool
import com.helio.testsupport.{Reply, WebhookSigningFixture}
import org.apache.pekko.http.scaladsl.model._
import slick.jdbc.PostgresProfile.api._

import java.net.InetAddress
import scala.concurrent.duration._
import scala.concurrent.{Await, Future}

/** HEL-2271 task 5.1 (design D4a): a signing service sends every customer's deliveries from the same few addresses, so what one owner
 *  uses up there must not stop another owner's. */
class WebhookSignedSharedSenderSpec extends WebhookSigningFixture {

  private val pool  = new UnverifiedBodyPool()
  private val slots = new PrincipalSlots(1)
  private val body  = new WeightedReadPool(32L * 1024 * 1024)
  private val parse = new WeightedReadPool(256L * 1024 * 1024)

  override protected def webhookIngestSettings: Option[WebhookIngestSettings] = Some(WebhookIngestSettings(
    readPools = new DefaultReadPools(body, parse, slots), unverified = pool, masterKeys = masterKeys))

  private val Sender = "203.0.113.20"
  private val Small  = """[{"a":1}]"""
  // About 1.83 MiB: it stays in the 2 MiB array it was read into (under an eighth unused), which takes 3 MiB of heap.
  private lazy val Large = Vector.fill(128)(s"""{"v":"${"x" * 15000}"}""").mkString("[", ",", "]")

  private def deliver(id: String, secret: String, json: String): Future[Reply] =
    sendF(signed(id, githubHeaders(secret, json), json)
      .addAttribute(AttributeKeys.remoteAddress, RemoteAddress(InetAddress.getByName(Sender))))

  private def eventually(check: => Boolean, what: String): Unit = {
    val deadline = 2.seconds.fromNow
    while (!check && deadline.hasTimeLeft()) Thread.sleep(20)
    assert(check, what)
  }

  /** Runs `test` with owner A's one read slot taken, so A's verified deliveries wait. */
  private def atQuota[T](test: => T): T = {
    Await.result(slots.acquire(s"webhook:$userA", 1.second).future, 2.seconds) shouldBe true
    try test finally slots.release(s"webhook:$userA")
  }

  private def nothingHeld(): Unit = eventually(
    pool.bytes.inUse == 0L && pool.slots.principalsTracked == 0 && pool.ownerHeld(userA) == 0L, "something is still held")

  "while owner A's verified deliveries wait for capacity" should {
    "store owner B's delivery from the same address at once" in {
      val (mine, mySecret)     = newSigned("github")
      val (theirs, theirSecret) = newSigned("github", user = userB)
      val waiting = atQuota {
        val pending = (1 to 6).map(_ => deliver(mine, mySecret, Small))
        eventually(slots.queued(s"webhook:$userA") >= 4, "owner A's deliveries are not waiting")
        val reply = Await.result(deliver(theirs, theirSecret, Small), 2.seconds)
        reply.status shouldBe 200
        pending.count(_.isCompleted) shouldBe 0
        pending
      }
      waiting.map(Await.result(_, 20.seconds).status).distinct shouldBe Vector(200)
      nothingHeld()
    }

    "cap the bytes of owner A at 8 MiB, answering the next one the busy 503 at once and recording it" in {
      val (mine, mySecret)     = newSigned("github")
      val (theirs, theirSecret) = newSigned("github", user = userB)
      val waiting = atQuota {
        val two = (1 to 2).map { n =>
          val pending = deliver(mine, mySecret, Large)
          eventually(slots.queued(s"webhook:$userA") == n, s"delivery $n is not waiting")
          pending
        }
        pool.ownerHeld(userA) shouldBe 6L * 1024 * 1024
        val third = Await.result(deliver(mine, mySecret, Large), 1500.millis)
        third.status shouldBe 503
        third.headers.map(_._1.toLowerCase) should contain("retry-after")
        two.count(_.isCompleted) shouldBe 0
        statusOf(mine).fields("lastResult").asJsObject.fields("result").toString should include("refused")
        Await.result(deliver(theirs, theirSecret, Large), 2.seconds).status shouldBe 200
        two
      }
      waiting.map(Await.result(_, 20.seconds).status).distinct shouldBe Vector(200)
      nothingHeld()
    }
  }

  "what a verified delivery held" should {
    "be free again when the write answers 401 and when the wait ends busy" in {
      val (id, secret) = newSigned("github")
      val busy = atQuota(Await.result(deliver(id, secret, Small), 10.seconds))
      busy.status shouldBe 503
      nothingHeld()
      val holder = newPool(None, size = 1)
      val lock   = holder.source.createConnection()
      try {
        lock.setAutoCommit(false)
        lock.createStatement().execute(s"SELECT 1 FROM data_sources WHERE id = '$id' FOR UPDATE")
        val pending = deliver(id, secret, Small)
        Thread.sleep(1000)
        lock.createStatement().execute(s"DELETE FROM webhook_signing_secrets WHERE data_source_id = '$id'")
        lock.commit()
        Await.result(pending, 20.seconds).status shouldBe 401
      } finally {
        lock.close()
        holder.close()
      }
      nothingHeld()
    }
  }
}
