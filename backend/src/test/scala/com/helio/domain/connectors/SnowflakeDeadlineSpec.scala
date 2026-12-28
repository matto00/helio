package com.helio.domain.connectors

import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, HttpResponse}
import org.apache.pekko.pattern
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.util.concurrent.ConcurrentLinkedQueue
import scala.concurrent.duration._
import scala.concurrent.{Future, Promise}
import scala.jdk.CollectionConverters._

/** HEL-542 D3 and D4: every way a read can end gives back its slot, body reservation, rows and connection, and sends one cancel exactly when its
 *  statement was not finished. */
class SnowflakeDeadlineSpec extends AnyWordSpec with Matchers with SnowflakeDriverSupport {

  /** Long enough for a submit and its first polls on a loaded two-core machine; nothing below asserts how fast they were. */
  private val Short = 3.seconds

  /** One whole read before any short deadline, so class loading does not fall inside one. */
  override def beforeAll(): Unit = {
    super.beforeAll()
    reset(standard())
    run(new TestDriver()).isRight shouldBe true
  }

  private def never: Future[HttpResponse] = Promise[HttpResponse]().future

  private def released(d: TestDriver): Unit = {
    eventually(d.pools.held == ((0L, 0, 0L)))
    d.pools.held shouldBe ((0L, 0, 0L))
  }

  private def settled(): Unit = Thread.sleep(300)

  "a statement still running at the deadline" should {
    "end in the timeout message and get exactly one cancel" in {
      reset(standard(s => accepted(s.handle)))
      val d   = new TestDriver(total = Short)
      val out = run(d)
      out shouldBe Left(SnowflakeConnectorDriver.timeoutMessage(Short))
      out.left.toOption.get should include("warehouse")
      eventually(cancels.nonEmpty) shouldBe true
      settled()
      cancels.map(_.handle) shouldBe List(submits.head.handle)
      // The cancel is well formed: method and path with that statement's handle, a token the stub verified, and the content type.
      cancels.map(c => (c.requestLine, c.token.split('.').length, c.contentType, c.problem)) shouldBe
        List((s"POST /api/v2/statements/${submits.head.handle}/cancel", 3, "application/json", None))
      // What was left when the submit was built, never more than the read's own limit.
      submits.head.body.fields("timeout").toString.toInt should (be >= 1 and be <= 3)
      released(d)
    }

    "carry the time left as a server-side timeout in whole seconds, rounded up and at least one" in {
      for ((left, seconds) <- Seq(3.seconds -> 3, 2001.millis -> 3, 1200.millis -> 2, 1000.millis -> 1, 1.millis -> 1, Duration.Zero -> 1))
        withClue(s"$left: ")(SnowflakeStatements.timeoutSeconds(left) shouldBe seconds)
    }

    "be cancelled for a test, a schema read and a preview, at the interactive deadline" in {
      for (read <- Seq[TestDriver => Future[Either[String, Any]]](
          _.testConnection(cfg(), ConnectorResolveContext.Owned(caller)),
          _.inferSchemaFor(cfg(), caller.id),
          _.preview(cfg(), caller.id)
        )) {
        reset(standard(s => accepted(s.handle)))
        val d = new TestDriver(total = 30.seconds, interactive = Short)
        await(read(d)) shouldBe Left(SnowflakeConnectorDriver.timeoutMessage(Short))
        eventually(cancels.size == 1) shouldBe true
        released(d)
      }
    }

    "answer the same, without delay, when the cancel is refused or gets no answer" in {
      val refused: Future[HttpResponse] = Future.successful(failure(422, "x", "no such statement"))
      for (cancelReply <- Seq(refused, never)) {
        reset(s => s.kind match {
          case "cancel" => cancelReply
          case _        => Future.successful(accepted(s.handle))
        })
        val d       = new TestDriver(total = Short)
        val started = System.nanoTime()
        run(d) shouldBe Left(SnowflakeConnectorDriver.timeoutMessage(Short))
        (System.nanoTime() - started).nanos should be < Short + 3.seconds
        eventually(cancels.nonEmpty) shouldBe true
        settled()
        cancels should have size 1
        released(d)
      }
    }
  }

  "a finished statement or one that never started" should {
    "not be cancelled, and give everything back, for each ending" in {
      val endings: Seq[(String, Seen => Future[HttpResponse])] = Seq(
        "success"            -> standard(),
        "401 on submit"      -> (s => Future.successful(failure(401, "390144", "bad token", s.handle))),
        "422"                -> standard(s => failure(422, "000904", "boom", s.handle)),
        "408"                -> standard(s => failure(408, "000630", "statement timeout", s.handle)),
        "incomplete result"  -> standard(s => jsonReply(resultBody(s.handle, idName, Nil, code = "391908"))),
        "a limit error"      -> standard(s => result(s.handle, Seq(column("A", "text"), column("A", "text")), Nil)),
        // The cut comes a moment after the head, so the status has arrived before the connection breaks.
        "a cut body"         -> standard(s => HttpResponse(entity = HttpEntity.Chunked.fromData(ContentTypes.`application/json`,
          Source.single(ByteString(resultBody(s.handle, idName, someRows(0, 3)).dropRight(20)))
            .concat(Source.future(pattern.after(2.seconds)(Future.failed[ByteString](new RuntimeException("cut")))(sfSystem))))))
      )
      for ((name, script) <- endings) withClue(name) {
        reset(script)
        val d   = new TestDriver(total = 30.seconds)
        val out = run(d)
        out.isRight shouldBe (name == "success")
        settled()
        cancels shouldBe empty
        released(d)
      }
    }
  }

  "a status request that fails while the statement runs" should {
    "cancel it" in {
      for (status <- Seq(401, 500)) {
        reset(standard(s => failure(status, "x", "no", s.handle)))
        val d = new TestDriver()
        run(d).isLeft shouldBe true
        eventually(cancels.nonEmpty) shouldBe true
        cancels.map(_.handle) shouldBe List(submits.head.handle)
        released(d)
      }
    }
  }

  "a silent server" should {
    /** A server that answers only what `respond` sends, and sees the client close its connection. */
    def withServer(respond: (StallingServer.Request, StallingServer.Connection) => Unit)(body: (StallingServer, TestDriver) => Unit): Unit = {
      val server = new StallingServer(respond)
      try body(server, new TestDriver(total = Short, origin = s"http://127.0.0.1:${server.port}"))
      finally server.close()
    }

    "end a read whose submit is never answered, closing the connection and sending no cancel" in {
      withServer((_, _) => ()) { (server, d) =>
        run(d) shouldBe Left(SnowflakeConnectorDriver.timeoutMessage(Short))
        server.clientClosedWithin(5.seconds) shouldBe true
        server.requests should have size 1
        released(d)
      }
    }

    "end a read that stops in the middle of a partition, giving back its rows and connection" in {
      val heads = new ConcurrentLinkedQueue[String]()
      val first = resultBody("01a2b3c4-00000001", idName, someRows(0, 3), partitions = 2)
      def reply(body: String, declared: Int): String =
        s"HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: $declared\r\n\r\n$body"
      var submitted = 0
      withServer { (request, connection) =>
        heads.add(request.requestLine)
        if (request.requestLine.contains("partition=1")) connection.send(reply("""{"data":[["7","n7"],""", 500))
        else {
          submitted += 1
          connection.send(reply(first, first.length))
        }
      } { (server, d) =>
        run(d) shouldBe Left(SnowflakeConnectorDriver.timeoutMessage(Short))
        server.clientClosedWithin(5.seconds, _.requestLine.contains("partition=1")) shouldBe true
        heads.asScala.exists(_.contains("cancel")) shouldBe false
        d.kept.size shouldBe 0
        released(d)
      }
    }
  }
}
