package com.helio.api.routes.sources

import ch.qos.logback.classic.Level
import com.helio.services.sources.signing.UnverifiedBodyPool
import com.helio.testsupport.{RootLogCapture, WebhookSigningFixture}
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import slick.jdbc.PostgresProfile.api._

import java.time.Instant
import java.util.UUID
import scala.concurrent.Await
import scala.concurrent.duration._

/** HEL-2271 task 4.2: nothing answered before a signature is verified depends on the source. */
class WebhookSignedUniformitySpec extends WebhookSigningFixture {

  private val pool = new UnverifiedBodyPool(maxWait = 200.millis, readDeadline = 500.millis)

  override protected def unverifiedPool: UnverifiedBodyPool = pool

  private val Body = """[{"a":1}]"""

  /** Every kind of target a stranger could name, each with the rows it must keep empty. */
  private lazy val targets: Vector[(String, String)] = {
    val (real, _)    = newSigned("github")
    val noSecret     = createSigned("github")
    val (stripe, _)  = newSigned("stripe")
    val (token, _)   = newHook()
    val (off, _)     = newSigned("github")
    val (revoked, _) = newSigned("github")
    send(req(HttpMethods.DELETE, s"/api/data-sources/$revoked/signing-secret", userA)).status shouldBe 204
    privileged(sqlu"UPDATE data_sources SET owner_id = $userC::uuid WHERE id = $off")
    Vector("real" -> real, "no secret" -> noSecret, "other service" -> stripe, "token source" -> token,
      "unknown" -> UUID.randomUUID().toString, "flag off" -> off, "revoked" -> revoked)
  }

  private def allAlike(status: Int)(request: String => HttpRequest): Unit = {
    val replies = targets.map { case (name, id) => name -> comparable(send(request(id))) }
    replies.foreach { case (name, reply) => withClue(name)(reply._1 shouldBe status) }
    replies.map(_._2).distinct should have size 1
    targets.foreach { case (_, id) => storedPayloads(id) shouldBe empty }
    ()
  }

  private def wrongly = githubHeaders("not the secret", Body)

  "a signed request that does not verify" should {
    "get one byte-identical 401 for every target" in {
      allAlike(401)(id => signed(id, wrongly, Body))
      allAlike(401)(id => signed(id, stripeHeaders(stripeSecret(), Body), Body))
    }

    "get one 415, one 413, one 408 and one 503, whatever it names" in {
      allAlike(415)(id => signed(id, wrongly, Body, ContentTypes.`text/plain(UTF-8)`))
      allAlike(413)(id => signed(id, wrongly, "x" * (2 * 1024 * 1024 + 1)))
      allAlike(408) { id =>
        val stalled = HttpEntity(ContentTypes.`application/json`, Source.single(ByteString("[")).concat(Source.maybe[ByteString]))
        wrongly.foldLeft(HttpRequest(HttpMethods.POST, ingestUri(id), entity = stalled))(_ addHeader _)
      }
      Await.result(pool.bytes.acquire(pool.bytes.capacity, 1.second).future, 2.seconds) shouldBe true
      try allAlike(503)(id => signed(id, wrongly, Body)) finally pool.bytes.release(pool.bytes.capacity)
    }

    "say within 5 seconds in the 408" in {
      val stalled = HttpEntity(ContentTypes.`application/json`, Source.single(ByteString("[")).concat(Source.maybe[ByteString]))
      val request = wrongly.foldLeft(HttpRequest(HttpMethods.POST, ingestUri(targets.head._2), entity = stalled))(_ addHeader _)
      send(request).body should include("5 seconds")
    }

    "treat an id Helio never mints as unknown, with no error logged" in {
      val ids              = Vector("%00", "a" * 1500, "word", UUID.randomUUID().toString.toUpperCase)
      val (replies, lines) = RootLogCapture.during(ids.map(id => send(signed(id, wrongly, Body))), Level.ERROR)
      val known            = comparable(send(signed(targets.head._2, wrongly, Body)))
      replies.map(comparable).distinct shouldBe Vector(known)
      lines shouldBe empty
    }

    // The positive control of every 401 above: the same request, signed with the real secret, is stored.
    "differ from a verified one only by the signature" in {
      val (id, secret) = newSigned("github")
      postSigned("github", id, secret, Body).status shouldBe 200
      storedPayloads(id) should have size 1
    }
  }

  "one secret that cannot be decrypted" should {
    "be the usual 401 and log an error naming the source" in {
      val (id, secret) = newSigned("github")
      privileged(sqlu"UPDATE connector_credentials SET ciphertext = decode('00112233', 'hex') WHERE name = ${"webhook:" + id}")
      val (reply, lines) = RootLogCapture.during(postSigned("github", id, secret, Body), Level.ERROR)
      comparable(reply) shouldBe comparable(send(signed(UUID.randomUUID().toString, wrongly, Body)))
      lines.filter(_.contains(id)) should not be empty
      lines.mkString should not include secret
    }
  }

  "a server that cannot check any signature" should {
    "answer 503 for every source alike when it has no master key" in {
      masterKeys.missing = true
      try allAlike(503)(id => signed(id, wrongly, Body)) finally masterKeys.missing = false
    }

    "answer 503 for every source alike when the lookup fails" in {
      targets.size shouldBe 7
      await(superDb.run(sqlu"ALTER TABLE webhook_signing_secrets RENAME TO webhook_signing_secrets_away"))
      try allAlike(503)(id => signed(id, wrongly, Body))
      finally await(superDb.run(sqlu"ALTER TABLE webhook_signing_secrets_away RENAME TO webhook_signing_secrets"))
    }
  }

  "the choice of path" should {
    "be the token path for any Authorization header, whatever else is sent" in {
      val (tokenSource, token) = newHook()
      send(delivery(tokenSource, Some(token), Body, extra = githubHeaders("anything", Body))).status shouldBe 200
      val (id, secret) = newSigned("github")
      send(signed(id, githubHeaders(secret, Body) :+ bearer("helio_whk_x"), Body)).status shouldBe 401
      storedPayloads(id) shouldBe empty
    }

    "refuse two signature headers, or two lines of one" in {
      val (id, secret) = newSigned("github")
      send(signed(id, githubHeaders(secret, Body) ++ stripeHeaders(stripeSecret(), Body), Body)).status shouldBe 401
      send(signed(id, githubHeaders(secret, Body) :+ githubHeaders(secret, Body).head, Body)).status shouldBe 401
      storedPayloads(id) shouldBe empty
      send(signed(id, githubHeaders(secret, Body), Body)).status shouldBe 200
    }

    "refuse a Stripe delivery signed more than 300 seconds ago, and store one signed just inside it" in {
      val (id, secret) = newSigned("stripe")
      val now          = Instant.now().getEpochSecond
      send(signed(id, stripeHeaders(secret, Body, now - 301), Body)).status shouldBe 401
      storedPayloads(id) shouldBe empty
      send(signed(id, stripeHeaders(secret, Body, now - 290), Body)).status shouldBe 200
    }
  }
}
