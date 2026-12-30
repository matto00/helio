package com.helio.api.routes.pipelines

import com.helio.api.http.{AuthDirectives, SessionCookies}
import com.helio.domain.model.{AuthenticatedUser, PipelineId, UserId}
import com.helio.infrastructure.crypto.TokenHashing
import com.helio.infrastructure.persistence.auth.{ApiTokenRepository, SlickUserSessionRepository}
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineRunRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.services.auth.ApiTokenService
import com.helio.services.ratelimit.AccountSlots
import com.helio.testsupport.{JsonSchemaValidation, TwoUserRlsApiFixture}
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers.{Authorization, Cookie, OAuth2BearerToken, `Retry-After`}
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.stream.{Materializer, SystemMaterializer}
import org.apache.pekko.stream.scaladsl.{Framing, Sink, SinkQueueWithCancel}
import org.apache.pekko.util.ByteString
import org.scalatest.concurrent.Eventually
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.UUID
import java.util.concurrent.atomic.{AtomicInteger, AtomicLong}
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.concurrent.duration.{Deadline, DurationInt}

/** HEL-2276 D4/D5: access while a shared run stream is open, and the stream's lifetime and number. The real route, real
 *  sessions, tokens, grants and access query; only the times are shortened and the clock is the spec's own. */
class DashboardRunEventsAccessSpec extends TwoUserRlsApiFixture with Eventually {

  private def ec: ExecutionContext = executor
  private implicit lazy val mat: Materializer    = SystemMaterializer(system.toTyped).materializer

  private lazy val pipelineRepo = new PipelineRepository(ctx, new DataSourceRepository(ctx)(ec))(ec)
  private lazy val runRepo      = new PipelineRunRepository(ctx)(ec)
  private lazy val sessions     = new SlickUserSessionRepository(superDb)(ec)
  private lazy val tokens       = new ApiTokenRepository(ctx)(ec)
  private lazy val auth         = new AuthDirectives(sessions, Some(tokens))(ec)
  private lazy val registry     = new PipelineRunRegistry()(system.toTyped)

  /** One stream route with its own slots, clock and counters. */
  private final class Server(
      slots: AccountSlots = new AccountSlots(20),
      settings: RunEventsSettings => RunEventsSettings = identity,
      failAccess: () => Boolean = () => false
  ) {
    val clock         = new AtomicLong(0L)
    val accessQueries = new AtomicInteger(0)

    private val times = settings(RunEventsSettings(heartbeat = 5.seconds, checkEvery = 1.hour, nanoTime = () => clock.get))

    def pastStale(): Unit = { clock.addAndGet(6.seconds.toNanos); () }

    private val handler: HttpRequest => Future[HttpResponse] = Route.toFunction(
      auth.authenticate { user =>
        new DashboardRunEventsRoutes(
          user, auth.credentialRecheck(user),
          ids => {
            accessQueries.incrementAndGet()
            if (failAccess()) Future.failed(new IllegalStateException("database down"))
            else pipelineRepo.accessibleIds(ids, user)
          },
          runRepo.latestFinishedInternalBatch, registry, slots, times
        ).routes
      }
    )(system.toTyped)

    def post(credential: HttpHeader, ids: Seq[String]): HttpResponse = await(handler(
      HttpRequest(HttpMethods.POST, "/run-events").addHeader(credential).withEntity(
        ContentTypes.`application/json`, JsObject("pipelineIds" -> JsArray(ids.map(JsString(_)).toVector)).compactPrint)
    ))

    /** An open stream whose `latest-runs` frame has been read. */
    def open(credential: HttpHeader, ids: String*): Stream = {
      val res = post(credential, ids)
      res.status shouldBe StatusCodes.OK
      val stream = new Stream(res)
      stream.next().map(_._1) shouldBe Some("latest-runs")
      stream
    }
  }

  private final class Stream(res: HttpResponse) {
    private val frames: SinkQueueWithCancel[String] =
      res.entity.dataBytes.via(Framing.delimiter(ByteString("\n\n"), 1 << 20)).map(_.utf8String).runWith(Sink.queue[String]())

    /** The next event as (name, data), skipping comment frames; `None` once the stream has ended. Fails after 10 s, so a
     *  stream that wrongly stays open is reported then and not at its own end. */
    def next(): Option[(String, JsObject)] = next(10.seconds.fromNow)

    private def next(deadline: Deadline): Option[(String, JsObject)] = Await.result(frames.pull(), deadline.timeLeft) match {
      case None                         => None
      case Some(f) if f.startsWith(":") => next(deadline)
      case Some(f) =>
        val Array(event, data) = f.split("\n", 2)
        val json               = data.stripPrefix("data: ").parseJson
        JsonSchemaValidation.validationErrors(schema, json.compactPrint) shouldBe empty
        Some(event.stripPrefix("event: ") -> json.asJsObject)
    }

    def nextPipeline(): Option[String] = next().map(_._2.fields("pipelineId").asInstanceOf[JsString].value)
    def cancel(): Unit                 = frames.cancel()
  }

  private lazy val schema = JsonSchemaValidation.compile("pipelines/run-events-frame.schema.json")

  private def run(pipeline: String, status: String = "succeeded"): Unit =
    registry.publish(pipeline, RunStatusEvent(status, errorLog = Some("must not be sent"), runId = Some(UUID.randomUUID().toString)))

  private def pipelineOf(owner: String): String = {
    val id = UUID.randomUUID().toString
    await(superDb.run(sqlu"INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($id, 'p', $owner::uuid, now(), now())"))
    id
  }

  private def grant(pipeline: String, grantee: String, role: String): Unit = {
    await(superDb.run(sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
                             VALUES ('pipeline', $pipeline, $grantee::uuid, $role, now())"""))
    ()
  }

  private def session(user: String): (HttpHeader, String) = {
    val raw  = UUID.randomUUID().toString
    val hash = TokenHashing.sha256Hex(raw)
    await(superDb.run(sqlu"""INSERT INTO user_sessions (token_hash, user_id, created_at, expires_at)
                             VALUES ($hash, $user::uuid, now(), now() + interval '1 day')"""))
    Cookie(SessionCookies.Name -> raw) -> hash
  }

  private def signOut(hash: String): Unit = { await(superDb.run(sqlu"DELETE FROM user_sessions WHERE token_hash = $hash")); () }

  private def pat(user: String): (HttpHeader, String) = {
    val raw = ApiTokenService.TokenPrefix + UUID.randomUUID().toString.replace("-", "")
    val id  = UUID.randomUUID().toString
    await(superDb.run(sqlu"""INSERT INTO api_tokens (id, user_id, token_hash, name, created_at)
                             VALUES ($id::uuid, $user::uuid, ${ApiTokenService.sha256Hex(raw)}, 't', now())"""))
    Authorization(OAuth2BearerToken(raw)) -> id
  }

  private def gone(pipeline: String): Unit =
    eventually(timeout(3.seconds))(registry.subscriberCountForTest(pipeline) shouldBe 0)

  "accessibleIds" should {
    "agree with findByIdShared for the owner, an editor, a viewer, a stranger and an unknown id" in {
      val pipeline = pipelineOf(userA)
      grant(pipeline, userB, "editor")
      val viewed  = pipelineOf(userA)
      grant(viewed, userB, "viewer")
      val unknown = UUID.randomUUID().toString
      val ids     = Seq(pipeline, viewed, unknown)
      for (user <- Seq(userA, userB, userC)) {
        val caller = AuthenticatedUser(UserId(user))
        val single = ids.filter(id => await(pipelineRepo.findByIdShared(PipelineId(id), Some(caller))).isDefined)
        await(pipelineRepo.accessibleIds(ids.map(PipelineId(_)).toSet, caller)).map(_.value) shouldBe single.toSet
      }
      await(pipelineRepo.accessibleIds(ids.map(PipelineId(_)).toSet, AuthenticatedUser(UserId(userB)))).map(_.value) shouldBe
        Set(pipeline, viewed)
    }
  }

  "an open run stream" should {

    "carry every finished run without error text, stay open, and not ask again within 5 seconds of the last check" in {
      val server = new Server()
      val (cookie, _) = session(userA)
      val a, b = pipelineOf(userA)
      val stream = server.open(cookie, a, b)
      run(a); run(b, "failed"); run(a, "dry_run")
      val events = Vector.fill(3)(stream.next().get)
      events.map(_._2.fields("pipelineId")) shouldBe Vector(JsString(a), JsString(b), JsString(a))
      events.map(_._2.fields.keySet).toSet shouldBe Set(Set("pipelineId", "runId", "status"))
      server.accessQueries.get shouldBe 1
      stream.cancel()
      gone(a); gone(b)
    }

    "stop sending a pipeline whose share was removed, unsubscribe it, and keep the others" in {
      val server = new Server()
      val (cookie, _) = session(userB)
      val shared = pipelineOf(userA)
      grant(shared, userB, "viewer")
      val own    = pipelineOf(userB)
      val stream = server.open(cookie, shared, own)
      run(shared)
      stream.nextPipeline() shouldBe Some(shared)

      await(superDb.run(sqlu"DELETE FROM resource_permissions WHERE resource_id = $shared"))
      server.pastStale()
      run(shared); run(own)
      stream.nextPipeline() shouldBe Some(own)
      registry.subscriberCountForTest(shared) shouldBe 0
      stream.cancel()
    }

    "send nothing and end once the user has signed out" in {
      val server = new Server()
      val (cookie, hash) = session(userA)
      val a      = pipelineOf(userA)
      val stream = server.open(cookie, a)
      signOut(hash)
      server.pastStale()
      run(a)
      stream.next() shouldBe None
      gone(a)
    }

    "send nothing and end once the session has expired" in {
      val server = new Server()
      val (cookie, hash) = session(userA)
      val a      = pipelineOf(userA)
      val stream = server.open(cookie, a)
      await(superDb.run(sqlu"UPDATE user_sessions SET expires_at = now() - interval '1 second' WHERE token_hash = $hash"))
      server.pastStale()
      run(a)
      stream.next() shouldBe None
    }

    "end an idle stream at the next periodic check after sign-out" in {
      val server = new Server(settings = _.copy(checkEvery = 100.millis))
      val (cookie, hash) = session(userA)
      val a      = pipelineOf(userA)
      val stream = server.open(cookie, a)
      signOut(hash)
      stream.next() shouldBe None
      gone(a)
    }

    "end once an access token is revoked, having never written its last use when asking again" in {
      val server = new Server()
      val (bearer, tokenId) = pat(userA)
      val a      = pipelineOf(userA)
      val stream = server.open(bearer, a)
      def lastUsed = await(superDb.run(sql"SELECT last_used_at::text FROM api_tokens WHERE id = $tokenId::uuid".as[Option[String]].head))
      // the request's own authentication records the use, in the background
      eventually(timeout(3.seconds))(lastUsed should not be empty)
      val atOpen = lastUsed
      server.pastStale()
      run(a)
      stream.nextPipeline() shouldBe Some(a)
      lastUsed shouldBe atOpen

      await(superDb.run(sqlu"DELETE FROM api_tokens WHERE id = $tokenId::uuid"))
      server.pastStale()
      run(a)
      stream.next() shouldBe None
    }

    "end without sending when the access check itself fails" in {
      @volatile var down = false
      val server = new Server(failAccess = () => down)
      val (cookie, _) = session(userA)
      val a      = pipelineOf(userA)
      val stream = server.open(cookie, a)
      down = true
      server.pastStale()
      run(a)
      stream.next() shouldBe None
      gone(a)
    }

    "keep sending after the user's tier changes" in {
      val server = new Server()
      val (cookie, _) = session(userC)
      val a      = pipelineOf(userC)
      val stream = server.open(cookie, a)
      await(superDb.run(sqlu"UPDATE users SET tier = 'beta' WHERE id = $userC::uuid"))
      server.pastStale()
      run(a)
      stream.nextPipeline() shouldBe Some(a)
      stream.cancel()
    }

    "ask the page to reopen and then end itself, leaving nothing registered" in {
      val slots  = new AccountSlots(20)
      val server = new Server(slots, _.copy(reopenAfter = 300.millis, endAfter = 900.millis))
      val (cookie, _) = session(userA)
      val a      = pipelineOf(userA)
      val stream = server.open(cookie, a)
      stream.next().map(_._1) shouldBe Some("reopen")
      stream.next().map(_._1) should (be(None) or be(Some("reopen")))
      gone(a)
      eventually(timeout(3.seconds))(slots.inUse(userA) shouldBe 0)
    }

    "be refused with 429 past 20 per account, by session or token alike, until one closes" in {
      val slots  = new AccountSlots(DashboardRunEventsRoutes.MaxStreamsPerAccount)
      val server = new Server(slots)
      val (cookie, _) = session(userA)
      val a      = pipelineOf(userA)
      val open   = Vector.fill(20)(server.open(cookie, a))

      val (bearer, _) = pat(userA)
      val refused     = server.post(bearer, Seq(a))
      refused.status shouldBe StatusCodes.TooManyRequests
      refused.header[`Retry-After`].map(_.value) shouldBe Some("30")
      refused.discardEntityBytes()

      open.head.cancel()
      eventually(timeout(3.seconds))(slots.inUse(userA) shouldBe 19)
      (open.tail :+ server.open(bearer, a)).foreach(_.cancel())
      eventually(timeout(3.seconds))(slots.inUse(userA) shouldBe 0)
    }

    "give the place back when the answer is never read" in {
      val slots  = new AccountSlots(20)
      val server = new Server(slots, _.copy(unreadAfter = 100.millis))
      val (cookie, _) = session(userA)
      val a      = pipelineOf(userA)
      server.post(cookie, Seq(a)).status shouldBe StatusCodes.OK
      eventually(timeout(3.seconds))(slots.inUse(userA) shouldBe 0)
      gone(a)
    }
  }
}
