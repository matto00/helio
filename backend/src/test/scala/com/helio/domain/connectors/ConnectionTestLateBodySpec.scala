package com.helio.domain.connectors

import com.helio.services.sources.ContentSourceSupport
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.server.Directives._
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import scala.concurrent.duration._
import scala.concurrent.{Await, Promise}
import scala.util.Try

/** HEL-1025 (cycle 3): a response that arrives after the test deadline has already been answered, so its body is
 *  never read. It must be cancelled (the connection released), not drained: an endless or slow upstream body would
 *  otherwise hold a pool connection with no limit. */
class ConnectionTestLateBodySpec extends AnyWordSpec with Matchers with HelioRouteTest with BeforeAndAfterAll {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped

  private var binding: Http.ServerBinding = _
  /** Completes when the server-side body stream ends for any reason (a client cancel closes it); never completes while a client keeps reading. */
  private val bodyStreamEnded = Promise[Unit]()

  private val issuer = new RestRequestIssuer(ContentSourceSupport.defaultResolveHost, (_, _) => false)

  override def beforeAll(): Unit = {
    super.beforeAll()
    val endless = Source
      .repeat(ByteString("x" * 512))
      .throttle(50, 1.second)
      .watchTermination() { (_, done) => done.onComplete(_ => bodyStreamEnded.trySuccess(()))(system.dispatcher); () }
    val routes = withRequestTimeout(Duration.Inf) {
      path("late-endless") {
        // Headers arrive after the 200 ms test deadline; the body never ends.
        onComplete(delayed(600.millis)) { _ =>
          complete(HttpResponse(StatusCodes.InternalServerError, entity = HttpEntity.Chunked.fromData(ContentTypes.`text/html(UTF-8)`, endless)))
        }
      }
    }
    binding = Await.result(Http().newServerAt("localhost", 0).bind(routes), 10.seconds)
  }

  override def afterAll(): Unit = {
    Await.ready(binding.unbind(), 10.seconds)
    super.afterAll()
  }

  private def delayed(d: FiniteDuration) = {
    val p = Promise[Int]()
    system.scheduler.scheduleOnce(d)(p.success(1))(system.dispatcher)
    p.future
  }

  "a response arriving after the test deadline" should {
    "have its endless body cancelled, so the connection is released (not drained without bound)" in {
      val request = HttpRequest(uri = s"http://localhost:${binding.localAddress.getPort}/late-endless")
      val result  = Await.result(issuer.issueTest(request, deadline = 200.millis), 10.seconds)
      result shouldBe Left("The server did not respond within 200 milliseconds.")
      // Headers land ~600 ms in; give the cancel a generous 4 s. A drain keeps the stream alive indefinitely.
      Try(Await.result(bodyStreamEnded.future, 4.seconds)).isSuccess shouldBe true
    }
  }
}
