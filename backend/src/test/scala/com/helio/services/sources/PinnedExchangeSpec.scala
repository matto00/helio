package com.helio.services.sources

import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, HttpRequest, HttpResponse}
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.InetAddress
import java.util.concurrent.atomic.AtomicBoolean
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future, Promise}

/** A response can still turn up after its request was aborted at the deadline: it is never read, and its entity is cancelled. */
class PinnedExchangeSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private implicit val system: ActorSystem[Nothing] = ActorSystem[Nothing](Behaviors.empty[Nothing], "pinned-exchange-spec")
  private implicit val ec: ExecutionContext         = system.executionContext

  override def afterAll(): Unit = { system.terminate(); super.afterAll() }

  "a response that arrives after the deadline" should {
    "be cancelled unread, the caller already answered" in {
      val response  = Promise[HttpResponse]()
      val cancelled = Promise[Unit]()
      val read      = new AtomicBoolean(false)
      // A body that never ends: only a cancel terminates it.
      val endless = Source.maybe[ByteString].watchTermination() { (_, done) => done.onComplete(_ => cancelled.trySuccess(())); () }

      val running = PinnedExchange[Unit](HttpRequest(uri = "http://late.test/x"), InetAddress.getByName("127.0.0.1"), 200.millis,
        sender = Some((_, _) => response.future)) { _ => read.set(true); Future.unit }

      a[PinnedExchange.DeadlinePassed] should be thrownBy Await.result(running.answer, 4.seconds)
      Await.result(running.ended, 1.second)
      cancelled.isCompleted shouldBe false
      response.success(HttpResponse(entity = HttpEntity.Chunked.fromData(ContentTypes.`application/json`, endless)))
      Await.result(cancelled.future, 4.seconds)
      read.get shouldBe false
    }
  }
}
