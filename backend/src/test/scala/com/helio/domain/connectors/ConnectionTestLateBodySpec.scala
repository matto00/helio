package com.helio.domain.connectors

import com.helio.services.sources.ContentSourceSupport
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.http.scaladsl.model._
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import scala.concurrent.duration._
import scala.concurrent.Await

/** HEL-1025, then HEL-2253: a server that answers after the test deadline. The connection is closed AT the deadline, so the late response never
 *  arrives and its body (endless here) cannot hold anything. The cancel of a response that still races the abort is `PinnedExchangeSpec`'s. */
class ConnectionTestLateBodySpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private implicit val system: ActorSystem[Nothing] = ActorSystem[Nothing](Behaviors.empty[Nothing], "late-body-spec")

  override def afterAll(): Unit = { system.terminate(); super.afterAll() }

  private val issuer = new RestRequestIssuer(ContentSourceSupport.defaultResolveHost, (_, _) => false)

  "a server that would answer after the test deadline" should {
    "see the connection closed shortly after the deadline, before it has sent its endless body" in {
      // Headers 600 ms in, well after the 200 ms deadline, then a body that never ends.
      val server = new StallingServer((_, c) => {
        Thread.sleep(600)
        c.send(StallingServer.head("500 Internal Server Error", 1000000000L))
        c.trickle("x" * 100000, 20.millis)
      })
      try {
        val request = HttpRequest(uri = s"http://127.0.0.1:${server.port}/late-endless")
        val result  = Await.result(issuer.issueTest(request, deadline = 200.millis), 10.seconds)
        result shouldBe Left("The server did not respond within 200 milliseconds.")
        server.clientClosedWithin(4.seconds) shouldBe true
      } finally server.close()
    }
  }
}
