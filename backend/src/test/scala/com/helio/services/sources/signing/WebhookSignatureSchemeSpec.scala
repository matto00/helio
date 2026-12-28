package com.helio.services.sources.signing

import org.apache.pekko.util.ByteString
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.nio.charset.StandardCharsets.UTF_8
import java.time.Instant
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** HEL-2271 task 4.1: the two signature schemes, against GitHub's published vector and an `openssl`-signed Stripe one. */
class WebhookSignatureSchemeSpec extends AnyWordSpec with Matchers {

  // GitHub's documented test values (docs.github.com, "Validating webhook deliveries").
  private val GitHubSecret = "It's a Secret to Everybody"
  private val GitHubBody   = "Hello, World!"
  private val GitHubHex    = "757107ea0eb2509fc211221cce984b8a37570b6d7586c22c46f4379c8b043e17"

  private def resource(name: String): Array[Byte] = {
    val in = getClass.getResourceAsStream(s"/webhook-signing/$name")
    try in.readAllBytes() finally in.close()
  }

  private val StripeSecret = "whsec" + "_" + "helioMadeUpVectorNotARealSecret"
  private val StripeT      = 1686089970L
  private val StripeBody   = resource("stripe-event.body")
  private val StripeHex    = new String(resource("stripe-event.openssl.txt"), UTF_8).trim
  private val At           = Instant.ofEpochSecond(StripeT)

  private def accepts(scheme: WebhookSignatureScheme, header: String, secret: String, body: Array[Byte], now: Instant = At): Boolean =
    scheme.present(header, now).exists(scheme.matches(_, secret.getBytes(UTF_8), ByteString(body)))

  private def changed(s: String): String = s.updated(s.length - 1, if (s.last == '0') '1' else '0')

  private def mac(secret: String, bytes: Array[Byte]): String = {
    val m = Mac.getInstance("HmacSHA256")
    m.init(new SecretKeySpec(secret.getBytes(UTF_8), "HmacSHA256"))
    m.doFinal(bytes).map(b => f"${b & 0xff}%02x").mkString
  }

  "the GitHub scheme" should {
    val header = s"sha256=$GitHubHex"

    "accept GitHub's published vector and refuse one changed byte of body, secret or signature" in {
      accepts(GitHubSignatureScheme, header, GitHubSecret, GitHubBody.getBytes(UTF_8)) shouldBe true
      accepts(GitHubSignatureScheme, header, GitHubSecret, "Hello, World?".getBytes(UTF_8)) shouldBe false
      accepts(GitHubSignatureScheme, header, GitHubSecret.dropRight(1) + "Y", GitHubBody.getBytes(UTF_8)) shouldBe false
      accepts(GitHubSignatureScheme, s"sha256=${changed(GitHubHex)}", GitHubSecret, GitHubBody.getBytes(UTF_8)) shouldBe false
    }

    "refuse any header that is not sha256= and 64 hex characters" in {
      for (bad <- Vector("", GitHubHex, s"sha1=$GitHubHex", "sha256=", s"sha256=${GitHubHex.dropRight(2)}",
                         s"sha256=${GitHubHex}00", s"sha256=${"g" * 64}", s"sha256=$GitHubHex, sha256=$GitHubHex"))
        withClue(bad)(GitHubSignatureScheme.present(bad, At) shouldBe None)
    }

    "call only a ping a setup check, and have Helio create its secret" in {
      def event(name: String): String => Option[String] = h => Option.when(h == "x-github-event")(name)
      GitHubSignatureScheme.isSetupCheck(event("ping")) shouldBe true
      GitHubSignatureScheme.isSetupCheck(event("push")) shouldBe false
      GitHubSignatureScheme.isSetupCheck(_ => None) shouldBe false
      StripeSignatureScheme.isSetupCheck(event("ping")) shouldBe false
      GitHubSignatureScheme.secretPolicy shouldBe SecretPolicy.Created
    }
  }

  "the Stripe scheme" should {
    def header(t: Long, v1: String*): String = (s"t=$t" +: v1.map(v => s"v1=$v")).mkString(",")
    def good: String                         = header(StripeT, StripeHex)

    "accept the openssl-signed Event object and refuse one changed byte of body, secret, signature or time" in {
      StripeHex should have length 64
      accepts(StripeSignatureScheme, good, StripeSecret, StripeBody) shouldBe true
      accepts(StripeSignatureScheme, good, StripeSecret, StripeBody.updated(0, ' '.toByte)) shouldBe false
      accepts(StripeSignatureScheme, good, StripeSecret + "x", StripeBody) shouldBe false
      accepts(StripeSignatureScheme, header(StripeT, changed(StripeHex)), StripeSecret, StripeBody) shouldBe false
      accepts(StripeSignatureScheme, header(StripeT + 1, StripeHex), StripeSecret, StripeBody) shouldBe false
    }

    "sign the time, a dot and the body" in {
      accepts(StripeSignatureScheme, header(StripeT, mac(StripeSecret, StripeBody)), StripeSecret, StripeBody) shouldBe false
      accepts(StripeSignatureScheme, header(StripeT, mac(StripeSecret, s"$StripeT".getBytes(UTF_8) ++ StripeBody)), StripeSecret, StripeBody) shouldBe false
    }

    "accept when any one of two v1 entries matches, and ignore every other entry" in {
      val other = "0" * 64
      accepts(StripeSignatureScheme, header(StripeT, other, StripeHex), StripeSecret, StripeBody) shouldBe true
      accepts(StripeSignatureScheme, header(StripeT, StripeHex, other), StripeSecret, StripeBody) shouldBe true
      accepts(StripeSignatureScheme, s"v0=$other,v1=$StripeHex,secret=x,junk,payload=a=b,t=$StripeT", StripeSecret, StripeBody) shouldBe true
    }

    "refuse a header where only v0 holds the right value" in {
      accepts(StripeSignatureScheme, s"t=$StripeT,v0=$StripeHex", StripeSecret, StripeBody) shouldBe false
      accepts(StripeSignatureScheme, s"t=$StripeT,v1=${"0" * 64},v0=$StripeHex", StripeSecret, StripeBody) shouldBe false
    }

    "accept a time 300 seconds away in either direction and refuse 301" in {
      for (offset <- Vector(-300L, 300L)) withClue(offset)(StripeSignatureScheme.present(good, At.plusSeconds(offset)) should not be None)
      for (offset <- Vector(-301L, 301L)) withClue(offset)(StripeSignatureScheme.present(good, At.plusSeconds(offset)) shouldBe None)
    }

    "refuse a repeated or missing t, no v1, and a v1 that is not 64 hex characters" in {
      for (bad <- Vector(s"t=$StripeT,t=$StripeT,v1=$StripeHex", s"v1=$StripeHex", s"t=$StripeT", s"t=abc,v1=$StripeHex",
                         s"t=,v1=$StripeHex", s"t=$StripeT,v1=${"z" * 64}", s"t=$StripeT,v1=${StripeHex.dropRight(1)}", ""))
        withClue(bad)(StripeSignatureScheme.present(bad, At) shouldBe None)
    }

    "take only a pasted whsec_ secret of printable ASCII and at most 255 characters" in {
      StripeSignatureScheme.secretPolicy match {
        case SecretPolicy.Pasted(ok, refusal) =>
          ok(StripeSecret) shouldBe true
          ok("whsec" + "_" + "a" * 249) shouldBe true
          for (bad <- Vector("", "whsec" + "_", "sk" + "_abc", "whsec" + "_" + "a" * 250, "whsec" + "_a\nb", "whsec" + "_é"))
            withClue(bad.take(20))(ok(bad) shouldBe false)
          refusal should include("whsec_")
        case other => fail(s"Stripe's secret is $other")
      }
    }
  }

  "the registry" should {
    "hold GitHub and Stripe only, found by id and by header" in {
      WebhookSignatureSchemes.all.map(_.id) shouldBe Vector("github", "stripe")
      WebhookSignatureSchemes.all.map(_.header) shouldBe Vector("x-hub-signature-256", "stripe-signature")
    }
  }
}
