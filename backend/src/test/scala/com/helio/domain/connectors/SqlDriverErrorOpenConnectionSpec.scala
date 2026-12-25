package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.{DataSourceId, SqlSource, SqlSourceConfig, UserId}
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.net.InetAddress
import java.time.Instant
import java.util.concurrent.Executors
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext}
import scala.util.{Success, Try}

/** HEL-2256: a driver error from any call on an open connection is an ordinary failure (before the rows are complete) or keeps the
 *  rows (after them); either way the rows claim is released and the connection is closed, never reused. */
class SqlDriverErrorOpenConnectionSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private val threads = Executors.newFixedThreadPool(2)
  private implicit val ec: ExecutionContext = ExecutionContext.fromExecutor(threads)
  override def afterAll(): Unit = { threads.shutdownNow(); () }

  private val resolve: String => Try[Array[InetAddress]] = _ => Success(Array(InetAddress.getByName("127.0.0.1")))
  private val admit: (String, InetAddress) => Boolean    = (_, _) => false

  private val config = SqlSourceConfig("postgresql", "db.example.com", 1, "app", "reader", "pw", "SELECT pg_backend_pid() AS v")

  private def source(id: String = "s1"): SqlSource =
    SqlSource(DataSourceId(id), "n", UserId("u1"), Instant.now(), Instant.now(), config)

  /** Caught here so the assertion reports it. */
  private def caught[T](body: => T): Either[Throwable, T] =
    try Right(body)
    catch { case t: Throwable => Left(t) }

  private final class World(bounds: SqlPoolBounds = SqlPoolBounds(), clock: () => Long = () => System.currentTimeMillis()) {
    val server   = new FakePgJdbc.Server()
    val registry = new SqlPoolRegistry(bounds, clock, server.opener)
    val rows     = new WeightedReadPool(SourceReadLimits.SourceRowsPoolBytes)
    val claim    = SqlRowsClaim(rows, () => ClaimBudget.requestDeadline(1.second))

    def read(id: String = "s1"): Either[String, Seq[Map[String, JsValue]]] =
      Await.result(SqlConnectorDriver.executePooled(source(id), 10, resolve, admit, registry, claim = claim), 5.seconds)

    def pid(res: Either[String, Seq[Map[String, JsValue]]]): String = res match {
      case Right(found) => found.head("v").toString
      case Left(msg)    => fail(s"expected rows, got $msg")
    }

    def readUnpooled(open: FakePgJdbc.Session): Either[String, Seq[Map[String, JsValue]]] =
      Await
        .result(SqlConnectorDriver.readOn(config, 10, SqlReadCaps.default, null, claim)(() => open.conn), 5.seconds)
        .left
        .map(SqlFailureMessage(_))

    /** Arms the first connection the pool opens (the fake counts a session before it configures it). */
    def raiseOnOpen(steps: String*): Unit = server.configure = s => if (server.openCount == 1) s.raiseAt = steps.toSet

    /** The first connection is gone, the claim is back, nothing is kept, and the next read runs on a new connection. */
    def assertDiscardedAndUsable(steps: String*): Unit = {
      val first = server.sessions.head
      first.raised.toSet shouldBe steps.toSet
      first.closed shouldBe true
      rows.inUse shouldBe 0L
      registry.idleCount(DataSourceId("s1")) shouldBe 0
      server.configure = _ => ()
      pid(read()) shouldBe JsString(server.sessions.last.pid.toString).toString
      server.openCount shouldBe 2
    }
  }

  "a driver error before the rows are complete" should {
    Seq("unwrap" -> "the session check", "query" -> "the query", "rows" -> "the row loop").foreach { case (step, name) =>
      s"in $name fail the read with the curated message and discard the connection" in {
        val w = new World()
        w.raiseOnOpen(step)
        w.read() shouldBe Left("SQL execution failed")
        w.assertDiscardedAndUsable(step)
      }
    }

    "in the query of an unpooled read fail it with the curated message and close the connection" in {
      val w    = new World()
      val open = w.server.seed()
      open.raiseAt = Set("query")
      w.readUnpooled(open) shouldBe Left("SQL execution failed")
      open.closed shouldBe true
      w.rows.inUse shouldBe 0L
    }
  }

  "a driver error while cleaning up a finished read" should {
    Seq(
      "resultClose"    -> "the result close",
      "statementClose" -> "the statement close",
      "rollback"       -> "the rollback",
      "discard"        -> "the pool reset",
      "resetClose"     -> "the pool reset's statement close"
    ).foreach { case (step, name) =>
      s"in $name keep the rows and discard the connection" in {
        val w = new World()
        w.raiseOnOpen(step)
        w.pid(w.read()) shouldBe JsString(w.server.sessions.head.pid.toString).toString
        w.assertDiscardedAndUsable(step)
      }
    }

    "in a result close whose abort also fails still close the connection" in {
      val w = new World()
      w.raiseOnOpen("resultClose", "abort")
      w.read().isRight shouldBe true
      w.assertDiscardedAndUsable("resultClose", "abort")
    }

    "in the connection close try abort next" in {
      val w = new World()
      w.raiseOnOpen("discard", "close")
      w.read().isRight shouldBe true
      w.assertDiscardedAndUsable("discard", "close")
    }

    Seq("rollback" -> "rollback", "close" -> "connection close", "statementClose" -> "statement close").foreach { case (step, name) =>
      s"in the $name of an unpooled read keep the rows and close the connection" in {
        val w    = new World()
        val open = w.server.seed()
        open.raiseAt = Set(step)
        w.readUnpooled(open).isRight shouldBe true
        open.raised shouldBe List(step)
        open.closed shouldBe true
        w.rows.inUse shouldBe 0L
      }
    }
  }

  "a driver error on an idle pooled connection" should {

    Seq("discard" -> "reset", "resetClose" -> "reset's statement close", "isClosed" -> "liveness check").foreach { case (step, name) =>
      s"in the borrow's $name be answered with a new connection" in {
        val w     = new World()
        val first = w.pid(w.read())
        w.server.sessions.head.raiseAt = Set(step)
        w.pid(w.read()) should not be first
        w.server.sessions.head.raised shouldBe List(step)
        w.server.sessions.head.closed shouldBe true
        w.rows.inUse shouldBe 0L
        w.server.openCount shouldBe 2
      }
    }

    "while the sweep closes it finish the sweep and close it" in {
      var now = 0L
      val w   = new World(clock = () => now)
      w.read("s1").isRight shouldBe true
      w.read("s2").isRight shouldBe true
      w.server.sessions.head.raiseAt = Set("close")
      now = 6.minutes.toMillis
      caught(w.registry.sweep()) shouldBe Right(())
      w.server.sessions.head.raised shouldBe List("close")
      w.server.sessions.map(_.closed) shouldBe List(true, true)
      w.read("s1").isRight shouldBe true
    }

    "at shutdown still close every connection" in {
      val w = new World()
      w.read("s1").isRight shouldBe true
      w.read("s2").isRight shouldBe true
      w.server.sessions.head.raiseAt = Set("close")
      caught(w.registry.closeAll()) shouldBe Right(())
      w.server.sessions.head.raised shouldBe List("close")
      w.server.sessions.map(_.closed) shouldBe List(true, true)
    }
  }

  "a connection test" should {
    def probe(open: FakePgJdbc.Session): Either[Throwable, Either[String, Unit]] =
      caught(SqlConnectionProbe.test("SELECT 1", "postgresql", () => open.conn))

    "answer a driver error in its query with the curated message and close the connection" in {
      val open = new World().server.seed()
      open.raiseAt = Set("query")
      probe(open) shouldBe Right(Left("SQL connection failed"))
      open.closed shouldBe true
    }

    Seq("rollback", "close").foreach { step =>
      s"keep its success past a driver error in the $step and close the connection" in {
        val open = new World().server.seed()
        open.raiseAt = Set(step)
        probe(open) shouldBe Right(Right(()))
        open.raised shouldBe List(step)
        open.closed shouldBe true
      }
    }
  }
}
