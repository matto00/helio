package com.helio.api.routes.sources

import com.helio.domain.connectors.{DefaultReadPools, PrincipalSlots, WeightedReadPool}
import com.helio.domain.model.{DataSourceId, UserId}
import com.helio.services.sources.WebhookIngestSettings
import com.helio.testsupport.{Reply, RootLogCapture, WebhookIngestFixture}
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import spray.json._

import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import scala.concurrent.duration._
import scala.concurrent.{Await, Future}
import scala.jdk.CollectionConverters._

/** HEL-604: the capacity, budget and per-address bounds of a delivery over injected pools, the one lookup a refusal costs, and the call point
 *  after a committed delivery. */
class WebhookIngestCapacitySpec extends WebhookIngestFixture {

  private val body  = new WeightedReadPool(8L * 1024 * 1024)
  private val parse = new WeightedReadPool(64L * 1024 * 1024)
  private val slots = new PrincipalSlots()
  private val rows  = new WeightedReadPool(16L * 1024 * 1024)
  private val committed = new ConcurrentLinkedQueue[(DataSourceId, UserId)]()
  @volatile private var hookThrows = false

  override protected def webhookIngestSettings: Option[WebhookIngestSettings] = Some(WebhookIngestSettings(
    readPools = new DefaultReadPools(body, parse, slots, budgetBytes = 1024L * 1024L),
    previewRowsPool = rows,
    afterDeliveryCommitted = (id, owner, _) => {
      committed.add(id -> owner)
      if (hookThrows) throw new IllegalStateException("hook")
    }
  ))

  override protected def clientIpEnvFor: Map[String, String] = Map("WEBHOOK_INGEST_IP_LIMIT" -> "5", "ANON_IP_RATE_LIMIT_PER_WINDOW" -> "2")

  private def callsFor(id: String): Vector[(DataSourceId, UserId)] = committed.asScala.toVector.filter(_._1.value == id)

  private def nothingHeld(owner: String): Unit = {
    body.inUse shouldBe 0L
    parse.inUse shouldBe 0L
    slots.held(s"webhook:$owner") shouldBe 0
  }

  private val Good = """[{"a":1}]"""

  private def from(request: HttpRequest, address: String): HttpRequest =
    request.addAttribute(AttributeKeys.remoteAddress, RemoteAddress(InetAddress.getByName(address)))

  /** A preview sent while the rows pool is full, which releases the pool when answered. It waits out the rows budget, so the stalled-sender case
   *  starts it early and the two waits overlap; the preview case below reads its answer (and starts it itself when run alone). */
  private def previewOnFullRowsPool: Future[Reply] = sentPreview.getOrElse {
    val (id, token) = newHook()
    post(id, token, Good).status shouldBe 200
    Await.result(rows.acquire(rows.capacity, 1.second).future, 2.seconds) shouldBe true
    val answer = sendF(req(HttpMethods.GET, s"/api/sources/$id/preview", userA)).andThen { case _ => rows.release(rows.capacity) }(system.dispatcher)
    sentPreview = Some(answer)
    answer
  }

  private var sentPreview = Option.empty[Future[Reply]]

  "a delivery" should {
    "release everything it held after a stored delivery, a refused body and a stalled sender" in {
      val (id, token) = newHook()
      post(id, token, Good).status shouldBe 200
      nothingHeld(userA)
      post(id, token, "[").status shouldBe 400
      nothingHeld(userA)
      previewOnFullRowsPool
      // The sender that stops sending is answered within the read deadline, and the source takes the next delivery.
      val started = System.nanoTime()
      send(streamed(id, token, Source.single(ByteString("[")).concat(Source.maybe[ByteString]))).status shouldBe 408
      (System.nanoTime() - started).nanos should be < 15.seconds
      nothingHeld(userA)
      post(id, token, Good).status shouldBe 200
    }

    "be refused as too dense over the budget, before it is parsed" in {
      val (id, token) = newHook()
      val dense       = Vector.fill(3000)("""{"a":1,"b":2,"c":3,"d":4}""").mkString("[", ",", "]")
      val reply       = post(id, token, dense)
      reply.status shouldBe 422
      reply.body should include("too many values")
      nothingHeld(userA)
      storedPayloads(id) shouldBe empty
    }

    "be answered 503 with Retry-After when there is no capacity to hold its body" in {
      val (id, token) = newHook()
      Await.result(body.acquire(body.capacity, 1.second).future, 2.seconds) shouldBe true
      val reply = try post(id, token, Good) finally body.release(body.capacity)
      reply.status shouldBe 503
      reply.headers.map(_._1.toLowerCase) should contain("retry-after")
      storedPayloads(id) shouldBe empty
      nothingHeld(userA)
    }
  }

  "a delivery that finds the parse pool full" should {
    "be answered 503 with Retry-After once the wait ends, with the earlier rows kept" in {
      val (id, token) = newHook()
      post(id, token, Good).status shouldBe 200
      val before = storedPayloads(id)
      Await.result(parse.acquire(parse.capacity, 1.second).future, 2.seconds) shouldBe true
      val reply = try post(id, token, """[{"a":2}]""") finally parse.release(parse.capacity)
      reply.status shouldBe 503
      reply.headers.map(_._1.toLowerCase) should contain("retry-after")
      storedPayloads(id) shouldBe before
      nothingHeld(userA)
    }
  }

  "a preview" should {
    "be answered the busy 503 when the rows pool is full" in {
      val reply = Await.result(previewOnFullRowsPool, 30.seconds)
      reply.status shouldBe 503
      reply.headers.map(_._1.toLowerCase) should contain("retry-after")
      rows.inUse shouldBe 0L
    }
  }

  "the call after a committed delivery" should {
    "run once per stored delivery as the source's owner, and never for a refused or failed one" in {
      val (id, token) = newHook()
      post(id, token, "1").status shouldBe 422
      post(id, "helio_whk_wrong", Good).status shouldBe 401
      callsFor(id) shouldBe empty
      post(id, token, Good).status shouldBe 200
      callsFor(id) shouldBe Vector(DataSourceId(id) -> UserId(userA))
    }

    "not change the delivery's answer when it throws" in {
      val (id, token) = newHook()
      hookThrows = true
      try post(id, token, Good).status shouldBe 200 finally hookThrows = false
      storedPayloads(id) should have size 1
    }
  }

  "a refused token" should {
    "cost one lookup, whether or not the source exists and whether or not a token was sent" in {
      val (id, _) = newHook()
      val absent  = UUID.randomUUID().toString
      for (request <- Vector(delivery(id, None, Good), delivery(id, Some("helio_whk_x"), Good), delivery(absent, Some("helio_whk_x"), Good))) {
        val (reply, lines) = RootLogCapture.during(send(request))
        reply.status shouldBe 401
        // Slick writes each execution's line more than once; a second execution would be another statement object.
        lines.filter(l => l.contains("PreparedStatement@") && l.contains("webhook_ingest_tokens")).distinct should have size 1
      }
    }
  }

  "the per-address budget" should {
    "refuse a flood of wrong tokens before any lookup, and leave the anonymous budget alone" in {
      val (id, _) = newHook()
      val wrong   = () => from(delivery(id, Some("helio_whk_x"), Good), "203.0.113.7")
      (1 to 5).foreach(_ => send(wrong()).status shouldBe 401)
      val (over, lines) = RootLogCapture.during(send(wrong()))
      over.status shouldBe 429
      over.headers.map(_._1.toLowerCase) should contain("retry-after")
      lines.count(l => l.contains("PreparedStatement@") && l.contains("webhook_ingest_tokens")) shouldBe 0
      send(from(delivery(id, Some("helio_whk_x"), Good), "203.0.113.8")).status shouldBe 401
      // Six deliveries from .7 spent nothing of its budget of 2 for other requests without a credential.
      send(from(HttpRequest(HttpMethods.GET, "/api/data-sources"), "203.0.113.7")).status shouldBe 401
    }
  }
}
