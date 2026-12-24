package com.helio.api.routes.assistant

import com.helio.infrastructure.ai.ClaudeModelCatalog
import com.helio.testsupport.{ConverseSocketHarness, DelayedReplyTransport}
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model.HttpMethods
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._
import spray.json.DefaultJsonProtocol._

import java.nio.file.{Files, Paths}
import java.util.UUID
import scala.concurrent.Await
import scala.concurrent.duration._
import scala.util.Try

/** HEL-2038 D8: a REAL bound server (the route testkit enforces no request timeout) over the real `ApiRoutes`, under a
 *  system whose Pekko default request-timeout is 4 s (the production 20 s, scaled down) and whose converse timeout is
 *  10 s (the production 270 s, scaled down). The model is a scheduler-delayed in-memory fake: no network, no billed call.
 *  What is measured is the ordering default < model delay < converse timeout; in runs pinned to one shared desktop core,
 *  request handling left at least half of each window unused (HEL-2251). */
class ConverseRequestTimeoutSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll with ConverseSocketHarness {

  override protected def serverConfigOverrides: String =
    "pekko.http.server.request-timeout = 4s\npekko.http.server.idle-timeout = 30s"
  override protected def socketSystemName: String = "converse-timeout-spec"

  private val ConverseTimeout = 10.seconds
  /** The binding under test, with the scaled-down default: the converses and the `/ask` call whose timeouts are measured. */
  private var binding: Http.ServerBinding = _

  /** The same route under [[setupRequestTimeout]] for setup calls (HEL-2251): the JVM's first request loads and compiles
   *  the route tree, which on a starved CI core can use most of the scaled-down default, or all of it. */
  private var setupBinding: Http.ServerBinding = _

  private val fixtureBody: JsValue =
    JsonParser(Files.readString(Paths.get("../shared-test-fixtures/converse-timeout/response.json")))

  override def beforeAll(): Unit = {
    super.beforeAll(); startHarness()
    val route = buildAskApi(ClaudeModelCatalog.HaikuId, converseTimeout = ConverseTimeout)
    binding = bindApi(route)
    setupBinding = bindApi(route, requestTimeout = Some(setupRequestTimeout))
    primeConverse()
  }

  /** One unmeasured converse (instant model reply), so the first measured one does not pay the path's cold start, which
   *  on a starved core was over a second of its own (HEL-2251). The converse route's own timeout applies here, on either
   *  binding. */
  private def primeConverse(): Unit = {
    val user = seedUser("owner")
    switch.current = new DelayedReplyTransport(0.seconds, "Primed.")(socketSystem)
    val id = newConversation(setupBinding, user)
    jsonOf(Await.result(converse(setupBinding, user, id, "hi", newKey()), setupAwait), 200)
  }

  override def afterAll(): Unit = {
    Await.result(binding.unbind(), 10.seconds)
    Await.result(setupBinding.unbind(), 10.seconds)
    stopHarness(); socketSystem.terminate(); super.afterAll()
  }

  private def corsHeaders(w: Wire): Set[(String, String)] =
    w.headers.collect { case (n, v) if n.toLowerCase.startsWith("access-control-") || n.equalsIgnoreCase("vary") => (n.toLowerCase, v) }.toSet

  private def newKey(): String = UUID.randomUUID().toString

  /** Polls the saved conversation until its `lastIdempotencyKey` is `key`; at most 20 polls, one second apart. */
  private def awaitLanded(user: String, id: String, key: String): JsObject = {
    var last: JsObject = JsObject.empty
    var tries          = 0
    while (tries < 20 && !last.fields.get("lastIdempotencyKey").contains(JsString(key))) {
      Thread.sleep(1000)
      tries += 1
      last = jsonOf(Await.result(callApi(setupBinding, HttpMethods.GET, s"/api/assistant-conversations/$id", user, None), setupAwait), 200)
    }
    last
  }

  "a converse turn longer than Pekko's default request-timeout but inside the converse timeout" should {
    "answer 200 with the reply" in {
      val user = seedUser("owner")
      switch.current = new DelayedReplyTransport(6.seconds, "Built it.")(socketSystem)
      val id   = newConversation(setupBinding, user)
      val wire = Await.result(converse(binding, user, id, "build a dashboard", newKey()), 30.seconds)
      wire.status shouldBe 200
      wire.json.asJsObject.fields("transcript").asInstanceOf[JsArray].elements should have size 2
    }
  }

  "a converse turn longer than the converse timeout" should {
    "answer a CORS-readable 503 CONVERSE_TIMEOUT, then land exactly once with one beta charge" in {
      // Reference: what a normal 200 converse carries for the same Origin.
      val quickUser = seedUser("beta")
      switch.current = new DelayedReplyTransport(0.seconds, "Quick.")(socketSystem)
      val quickId   = newConversation(setupBinding, quickUser)
      val quick     = Await.result(converse(binding, quickUser, quickId, "hi", newKey()), 30.seconds)
      quick.status shouldBe 200
      corsHeaders(quick) should not be empty

      val user = seedUser("beta")
      val slow = new DelayedReplyTransport(12.seconds, "Eventually.")(socketSystem)
      switch.current = slow
      val id   = newConversation(setupBinding, user)
      val key  = newKey()
      val wire = Await.result(converse(binding, user, id, "build a big dashboard", key), 30.seconds)
      info(s"timeout response: status=${wire.status} elapsedMs=${wire.elapsedMs} headers=${wire.headers} body=${wire.body}")

      wire.status shouldBe 503
      Try(JsonParser(wire.body)).toOption shouldBe Some(fixtureBody)
      corsHeaders(wire) shouldBe corsHeaders(quick)
      wire.elapsedMs should (be >= 9500L and be <= 12000L)

      val saved = awaitLanded(user, id, key)
      saved.fields("lastIdempotencyKey") shouldBe JsString(key)
      saved.fields("transcript").asInstanceOf[JsArray].elements should have size 2
      slow.calls.get shouldBe 1
      usageToday(user) shouldBe 1
    }
  }

  "a converse request without an Origin header that outlasts the converse timeout" should {
    "answer the same 503 with no Access-Control headers" in {
      val user = seedUser("beta")
      switch.current = new DelayedReplyTransport(12.seconds, "Eventually.")(socketSystem)
      val id   = newConversation(setupBinding, user)
      val wire = Await.result(converse(binding, user, id, "build a big dashboard", newKey(), origin = None), 30.seconds)
      wire.status shouldBe 503
      Try(JsonParser(wire.body)).toOption shouldBe Some(fixtureBody)
      corsHeaders(wire) shouldBe empty
    }
  }

  "another route on the same tree" should {
    "still end at the Pekko default (the raise is converse-only)" in {
      val owner = seedUser("owner")
      val board = seedBoard(owner)
      switch.current = new DelayedReplyTransport(8.seconds, "Nothing to report.")(socketSystem)
      val wire = Await.result(
        callApi(binding, HttpMethods.POST, s"/api/dashboards/$board/ask", owner, Some("""{"question":"What is the amount?"}""")),
        30.seconds
      )
      wire.status shouldBe 503
      wire.elapsedMs should (be >= 3500L and be <= 5500L)
    }
  }
}
