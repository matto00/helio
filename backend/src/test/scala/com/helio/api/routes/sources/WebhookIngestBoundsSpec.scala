package com.helio.api.routes.sources

import com.helio.testsupport.{Reply, RootLogCapture, SameHashNames, WebhookIngestFixture}
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers.RawHeader
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import spray.json._

import scala.concurrent.duration._

/** HEL-604 task 4.2: every bound of a delivery, its status, and that a refused delivery changes nothing. */
class WebhookIngestBoundsSpec extends WebhookIngestFixture {

  private val Good = """[{"name":"keep"}]"""

  /** A hook holding one stored delivery; each call is its own source, so the per-source limit never bites. */
  private def seeded(rootSelector: Option[String] = None): (String, String) = {
    val (id, token) = newHook(rootSelector)
    val first       = rootSelector.fold(Good)(s => s.split("\\.").foldRight(Good)((seg, acc) => s"""{"$seg":$acc}"""))
    post(id, token, first).status shouldBe 200
    id -> token
  }

  private def refused(status: Int, body: String, rootSelector: Option[String] = None): Reply = {
    val (id, token) = seeded(rootSelector)
    val before      = (storedPayloads(id), storedSchema(id))
    val reply       = post(id, token, body)
    reply.status shouldBe status
    (storedPayloads(id), storedSchema(id)) shouldBe before
    reply
  }

  private def messageOf(r: Reply): String = r.json.fields("message").asInstanceOf[JsString].value

  private def rows(n: Int): String = Vector.fill(n)("""{"a":1}""").mkString("[", ",", "]")
  private def columns(n: Int): String = (1 to n).map(i => s""""c$i":1""").mkString("[{", ",", "}]")
  private def nested(levels: Int): String = "[" + """{"a":""" * levels + "1" + "}" * levels + "]"

  "a delivery" should {
    "accept application/json and +json types only, and no content encoding" in {
      val (id, token) = seeded()
      val cloudevents = MediaType.applicationWithFixedCharset("cloudevents+json", HttpCharsets.`UTF-8`)
      send(delivery(id, Some(token), Good, ContentType(cloudevents))).status shouldBe 200
      send(delivery(id, Some(token), Good, ContentTypes.`text/plain(UTF-8)`)).status shouldBe 415
      send(delivery(id, Some(token), Good, extra = Seq(RawHeader("Content-Encoding", "gzip")))).status shouldBe 415
    }

    "be limited per source to 30 a minute, with Retry-After" in {
      val (id, token) = newHook()
      (1 to 30).foreach(_ => post(id, token, Good).status shouldBe 200)
      val over = post(id, token, Good)
      over.status shouldBe 429
      over.headers.map(_._1.toLowerCase) should contain("retry-after")
      val (other, otherTok) = newHook()
      post(other, otherTok, Good).status shouldBe 200
    }

    "refuse a declared or streamed body over 2 MiB with 413" in {
      val big = "[{\"a\":\"" + "x" * (3 * 1024 * 1024) + "\"}]"
      refused(413, big)
      val (id, token) = seeded()
      val chunks      = Source(big.grouped(64 * 1024).toVector).map(ByteString(_))
      send(streamed(id, token, chunks)).status shouldBe 413
      storedPayloads(id) should have size 1
    }

    "answer 408 to a sender that stops sending, within the read deadline" in {
      val (id, token) = seeded()
      val stalled     = Source.single(ByteString("[")).concat(Source.maybe[ByteString])
      val started     = System.nanoTime()
      send(streamed(id, token, stalled)).status shouldBe 408
      (System.nanoTime() - started).nanos should be < 15.seconds
      post(id, token, Good).status shouldBe 200
    }

    "refuse bytes that are not JSON, not UTF-8 or too deep with 400, never a 500" in {
      refused(400, """[{"a":""")
      refused(400, "")
      refused(400, nested(100))
      refused(400, """[{"a":1e99999999999}]""")
      val (id, token) = seeded()
      val bad = HttpRequest(HttpMethods.POST, ingestUri(id), entity = HttpEntity(ContentTypes.`application/json`, ByteString(Array[Byte]('[', '"', -1, '"', ']'))))
        .addHeader(bearer(token))
      send(bad).status shouldBe 400
      val (huge, hugeTok) = newHook()
      post(huge, hugeTok, """[{"a":1e400}]""").status shouldBe 200
    }

    "refuse what is not an object or an array of objects with 422" in {
      for (body <- Vector("1", "\"x\"", "null", "[1,2]", """[{"a":1},[]]""")) refused(422, body)
    }

    "refuse too many rows, columns or same-hash names with 422" in {
      refused(422, rows(10001))
      refused(422, columns(1001))
      refused(422, SameHashNames.sameHash(9).map(n => s""""$n":1""").mkString("[{", ",", "}]"))
      val (id, token) = newHook()
      post(id, token, rows(10000)).status shouldBe 200
      val (wide, wideTok) = newHook()
      post(wide, wideTok, columns(1000)).status shouldBe 200
    }

    // spray's parser reads U+FFFF as end of input: stored raw, the rows could not be parsed again.
    "refuse a U+FFFF in a value or a name and keep the earlier rows readable" in {
      // The six characters of the escape, as a sender writes them. The raw character is the same 422, checked separately below.
      val escape = "\\uffff"
      for (body <- Vector(s"""[{"a":"v$escape"}]""", s"""[{"a$escape":1}]""", s"""[{"o":{"b$escape":1}}]""")) {
        val (id, token) = seeded()
        val reply       = post(id, token, body)
        withClue(s"$body ${reply.body}")(reply.status shouldBe 422)
        previewRows(id) shouldBe Vector(JsObject("name" -> JsString("keep")))
      }
    }

    "refuse a raw U+FFFF, in a row or after a complete body, and store nothing of it" in {
      val raw = 0xffff.toChar.toString
      for (body <- Vector(s"""[{"a":1}]$raw,{"a":2}]""", s"""[{"a":"v$raw"}]""", s"""[{"a$raw":1}]""")) {
        val reply = refused(422, body)
        messageOf(reply) should include("U+FFFF")
      }
    }

    "refuse a U+0000, a U+FFFF or an unpaired surrogate in any name or value with one fixed 422" in {
      val replies = for {
        bad  <- Vector("\\u0000", "\\uffff", "\\ud800", "\\udc00")
        body <- Vector(s"""[{"a$bad":1}]""", s"""[{"o":{"b$bad":1}}]""", s"""[{"a":"v$bad"}]""", s"""[{"o":{"b":["v$bad"]}}]""")
      } yield refused(422, body)
      replies.map(_.body).distinct should have size 1
      val (id, token) = newHook()
      post(id, token, """[{"a":"\ud83d\ude00"}]""").status shouldBe 200
    }

    "apply the root selector and refuse one that does not match, quoting nothing from the payload" in {
      val (id, token) = seeded(Some("data.items"))
      post(id, token, """{"data":{"items":[{"z":1},{"z":2}]}}""").json.fields("rowCount") shouldBe JsNumber(2)
      previewRows(id) should have size 2
      val (miss, lines) = RootLogCapture.during(post(id, token, """{"data":{"secret-marker":[]}}"""))
      miss.status shouldBe 422
      // The delivery is refused and the rows are kept: the REST wording ("yielding zero rows") would be wrong here.
      val warned = lines.filter(_.contains("rootSelector 'data.items' did not match"))
      warned should not be empty
      all(warned) should (include("delivery refused") and not include "zero rows")
      messageOf(miss) should not include "secret-marker"
      messageOf(miss) should not include "items"
      storedPayloads(id) should have size 1
    }

    // Stored in `data_sources.config` (jsonb), which refuses U+0000; a lone surrogate could never match a delivered name.
    "be refused at create with the usual 400 when the root selector holds U+0000, U+FFFF or an unpaired surrogate" in {
      def create(selector: String): Reply = send(req(HttpMethods.POST, "/api/sources", userA,
        Some(s"""{"name":"s","type":"webhook","config":{"rootSelector":"$selector"}}""")))
      val usual = messageOf(create(""))
      for (bad <- Vector("a\\u0000", "a\\uffffb", "a.\\ud800", "\\udc00.b")) {
        val reply = create(bad)
        withClue(s"$bad ${reply.body}")(reply.status shouldBe 400)
        messageOf(reply) shouldBe usual
      }
      create("a\\ud83d\\ude00").status shouldBe 201
    }

    "take a single object as one row and an empty array as none, keeping the columns" in {
      val (id, token) = seeded()
      post(id, token, """{"name":"one","extra":true}""").json.fields("rowCount") shouldBe JsNumber(1)
      val schema = storedSchema(id)
      post(id, token, "[]").json.fields("rowCount") shouldBe JsNumber(0)
      previewRows(id) shouldBe empty
      storedSchema(id) shouldBe schema
    }

    "answer the same 401 before any limit is looked at when the token is wrong" in {
      val (id, _) = newHook()
      val wrong   = "helio_whk_wrong"
      send(delivery(id, Some(wrong), "[" * (3 * 1024 * 1024))).status shouldBe 401
      send(delivery(id, Some(wrong), Good, ContentTypes.`text/plain(UTF-8)`)).status shouldBe 401
    }

    "preview at most ten rows, flattened" in {
      val (id, token) = newHook()
      post(id, token, (1 to 12).map(i => s"""{"o":{"i":$i}}""").mkString("[", ",", "]")).status shouldBe 200
      val previewed = previewRows(id)
      previewed should have size 10
      previewed.head.asJsObject.fields.keySet shouldBe Set("o.i")
    }
  }
}
