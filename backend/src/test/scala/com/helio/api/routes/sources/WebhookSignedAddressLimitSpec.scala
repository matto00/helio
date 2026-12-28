package com.helio.api.routes.sources

import com.helio.testsupport.{RootLogCapture, WebhookSigningFixture}
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers.RawHeader

import java.net.InetAddress

/** HEL-2271 task 5.1/5.3 (design D4a): signed requests have their own per-address budget, chosen by the request alone. The signed one is
 *  set to 700 here so the spec can use it up; its default is `IpRateLimitConfigSpec`'s. */
class WebhookSignedAddressLimitSpec extends WebhookSigningFixture {

  override protected def deliveriesPerMinute: Int = 100000

  override protected def clientIpEnvFor: Map[String, String] = Map("WEBHOOK_SIGNED_INGEST_IP_LIMIT" -> "700")

  private val Ping = """{"zen":"x"}"""

  private def from(request: HttpRequest, address: String): HttpRequest =
    request.addAttribute(AttributeKeys.remoteAddress, RemoteAddress(InetAddress.getByName(address)))

  private def ping(id: String, secret: String, address: String): Int =
    send(from(signed(id, githubHeaders(secret, Ping, "ping"), Ping), address)).status

  /** A signed request refused from its header alone: it costs no lookup. */
  private def stale(id: String, address: String): Int =
    send(from(signed(id, Seq(RawHeader("Stripe-Signature", "t=1,v1=" + "0" * 64)), Ping), address)).status

  private def wrongToken(id: String, address: String, extra: Seq[HttpHeader] = Nil): Int =
    send(from(delivery(id, Some("helio_whk_wrong"), Ping, extra = extra), address)).status

  "one shared sender address" should {
    "have 601 verified deliveries in a minute answered, then a ceiling of its own, leaving the token budget" in {
      val (first, firstSecret)   = newSigned("github")
      val (second, secondSecret) = newSigned("github", user = userB)
      val address                = "203.0.113.30"
      val statuses = (1 to 601).map(n => if (n % 2 == 0) ping(first, firstSecret, address) else ping(second, secondSecret, address))
      statuses.distinct shouldBe Vector(200)
      (602 to 700).map(_ => stale(first, address)).distinct shouldBe Vector(401)
      val (over, lines) = RootLogCapture.during(send(from(signed(first, githubHeaders(firstSecret, Ping, "ping"), Ping), address)))
      over.status shouldBe 429
      over.headers.map(_._1.toLowerCase) should contain("retry-after")
      lines.count(_.contains("webhook_signed_ingest")) shouldBe 1
      lines.filter(l => l.contains("PreparedStatement@") && l.contains("webhook_signing_secrets")) shouldBe empty
      wrongToken(first, address) shouldBe 401
    }

    "keep signed requests answered after the token budget is used up, and count the rest against the token budget" in {
      val (id, secret) = newSigned("github")
      val address      = "203.0.113.31"
      (1 to 600).map(_ => wrongToken(id, address)).distinct shouldBe Vector(401)
      wrongToken(id, address) shouldBe 429
      // An Authorization header, no signature, or two signatures is judged by the token path, so it is counted there.
      wrongToken(id, address, githubHeaders(secret, Ping)) shouldBe 429
      send(from(signed(id, Nil, Ping), address)).status shouldBe 429
      send(from(signed(id, githubHeaders(secret, Ping) ++ stripeHeaders(stripeSecret(), Ping), Ping), address)).status shouldBe 429
      ping(id, secret, address) shouldBe 200
    }
  }
}
