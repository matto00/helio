package com.helio.api.routes.sources

import com.helio.infrastructure.crypto.TokenHashing
import com.helio.testsupport.{Reply, RootLogCapture, WebhookIngestFixture}
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers.{Cookie, RawHeader}
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** HEL-604 tasks 4.1 and 4.5: the ingest endpoint is gated by the source's own token, refusals cannot be told apart, the token opens nothing
 *  else and appears in no other response, audit row or log line. */
class WebhookIngestAuthSpec extends WebhookIngestFixture {

  private val Rows = """[{"name":"a","n":1}]"""

  private def comparable(r: Reply): (Int, String, Vector[(String, String)]) =
    (r.status, r.body, r.headers.filterNot(_._1.equalsIgnoreCase("date")))

  "a delivery with the source's token" should {
    "be stored and counted, with no session and no CSRF header" in {
      val (id, token) = newHook()
      val reply       = post(id, token, Rows)
      reply.status shouldBe 200
      reply.json.fields("rowCount") shouldBe JsNumber(1)
      reply.json.fields.keySet should contain("receivedAt")
      storedPayloads(id) should have size 1
      previewRows(id) shouldBe Vector(JsObject("name" -> JsString("a"), "n" -> JsNumber(1)))
    }

    "ignore a session cookie" in {
      val (id, token) = newHook()
      val request     = delivery(id, Some(token), Rows).addHeader(Cookie("helio_session" -> "tok-b"))
      send(request).status shouldBe 200
    }
  }

  "every refusal" should {
    "be one byte-identical 401 that changes no row" in {
      val (id, token)       = newHook()
      val (other, otherTok) = newHook()
      val replaced          = mint(userA, id)
      val current           = mint(userA, id)
      val (revokedId, revokedTok) = newHook()
      send(req(HttpMethods.DELETE, s"/api/data-sources/$revokedId/ingest-token", userA)).status shouldBe 204
      val dataset = UUID.randomUUID().toString
      await(privilegedDb.run(
        sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
               VALUES ($dataset, 'ds', 'dataset', '{}', $userA::uuid, now(), now())"""
      ))
      await(privilegedDb.run(sqlu"INSERT INTO webhook_ingest_tokens (data_source_id, token_hash, created_at) VALUES ($dataset, ${TokenHashing.sha256Hex("helio_whk_dataset")}, now())"))
      val offOwner = createSource(userA)
      val offTok   = mint(userA, offOwner)
      await(privilegedDb.run(sqlu"UPDATE data_sources SET owner_id = $userC::uuid WHERE id = $offOwner"))

      val cases: Vector[HttpRequest] = Vector(
        delivery(id, None, Rows),
        delivery(id, None, Rows, extra = Seq(RawHeader("Authorization", "Basic abc"))),
        delivery(id, None, Rows, extra = Seq(RawHeader("Authorization", "Bearer"))),
        delivery(id, Some("helio_whk_unknown"), Rows),
        delivery(id, Some(token), Rows),
        delivery(id, Some(replaced), Rows),
        delivery(revokedId, Some(revokedTok), Rows),
        delivery(id, Some(patRaw), Rows),
        delivery(id, Some(otherTok), Rows),
        delivery(UUID.randomUUID().toString, Some(current), Rows),
        delivery("not-a-source", Some(current), Rows),
        delivery(dataset, Some("helio_whk_dataset"), Rows),
        delivery(offOwner, Some(offTok), Rows),
        HttpRequest(HttpMethods.POST, s"${ingestUri(id)}?token=$current&authorization=$current", entity = jsonEntity(Rows)),
        delivery(id, None, s"""{"token":"$current"}""")
      )
      val replies = cases.map(send)
      replies.head.status shouldBe 401
      replies.head.body.parseJson shouldBe JsObject("message" -> JsString("Unauthorized"))
      replies.map(comparable).distinct should have size 1
      Vector(id, other, revokedId, offOwner).foreach(storedPayloads(_) shouldBe empty)
      post(id, current, Rows).status shouldBe 200
    }

    "be decided without reading the body" in {
      val (id, _) = newHook()
      val pulled  = new AtomicInteger(0)
      val chunks  = Source.repeat(ByteString("[")).map { b => pulled.incrementAndGet(); b }
      val request = HttpRequest(HttpMethods.POST, ingestUri(id), entity = HttpEntity(ContentTypes.`application/json`, chunks))
        .addHeader(bearer("helio_whk_wrong"))
      send(request).status shouldBe 401
      pulled.get shouldBe 0
    }
  }

  "a failed lookup" should {
    "answer 503 with Retry-After for the token, and for the owner's flag, never 401" in {
      val (id, token) = newHook()
      await(superDb.run(sqlu"ALTER TABLE webhook_ingest_tokens RENAME TO webhook_ingest_tokens_away"))
      val tokenFailed = try post(id, token, Rows) finally await(superDb.run(sqlu"ALTER TABLE webhook_ingest_tokens_away RENAME TO webhook_ingest_tokens"))
      tokenFailed.status shouldBe 503
      tokenFailed.headers.map(_._1.toLowerCase) should contain("retry-after")

      await(superDb.run(sqlu"ALTER TABLE users RENAME COLUMN tier TO tier_away"))
      val tierFailed = try post(id, token, Rows) finally await(superDb.run(sqlu"ALTER TABLE users RENAME COLUMN tier_away TO tier"))
      tierFailed.status shouldBe 503
      tierFailed.headers.map(_._1.toLowerCase) should contain("retry-after")
      storedPayloads(id) shouldBe empty
    }
  }

  "the ingest token" should {
    "open no other route" in {
      val (_, token) = newHook()
      send(HttpRequest(HttpMethods.GET, "/api/data-sources").addHeader(bearer(token))).status shouldBe 401
      send(HttpRequest(HttpMethods.POST, "/api/hooks/run", entity = jsonEntity("{}")).addHeader(bearer(token))).status shouldBe 401
    }

    "be shown once, stored only as a hash and absent from every other answer, audit row and log line" in {
      val (body, lines) = RootLogCapture.during {
        val id     = createSource(userA)
        val minted = mintReply(userA, id)
        minted.status shouldBe 201
        minted.headers.map { case (k, v) => k.toLowerCase -> v } should contain("cache-control" -> "no-store")
        val token = minted.json.fields("token").asInstanceOf[JsString].value
        token should startWith("helio_whk_")
        token.length should be >= 43
        post(id, token, Rows).status shouldBe 200
        post(id, "helio_whk_wrong", Rows).status shouldBe 401
        send(req(HttpMethods.DELETE, s"/api/data-sources/$id/ingest-token", userA)).status shouldBe 204
        val others = Vector(
          send(req(HttpMethods.GET, "/api/data-sources", userA)),
          send(req(HttpMethods.GET, s"/api/data-sources/$id/ingest-token", userA)),
          send(req(HttpMethods.PATCH, s"/api/data-sources/$id", userA, Some("""{"name":"renamed"}"""))),
          send(req(HttpMethods.GET, s"/api/sources/$id/preview", userA))
        )
        others.foreach(_.status shouldBe 200)
        (id, token, others.map(_.body) ++ auditRows())
      }
      val (_, token, texts) = body
      val hash              = TokenHashing.sha256Hex(token)
      // The value itself: nowhere, at any level.
      (texts ++ lines).filter(t => t.contains(token) || t.contains(token.drop(10))) shouldBe empty
      // Its hash: nowhere except Slick's DEBUG statement line, which prints the bound values of every query (session and access token hashes
      // alike) and is below the production level.
      (texts ++ lines.filterNot(_.contains("PreparedStatement@"))).filter(_.contains(hash)) shouldBe empty
      lines.exists(_.contains("PreparedStatement@")) shouldBe true
    }

    "answer its status without the value, and record creation and revocation" in {
      val (id, token) = newHook()
      post(id, token, Rows).status shouldBe 200
      val status = send(req(HttpMethods.GET, s"/api/data-sources/$id/ingest-token", userA)).json
      status.fields("active") shouldBe JsBoolean(true)
      status.fields.keySet should contain allOf ("createdAt", "lastUsedAt", "lastDelivery")
      status.fields("lastDelivery").asJsObject.fields("rowCount") shouldBe JsNumber(1)
      send(req(HttpMethods.DELETE, s"/api/data-sources/$id/ingest-token", userA)).status shouldBe 204
      send(req(HttpMethods.DELETE, s"/api/data-sources/$id/ingest-token", userA)).status shouldBe 204
      val after = send(req(HttpMethods.GET, s"/api/data-sources/$id/ingest-token", userA)).json
      after.fields("active") shouldBe JsBoolean(false)
      after.fields.keySet should contain("lastDelivery")
      after.fields.keySet should not contain "createdAt"
      val audited = auditRows().filter(_.contains(id))
      audited.count(_.contains("data_source.ingest_token.create")) shouldBe 1
      audited.count(_.contains("data_source.ingest_token.revoke")) shouldBe 2
    }

    "be managed only by the owner's session" in {
      val (id, token) = newHook()
      for ((method, expected) <- Vector(HttpMethods.GET -> 404, HttpMethods.POST -> 404, HttpMethods.DELETE -> 404))
        send(req(method, s"/api/data-sources/$id/ingest-token", userB)).status shouldBe expected
      post(id, token, Rows).status shouldBe 200

      for (method <- Vector(HttpMethods.POST, HttpMethods.DELETE))
        send(HttpRequest(method, s"/api/data-sources/$id/ingest-token").addHeader(bearer(patRaw))).status shouldBe 403
      post(id, token, Rows).status shouldBe 200

      endSession(userA)
      try {
        mintReply(userA, id).status shouldBe 401
        post(id, token, Rows).status shouldBe 200
      } finally seedSession(userA)
    }
  }

  "the webhookSource flag" should {
    "hide create and token creation from a user it is off for, and keep revoke, status and reads when turned off later" in {
      val body = """{"name":"hook","type":"webhook","config":{}}"""
      val off  = send(req(HttpMethods.POST, "/api/sources", userC, Some(body)))
      off.status shouldBe 403
      off.json.fields("code") shouldBe JsString("FEATURE_OFF")

      val (id, token) = newHook()
      post(id, token, Rows).status shouldBe 200
      await(privilegedDb.run(sqlu"UPDATE users SET tier = 'free' WHERE id = $userA::uuid"))
      try {
        post(id, token, """[{"name":"b"}]""").status shouldBe 401
        mintReply(userA, id).status shouldBe 403
        previewRows(id) should have size 1
        send(req(HttpMethods.GET, s"/api/data-sources/$id/ingest-token", userA)).status shouldBe 200
        send(req(HttpMethods.DELETE, s"/api/data-sources/$id/ingest-token", userA)).status shouldBe 204
      } finally await(privilegedDb.run(sqlu"UPDATE users SET tier = 'owner' WHERE id = $userA::uuid"))
    }
  }

  "a webhook source" should {
    "be created empty, refuse pull operations and a bad root selector" in {
      val create = send(req(HttpMethods.POST, "/api/sources", userA, Some("""{"name":"h","type":"webhook","config":{}}""")))
      create.status shouldBe 201
      create.body should not include "helio_whk_"
      val id = create.json.fields("source").asJsObject.fields("id").asInstanceOf[JsString].value
      previewRows(id) shouldBe empty

      send(req(HttpMethods.POST, s"/api/sources/$id/refresh", userA)).status shouldBe 400
      send(req(HttpMethods.POST, s"/api/data-sources/$id/refresh", userA)).status shouldBe 400
      send(req(HttpMethods.PATCH, s"/api/data-sources/$id", userA, Some("""{"config":{"rootSelector":"x"}}"""))).status shouldBe 400
      for (path <- Vector("infer", "test")) {
        val reply = send(req(HttpMethods.POST, s"/api/sources/$path", userA, Some("""{"type":"webhook","config":{}}""")))
        reply.status shouldBe 400
        reply.body should include("next delivery")
      }
      for (bad <- Vector("", "a..b", ".a", "a.", "x" * 201)) {
        val body = JsObject("name" -> JsString("h"), "type" -> JsString("webhook"), "config" -> JsObject("rootSelector" -> JsString(bad))).compactPrint
        send(req(HttpMethods.POST, "/api/sources", userA, Some(body))).status shouldBe 400
      }
    }

    "show its delivered columns on every response that carries the source" in {
      val (id, token) = newHook()
      post(id, token, """[{"o":{"sku":"a"},"qty":2}]""").status shouldBe 200
      def columnsOf(source: JsObject): Vector[String] = source.fields("inferredSchema") match {
        case JsArray(fields) => fields.map(_.asJsObject.fields("name").asInstanceOf[JsString].value)
        case other           => fail(s"inferredSchema is $other")
      }
      val listed = send(req(HttpMethods.GET, "/api/data-sources", userA)).json.fields("items").asInstanceOf[JsArray].elements.map(_.asJsObject)
      columnsOf(listed.find(_.fields("id") == JsString(id)).get) shouldBe Vector("o.sku", "qty")
      val renamed = send(req(HttpMethods.PATCH, s"/api/data-sources/$id", userA, Some("""{"name":"renamed"}""")))
      renamed.status shouldBe 200
      columnsOf(renamed.json) shouldBe Vector("o.sku", "qty")
    }

    "take its deliveries and token with it when it is deleted" in {
      val (id, token) = newHook()
      post(id, token, Rows).status shouldBe 200
      send(req(HttpMethods.DELETE, s"/api/data-sources/$id", userA)).status shouldBe 204
      storedPayloads(id) shouldBe empty
      await(privilegedDb.run(sql"SELECT count(*) FROM webhook_ingest_tokens WHERE data_source_id = $id".as[Int].head)) shouldBe 0
      post(id, token, Rows).status shouldBe 401
    }
  }
}
