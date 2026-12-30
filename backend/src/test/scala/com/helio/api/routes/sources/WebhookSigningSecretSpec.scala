package com.helio.api.routes.sources

import com.helio.infrastructure.crypto.TokenHashing
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.services.auth.EncryptedSecretBackend
import com.helio.testsupport.{Reply, RootLogCapture, SwitchableMasterKeys, WebhookSigningFixture}
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import slick.jdbc.GetResult
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.nio.charset.StandardCharsets.UTF_8
import java.util.UUID
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future, Promise}

/** HEL-2271 task 4.4: the signing secret is set by its owner's session, stored only encrypted, answered at most once, and gone with what it signs. */
class WebhookSigningSecretSpec extends WebhookSigningFixture {

  private val Body = """[{"a":1}]"""

  private def path(id: String) = s"/api/data-sources/$id/signing-secret"

  private def string(o: JsObject, field: String): String = o.fields(field).asInstanceOf[JsString].value

  /** The capture and the two secrets of the "appear in no other answer" test, kept for the last test of the spec. */
  private var wholeSpec: Option[RootLogCapture.Capture] = None
  private var loggedNever                               = Vector.empty[String]
  private var lastGuardedCall                           = System.nanoTime()

  private def holdsASecret(text: String): Boolean = loggedNever.exists(value => text.contains(value) || text.contains(value.drop(10)))

  override def afterAll(): Unit = { wholeSpec.foreach(_.close()); super.afterAll() }

  "creating a secret" should {
    "answer GitHub's once, with no-store, and never a pasted Stripe one" in {
      val github = createSigned("github")
      val made   = secretReply(github, None)
      made.status shouldBe 201
      made.headers.map { case (k, v) => k.toLowerCase -> v } should contain("cache-control" -> "no-store")
      string(made.json, "secret") should fullyMatch regex "helio_whs_[A-Za-z0-9_-]{43}"
      val stripe = createSigned("stripe")
      val value  = stripeSecret()
      val pasted = secretReply(stripe, Some("  " + value + " "))
      pasted.status shouldBe 201
      pasted.json.fields.keySet shouldBe Set("createdAt")
      pasted.body should not include value
      // The stored value is the trimmed one.
      postSigned("stripe", stripe, value, Body).status shouldBe 200
    }

    "be refused to a token, another user, the wrong kind of source, a user with the flag off and an ended session" in {
      val github = createSigned("github")
      val pat    = send(HttpRequest(HttpMethods.POST, path(github)).addHeader(bearer(patRaw)))
      pat.status shouldBe 403
      send(HttpRequest(HttpMethods.DELETE, path(github)).addHeader(bearer(patRaw))).status shouldBe 403
      secretReply(github, None, userB).status shouldBe 404
      send(req(HttpMethods.DELETE, path(github), userB)).status shouldBe 404
      val (tokenSource, _) = newHook()
      secretReply(tokenSource, None).status shouldBe 400
      send(req(HttpMethods.DELETE, path(tokenSource), userA)).status shouldBe 400
      mintReply(userA, github).status shouldBe 400
      send(req(HttpMethods.DELETE, s"/api/data-sources/$github/ingest-token", userA)).status shouldBe 400
      privileged(sqlu"UPDATE users SET tier = 'free' WHERE id = $userA::uuid")
      try {
        secretReply(github, None).status shouldBe 403
        send(req(HttpMethods.DELETE, path(github), userA)).status shouldBe 204
      } finally { privileged(sqlu"UPDATE users SET tier = 'owner' WHERE id = $userA::uuid"); () }
      endSession(userA)
      try secretReply(github, None).status shouldBe 401 finally seedSession(userA)
      signingLinks(github) shouldBe 0
      secretRows(github) shouldBe 0
    }

    "refuse an unknown service at create, and keep the service on the source" in {
      val body  = """{"name":"h","type":"webhook","config":{"service":"shopify"}}"""
      val reply = send(req(HttpMethods.POST, "/api/sources", userA, Some(body)))
      reply.status shouldBe 400
      reply.body should include("github")
      reply.body should not include "shopify"
      val id     = createSigned("stripe", Some("data.object"))
      val listed = send(req(HttpMethods.GET, "/api/data-sources", userA)).json.fields("items").asInstanceOf[JsArray].elements.map(_.asJsObject)
      listed.find(_.fields("id") == JsString(id)).get.fields("config") shouldBe
        JsObject("rootSelector" -> JsString("data.object"), "service" -> JsString("stripe"))
      send(req(HttpMethods.PATCH, s"/api/data-sources/$id", userA, Some("""{"config":{"service":"github"}}"""))).status shouldBe 400
    }

    "answer a bad Stripe body with fixed text that never holds the value" in {
      val id     = createSigned("stripe")
      val marker = "Zq9marker"
      val bodies = Vector(
        s"""{"secret":"sk_$marker"}""", s"""{"secret":"${"whsec"}_$marker ${"x" * 260}"}""", s"""{"secret":123456789$marker""",
        """{"secret":987654321}""", s"""{"secret":["${"whsec"}_$marker"]}""", s"""{"secret":"${"whsec"}_$marker""", s"""["${"whsec"}_$marker"]""",
        "{}", "", s"""{"secret":"${"whsec"}_$marker\\né"}""", s"""{"other":"${"whsec"}_$marker"}""")
      val (replies, lines) = RootLogCapture.during(bodies.map(b => send(req(HttpMethods.POST, path(id), userA, Some(b)))))
      replies.map(_.status).distinct shouldBe Vector(400)
      replies.map(_.body).distinct should have size 1
      (replies.map(_.body) ++ lines ++ auditRows()).filter(t => t.contains(marker) || t.contains("987654321")) shouldBe empty
      signingLinks(id) shouldBe 0
    }

    "answer 503 and store nothing when the value cannot be encrypted" in {
      val id = createSigned("github")
      masterKeys.missing = true
      try {
        val reply = secretReply(id, None)
        reply.status shouldBe 503
        reply.headers.map(_._1.toLowerCase) should contain("retry-after")
      } finally masterKeys.missing = false
      signingLinks(id) shouldBe 0
      secretRows(id) shouldBe 0
    }
  }

  "a stored secret" should {
    "be encrypted, under the source's name, and appear in no other answer, audit row or log line" in {
      wholeSpec = Some(RootLogCapture.open()) // stays open: the last test reads it again
      val result = {
        val (github, secret) = newSigned("github")
        val (stripe, pasted) = newSigned("stripe")
        postSigned("github", github, secret, Body).status shouldBe 200
        postSigned("stripe", stripe, pasted, Body).status shouldBe 200
        send(signed(github, githubHeaders("wrong", Body), Body)).status shouldBe 401
        val others = Vector(github, stripe).flatMap { id =>
          Vector(
            send(req(HttpMethods.GET, "/api/data-sources", userA)),
            send(req(HttpMethods.GET, s"/api/data-sources/$id/ingest-token", userA)),
            send(req(HttpMethods.PATCH, s"/api/data-sources/$id", userA, Some("""{"name":"renamed"}"""))),
            send(req(HttpMethods.GET, s"/api/sources/$id/preview", userA)),
            send(req(HttpMethods.DELETE, path(id), userA))
          )
        }
        (Vector(github -> secret, stripe -> pasted), others.map(_.body) ++ auditRows())
      }
      lastGuardedCall = System.nanoTime()
      val (secrets, texts) = result
      loggedNever = secrets.map(_._2)
      val lines = wholeSpec.get.lines
      (texts ++ lines).filter(holdsASecret) shouldBe empty
      val audited = auditRows()
      secrets.foreach { case (id, _) =>
        audited.count(a => a.contains(id) && a.contains("data_source.signing_secret.create")) shouldBe 1
        audited.count(a => a.contains(id) && a.contains("data_source.signing_secret.revoke")) shouldBe 1
      }
    }

    "hold only ciphertext" in {
      val (id, secret) = newSigned("github")
      val stored = privileged(sql"SELECT ciphertext FROM connector_credentials WHERE name = ${"webhook:" + id}".as[Array[Byte]](
        GetResult(_.nextBytes())).head)
      new String(stored, UTF_8) should not include secret.drop(10)
      stored.length should be >= secret.length
    }

    "be readable under row-level security by its owner only" in {
      val (id, _) = newSigned("github")
      val count   = sql"SELECT count(*) FROM webhook_signing_secrets WHERE data_source_id = $id".as[Int].head
      await(ctx.withUserContext(userA)(count)) shouldBe 1
      await(ctx.withUserContext(userB)(count)) shouldBe 0
      await(ctx.withUserContext(userB)(sqlu"DELETE FROM webhook_signing_secrets WHERE data_source_id = $id")) shouldBe 0
      an[Exception] should be thrownBy await(ctx.withUserContext(userB)(
        sqlu"UPDATE webhook_signing_secrets SET data_source_id = $id WHERE data_source_id = $id".andThen(
          sqlu"""INSERT INTO webhook_signing_secrets (data_source_id, credential_id, created_at)
                 SELECT $id, id, now() FROM connector_credentials LIMIT 1""").andThen(
          sqlu"""INSERT INTO webhook_signing_secrets (data_source_id, credential_id, created_at)
                 VALUES ($id, gen_random_uuid(), now())""")))
    }

    "still verify after the master key is rotated and the rewrap job has run" in {
      val (id, secret) = newSigned("github")
      val rotating     = SwitchableMasterKeys.provider("k2" -> 'b', Some("k1" -> 'a'))
      val repo         = new ConnectorCredentialRepository(ctx, new EncryptedSecretBackend(rotating))(ExecutionContext.global)
      await(repo.rewrapAllBelow("k2", rotating)) should be >= 1
      masterKeys.current = SwitchableMasterKeys.provider("k2" -> 'b')
      try postSigned("github", id, secret, Body).status shouldBe 200
      finally {
        val back = SwitchableMasterKeys.provider("k1" -> 'a', Some("k2" -> 'b'))
        await(new ConnectorCredentialRepository(ctx, new EncryptedSecretBackend(back))(ExecutionContext.global).rewrapAllBelow("k1", back))
        masterKeys.current = SwitchableMasterKeys.provider("k1" -> 'a')
      }
    }

    "be replaced at once, clearing the last result, and keeping one encrypted row" in {
      val (id, first) = newSigned("github")
      postSigned("github", id, first, Body).status shouldBe 200
      statusOf(id).fields.keySet should contain("lastResult")
      val second = string(secretReply(id, None).json, "secret")
      second should not be first
      statusOf(id).fields.keySet should contain noneOf ("lastResult", "lastUsedAt", "lastLimitedAt")
      postSigned("github", id, first, Body).status shouldBe 401
      postSigned("github", id, second, Body).status shouldBe 200
      signingLinks(id) shouldBe 1
      secretRows(id) shouldBe 1
    }
  }

  /** A signed delivery whose body is held open: `release` sends the rest, which makes the whole body the signed one. */
  private def held(id: String, secret: String, event: String = "issues"): (Future[Reply], () => Unit) = {
    val whole  = """[{"late":1}]"""
    val rest   = Promise[ByteString]()
    val entity = HttpEntity(ContentTypes.`application/json`, Source.single(ByteString(whole.take(3))).concat(Source.future(rest.future)))
    val request = githubHeaders(secret, whole, event).foldLeft(HttpRequest(HttpMethods.POST, ingestUri(id), entity = entity))(_ addHeader _)
    (sendF(request), () => { rest.success(ByteString(whole.drop(3))); () })
  }

  "a delivery whose secret changes while its body is being sent" should {
    "be answered 401 and keep the rows, whether replaced or removed" in {
      for (change <- Vector[String => Unit](id => { secretReply(id, None); () }, id => { send(req(HttpMethods.DELETE, path(id), userA)); () })) {
        val (id, secret) = newSigned("github")
        postSigned("github", id, secret, Body).status shouldBe 200
        val (pending, release) = held(id, secret)
        Thread.sleep(500)
        change(id)
        release()
        Await.result(pending, 20.seconds).status shouldBe 401
        storedPayloads(id) shouldBe Vector(Body)
      }
    }
  }

  // Verification reads the secret after the body, so a change while the body is sent is caught there. This is the later window: after the
  // verification and before the write, which the write itself must close.
  "a delivery whose secret is replaced after it was verified" should {
    "be answered 401 by the write, and keep the rows" in {
      val (id, secret) = newSigned("github")
      postSigned("github", id, secret, Body).status shouldBe 200
      val pool   = newPool(None, size = 1)
      val holder = pool.source.createConnection()
      try {
        holder.setAutoCommit(false)
        // The write waits here for the source lock, with the delivery already verified.
        holder.createStatement().execute(s"SELECT 1 FROM data_sources WHERE id = '$id' FOR UPDATE")
        val pending = sendF(signed(id, githubHeaders(secret, """[{"late":1}]"""), """[{"late":1}]"""))
        Thread.sleep(1500)
        pending.isCompleted shouldBe false
        val replacement = UUID.randomUUID().toString
        holder.createStatement().execute(
          s"""INSERT INTO connector_credentials (id, user_id, name, key_id, wrapped_data_key, nonce_dek, ciphertext, nonce_value)
              VALUES ('$replacement'::uuid, '$userA'::uuid, 'webhook:$id', 'k1', ''::bytea, ''::bytea, ''::bytea, ''::bytea)""")
        holder.createStatement().execute(
          s"UPDATE webhook_signing_secrets SET credential_id = '$replacement'::uuid WHERE data_source_id = '$id'")
        holder.commit()
        Await.result(pending, 20.seconds).status shouldBe 401
        storedPayloads(id) shouldBe Vector(Body)
      } finally {
        holder.close()
        pool.close()
      }
    }
  }

  "removing what a secret signs" should {
    def gone(id: String): Unit = { signingLinks(id) shouldBe 0; secretRows(id) shouldBe 0; () }

    "leave no encrypted copy after a revoke, which answers 204 also when there is none" in {
      val (id, secret) = newSigned("github")
      send(req(HttpMethods.DELETE, path(id), userA)).status shouldBe 204
      send(req(HttpMethods.DELETE, path(id), userA)).status shouldBe 204
      gone(id)
      postSigned("github", id, secret, Body).status shouldBe 401
      statusOf(id).fields("active") shouldBe JsBoolean(false)
    }

    "leave none after the source is deleted" in {
      val (id, _) = newSigned("stripe")
      secretRows(id) shouldBe 1
      send(req(HttpMethods.DELETE, s"/api/data-sources/$id", userA)).status shouldBe 204
      gone(id)
    }

    "leave none after a tagged teardown" in {
      val (id, _) = newSigned("github")
      val tag     = "hel2271-teardown"
      privileged(sqlu"UPDATE data_sources SET tag = $tag WHERE id = $id")
      send(req(HttpMethods.POST, "/api/workspace/teardown", userA, Some(s"""{"tag":"$tag"}"""))).status shouldBe 200
      privileged(sql"SELECT count(*) FROM data_sources WHERE id = $id".as[Int].head) shouldBe 0
      gone(id)
    }

    "leave none after the user is deleted" in {
      val user = UUID.randomUUID().toString
      privileged(sqlu"INSERT INTO users (id, email, created_at, tier) VALUES ($user::uuid, ${s"$user@helio.test"}, now(), 'owner')")
      val source = UUID.randomUUID().toString
      privileged(sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
                        VALUES ($source, 's', 'webhook', '{"service":"github"}', $user::uuid, now(), now())""")
      val credential = UUID.randomUUID().toString
      privileged(sqlu"""INSERT INTO connector_credentials (id, user_id, name, key_id, wrapped_data_key, nonce_dek, ciphertext, nonce_value)
                        VALUES ($credential::uuid, $user::uuid, ${"webhook:" + source}, 'k1', ''::bytea, ''::bytea, ''::bytea, ''::bytea)""")
      privileged(sqlu"INSERT INTO webhook_signing_secrets (data_source_id, credential_id, created_at) VALUES ($source, $credential::uuid, now())")
      privileged(sqlu"DELETE FROM users WHERE id = $user::uuid")
      gone(source)
    }
  }

  // Keep this test LAST in the file (ScalaTest runs them in order): a line about either secret can be written after the test that made them ended.
  "the whole spec" should {
    "never have logged either secret of the no-other-answer test, however late the line" in {
      RootLogCapture.awaitLateLines(lastGuardedCall)
      loggedNever should have size 2
      val lines = wholeSpec.get.lines
      lines should not be empty
      lines.filter(holdsASecret) shouldBe empty
    }
  }
}
