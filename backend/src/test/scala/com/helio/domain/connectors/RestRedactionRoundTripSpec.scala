package com.helio.domain.connectors

import com.helio.testsupport.EchoSpellings
import org.apache.pekko.http.scaladsl.model.HttpRequest
import org.apache.pekko.http.scaladsl.model.headers.{Authorization, OAuth2BearerToken, RawHeader}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.lang.management.ManagementFactory
import scala.util.Random

/** HEL-595: the redaction at the end of a text and inside one, under two layers of escaping, at a bounded cost, and unchanged for a
 *  request that carries nothing to protect. */
class RestRedactionRoundTripSpec extends AnyWordSpec with Matchers {

  private val R = "[redacted]"

  private def carrying(value: String, more: Vector[String] = Vector.empty): HttpRequest = RestTokenRedaction.attach(HttpRequest(), value, more)
  private def scrub(text: String, value: String): String                               = RestTokenRedaction.scrub(carrying(value), text)

  "a value at the very end of the text" should {

    Seq("Pass12%", "Pass12\\", "Pas%2f1%", "Pass%2", "a%").foreach { value =>
      s"be redacted whole: $value" in {
        scrub(s"bad secret $value", value) shouldBe s"bad secret $R"
        scrub(s"bad secret $value.", value) shouldBe s"bad secret $R."
      }
      s"not reach a test message: $value" in {
        val request = carrying("tok-12345678", Vector(value))
        val body    = JsObject("message" -> JsString(s"bad secret $value")).compactPrint
        ConnectionTestFailure.forStatus(403, "application/json", body, None, request) should not include value
      }
    }

    "be redacted when cut inside one of its characters" in {
      scrub("t abcdefgh%C3", "abcdefgh\u00e9xyz") shouldBe s"t $R"
      scrub("t abcdefgh\\ud83d", "abcdefgh\ud83d\ude00xyz") shouldBe s"t $R"
      scrub("t abcdefgh\\ud83d\\u", "abcdefgh\ud83d\ude00xyz") shouldBe s"t $R"
    }

    // A body cut by the 4 KiB read inside a raw non-ASCII character decodes to replacement characters.
    "be redacted when the body read cut one of its raw characters in half" in {
      val value = "abcdefgh\u20acxyz"
      val cut   = new String(s"t $value".getBytes("UTF-8").take("t abcdefgh".length + 2), "UTF-8")
      cut should endWith("\ufffd")
      scrub(cut, value) shouldBe s"t $R"
      scrub("t abcdefgh\ufffd\ufffd", value) shouldBe s"t $R"
      // Too short to be taken as the value, and a replacement character that is not at the end.
      scrub("t abcdefg\ufffd", value) shouldBe "t abcdefg\ufffd"
      scrub("t abcdefgh\ufffd.", value) shouldBe "t abcdefgh\ufffd."
    }
  }

  "a value under two layers of escaping" should {
    "be redacted" in {
      scrub("""{"m":"{\"e\":\"tok-AAAABBBB\\u003d\\u003d\"}"}""", "tok-AAAABBBB==") shouldBe s"""{"m":"{\\"e\\":\\"$R\\"}"}"""
      scrub("""x tok-AA\\\/BB y""", "tok-AA/BB") shouldBe s"x $R y"
      scrub("x tok-AA%252FBB y", "tok-AA/BB") shouldBe s"x $R y"
    }

    // A fixed seed: the same values every run.
    "never be left readable, whatever the value, the two encoders and the place" in {
      val random = new Random(595)
      val alphabet = Vector("a", "b", "Z", "0", "9", "%", "\\", "+", "\"", "'", "/", " ", "=", "&", "<", ">", "u", "n", "\u00e9", "\u20ac", "\ud83d\ude00")
      val encoders = EchoSpellings.all
      (1 to 4000).foreach { _ =>
        val value               = Vector.fill(1 + random.nextInt(16))(alphabet(random.nextInt(alphabet.size))).mkString
        val (innerName, inner) = encoders(random.nextInt(encoders.size))
        val (outerName, outer) = encoders(random.nextInt(encoders.size))
        val spelled             = outer(inner(value))
        // The padding holds no character of the alphabet, so whatever is redacted came from the value.
        withClue(s"value=$value $innerName then $outerName: ") {
          scrub(s"$spelled~~", value) shouldBe s"$R~~"
          scrub(s"~~$spelled~~", value) shouldBe s"~~$R~~"
          scrub(s"~~$spelled", value) shouldBe s"~~$R"
        }
      }
    }
  }

  "the cost of one scrub" should {
    val Length = 4096
    def fill(piece: String): String = (piece * (Length / piece.length + 1)).take(Length)

    // Runs of backslashes that stay just short of matching: each reading of the run had to be followed.
    "stay small for the largest token over the longest error body, built to be hard" in {
      val bean = ManagementFactory.getThreadMXBean
      Seq((10, 20), (30, 60), (50, 100), (60, 120)).foreach { case (inToken, inText) =>
        val token = ("\\" * inToken + "x") * (16384 / (inToken + 1))
        val text  = fill("\\" * inText + "x").dropRight(1) + "~"
        scrub(text, token)
        val before = bean.getCurrentThreadCpuTime
        scrub(text, token)
        val spent = (bean.getCurrentThreadCpuTime - before) / 1000000
        withClue(s"$inToken/$inText took $spent ms: ")(spent should be < 100L)
      }
    }
  }

  "a request with no value to protect" should {
    val token = "ya29.abc/DEF+ghi-jkl"
    val pieces = Vector(token, token.take(10), "Bearer ", "Bearer", " ", "x", "{\"message\":\"", "\"}", "\\/", "%2F", "\u00e9", "[redacted]")

    // What the base commit did for these requests: each header value and each of its parts, literally, longest first.
    def literally(text: String, header: String): String =
      (Vector(header) ++ header.split("\\s+")).filter(_.length >= 4).distinct.sortBy(-_.length).foldLeft(text)((t, s) => t.replace(s, R))

    "read exactly as before, for a bearer and an api_key request" in {
      val random = new Random(10)
      val bearer = HttpRequest(headers = List(Authorization(OAuth2BearerToken(token))))
      val apiKey = HttpRequest(headers = List(RawHeader("X-Key", token)))
      (1 to 5000).foreach { _ =>
        val text = Vector.fill(1 + random.nextInt(8))(pieces(random.nextInt(pieces.size))).mkString
        ConnectionTestFailure.redact(text, bearer) shouldBe literally(text, s"Bearer $token")
        ConnectionTestFailure.redact(text, apiKey) shouldBe literally(text, token)
        assert(RestTokenRedaction.scrub(bearer, text) eq text)
      }
    }

    "show one [redacted] for an echoed header of a request that carries the token, as before" in {
      val request = RestTokenRedaction.attach(HttpRequest(headers = List(Authorization(OAuth2BearerToken(token)))), token)
      ConnectionTestFailure.redact(s"got Bearer $token here", request) shouldBe s"got $R here"
      ConnectionTestFailure.redact(s"Bearer Bearer $token", request) shouldBe s"$R $R"
    }
  }
}
