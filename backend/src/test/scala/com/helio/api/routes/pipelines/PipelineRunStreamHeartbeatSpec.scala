package com.helio.api.routes.pipelines

import com.typesafe.config.ConfigFactory
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model.{HttpRequest, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Directives.pathPrefix
import org.apache.pekko.stream.scaladsl.Sink
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import com.helio.domain.model.{AuthenticatedUser, Pipeline, PipelineId, UserId}
import com.helio.infrastructure.persistence.pipelines.{OutputRepository, PipelineRepository}
import com.helio.services.pipelines.PipelineRunService
import com.helio.spark.PipelineRunCache

import java.util.concurrent.{ConcurrentLinkedQueue, CountDownLatch, TimeUnit}
import java.util.concurrent.atomic.AtomicBoolean
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.concurrent.duration.{DurationInt, FiniteDuration}
import scala.jdk.CollectionConverters._

/** HEL-1643 -- an idle run-events subscription must survive the server's connection idle-timeout.
 *
 *  This binds a real server (the route testkit has no connection layer, and idle-timeout is a server-connection
 *  setting) whose `pekko.http.server.idle-timeout` is short, opens the stream with a real HTTP client, publishes
 *  nothing, and asserts the stream is still open and has received comment frames after several idle-timeouts. */
class PipelineRunStreamHeartbeatSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private val idleTimeout       = 2.seconds
  private val heartbeatInterval = 500.milliseconds

  private implicit val system: ActorSystem[Any] = ActorSystem[Any](
    Behaviors.empty[Any],
    "run-events-heartbeat-spec",
    ConfigFactory
      .parseString(s"pekko.http.server.idle-timeout = ${idleTimeout.toMillis}ms\npekko.http.client.idle-timeout = 30s")
      .withFallback(ConfigFactory.load())
  )
  private implicit val ec: ExecutionContext = system.executionContext

  override def afterAll(): Unit = {
    system.terminate()
    super.afterAll()
  }

  private val pipelineId = "00000000-0000-0000-0000-0000000016a3"

  /** A run service whose only working part is the access check the route makes (no DB). */
  private def runService(registry: PipelineRunRegistry): PipelineRunService = {
    val repo = new PipelineRepository(null, null) {
      override def findByIdShared(id: PipelineId, callerOpt: Option[AuthenticatedUser]): Future[Option[Pipeline]] =
        Future.successful(Some(null.asInstanceOf[Pipeline]))
    }
    new PipelineRunService(repo, null, null, null, new PipelineRunCache(), registry, null, null,
      outputRepo = new OutputRepository(null))
  }

  /** Binds the route on a real server (ephemeral port), runs `test`, and always unbinds. */
  private def withServer(interval: FiniteDuration)(test: (PipelineRunRegistry, Int) => Unit): Unit = {
    val registry = new PipelineRunRegistry()(system)
    val route = new PipelineRunStreamRoutes(
      runService(registry),
      AuthenticatedUser(UserId("00000000-0000-0000-0000-000000000001")),
      interval
    ).routes
    val binding = Await.result(Http().newServerAt("127.0.0.1", 0).bind(pathPrefix("api")(route)), 10.seconds)
    try test(registry, binding.localAddress.getPort)
    finally Await.result(binding.unbind(), 10.seconds)
  }

  "RunEventsHeartbeat.Interval" should {
    "stay well under Pekko's default 60 s server idle-timeout" in {
      RunEventsHeartbeat.Interval should be <= 30.seconds
    }
  }

  "GET /pipelines/:id/run-events on a real server" should {
    "send a comment frame as soon as it opens, so a buffering proxy flushes the response headers at once" in {
      // Vite's dev proxy only forwards response headers with the first body byte: an idle stream with no bytes looks
      // like a hang (and a 502 on a drop) until then. The heartbeat interval is far longer than this test's wait.
      withServer(30.seconds) { (registry, port) =>
      val first = new CountDownLatch(1)
      val seen  = new ConcurrentLinkedQueue[String]()
      Http()
        .singleRequest(HttpRequest(uri = s"http://127.0.0.1:$port/api/pipelines/$pipelineId/run-events"))
        .foreach(_.entity.dataBytes.runWith(Sink.foreach { b => seen.add(b.utf8String); first.countDown() }))

      first.await(1, TimeUnit.SECONDS) shouldBe true
      seen.peek() should startWith(":")
      registry.publish(pipelineId, RunStatusEvent("succeeded"))
      }
    }

    "stay open past the idle-timeout with heartbeats, then still deliver the terminal event and complete" in {
      withServer(heartbeatInterval) { (registry, port) =>

      val chunks    = new ConcurrentLinkedQueue[String]()
      val completed = new AtomicBoolean(false)
      val failed    = new AtomicBoolean(false)
      val finished  = new CountDownLatch(1)
      Http()
        .singleRequest(HttpRequest(uri = s"http://127.0.0.1:$port/api/pipelines/$pipelineId/run-events"))
        .foreach { response =>
          response.status shouldBe StatusCodes.OK
          response.entity.dataBytes
            .runWith(Sink.foreach(b => chunks.add(b.utf8String)))
            .onComplete { r =>
              if (r.isSuccess) completed.set(true) else failed.set(true)
              finished.countDown()
            }
        }

      // Three idle-timeouts with nothing published: an un-kept-alive stream is reset at ~2 s.
      Thread.sleep((idleTimeout * 3).toMillis)

      withClue(s"closed early (completed=${completed.get}, failed=${failed.get}, chunks=${chunks.asScala.toList}): ") {
        finished.getCount shouldBe 1L
      }
      chunks.asScala.exists(_.startsWith(":")) shouldBe true

      registry.publish(pipelineId, RunStatusEvent("succeeded", rowCount = Some(1), runId = Some("r1")))
      finished.await(10, TimeUnit.SECONDS) shouldBe true
      completed.get shouldBe true
      val body = chunks.asScala.mkString
      body should include("event: run-status")
      body should include("\"status\":\"succeeded\"")
      }
    }
  }
}
