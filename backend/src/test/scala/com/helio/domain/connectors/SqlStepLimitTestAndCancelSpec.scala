package com.helio.domain.connectors

import com.helio.testsupport.{FakeMysqlLogin, FakeMysqlServer, SqlBlackHole}
import com.mysql.cj.conf.{DefaultPropertySet, PropertyKey}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.Socket
import java.sql.Connection
import java.util.concurrent.{CountDownLatch, TimeUnit}
import scala.concurrent.duration._
import scala.concurrent.Future
import scala.util.Try

/** HEL-2264: the connection test's one limit, and the limit of the connection a driver opens to cancel a query. */
class SqlStepLimitTestAndCancelSpec extends AnyWordSpec with Matchers with SqlStepSpecSupport {

  private def test(dialect: String, port: Int, limits: SqlReadCaps) =
    SqlConnectorDriver.testConnection(configFor(dialect, port), ConnectorResolveContext.Internal, resolveLoopback, SqlDeadlineSeam.admit, limits)

  Seq("postgresql", "mysql").foreach { dialect =>
    s"a $dialect connection test whose query gets no answer" should {
      "end at one limit, with one connection opened" in behindProxy(dialect) { (proxy, _) =>
        proxy.silenceOn("SELECT 1", andLater = true)
        val (result, took) = bounded(4.seconds)(test(dialect, proxy.port, caps(2.seconds, 3.seconds)))
        result shouldBe Left(ConnectionFailed)
        took should be < 3.seconds
        proxy.accepted shouldBe 1
        proxy.clientClosed(0, 1.second) shouldBe true
      }
    }
  }

  "a connection test whose rollback gets no answer" should {
    "keep its answer, within the one limit" in behindProxy("postgresql") { (proxy, _) =>
      proxy.silenceOn("ROLLBACK")
      val (result, took) = bounded(4.seconds)(test("postgresql", proxy.port, caps(2.seconds, 3.seconds)))
      result shouldBe Right(())
      took should be < 3.seconds
      proxy.clientClosed(0, 1.second) shouldBe true
    }
  }

  "a connection test whose connect used most of the limit" should {
    "give its query only what is left" in behindProxy("postgresql") { (proxy, _) =>
      proxy.delayServer(2.seconds)
      proxy.silenceOn("SELECT 1")
      val (result, took) = bounded(6.seconds)(test("postgresql", proxy.port, caps(3.seconds, 3.seconds)))
      result shouldBe Left(ConnectionFailed)
      took should be < 4.seconds
      proxy.clientClosed(0, 1.second) shouldBe true
    }
  }

  /** A statement of its own 1 s timeout on `conn`, which the server answers by itself; the seconds it took. */
  private def timedOut(conn: Connection, sql: String): Future[Double] = Future {
    val statement = conn.createStatement()
    statement.setQueryTimeout(1)
    val started = System.nanoTime()
    Try(statement.execute(sql))
    (System.nanoTime() - started) / 1e9
  }

  /** Runs `body` while a statement whose cancel connection gets no answer is running on a connection through the proxy. */
  private def cancelSilenced(dialect: String, sql: String, step: FiniteDuration, fake: => FakeMysqlServer, within: FiniteDuration): Double =
    behindProxy(dialect, fake) { (proxy, _) =>
      val conn = open(configFor(dialect, proxy.port), caps(15.seconds, step))
      proxy.silenceNew()
      val running = timedOut(conn, sql)
      // The cancel connection is opened after 1 s, and closed by the client at the limit.
      proxy.clientClosed(1, 1.second + step + 900.millis) shouldBe true
      val (seconds, _) = bounded(within)(running)
      proxy.accepted shouldBe 2
      proxy.close()
      Try(conn.abort(_.run()))
      seconds
    }

  "a cancel connection that gets no answer" should {

    "be closed at the limit and leave a postgresql statement to its server" in {
      val seconds = cancelSilenced("postgresql", "SELECT pg_sleep(3)", 1.second, loginServer(), 6.seconds)
      seconds should be > 2.5
      seconds should be < 5.0
    }

    "be closed at the limit and leave a mysql statement to its server" in {
      cancelSilenced("mysql", "SELECT SLEEP(30)", 1.second, new FakeMysqlServer(loopback, stallCap = 3.seconds), 6.seconds) should be < 5.0
    }
  }

  "a mysql cancel over two addresses whose TCP connect never completes" should {
    "share one limit" in {
      val hole = new SqlBlackHole()
      try {
        val pset = new DefaultPropertySet()
        pset.getProperty(PropertyKey.connectTimeout).asInstanceOf[com.mysql.cj.conf.RuntimeProperty[Integer]].setValue(Integer.valueOf(3000))
        val sockets = holder(1.second)
        sockets.closingOnFailure(())(_ => ())
        EgressConnectGuard.withTarget(ConnectTarget(Vector(loopback, loopback), hole.port, _ => false, Host, sockets))(MysqlEgressSocketFactory.targetFor(pset))
        // A fresh thread with no thread-local, as Connector/J's cancel task.
        val (result, took) = bounded(4.seconds)(Future(Try(new MysqlEgressSocketFactory().connect[Socket](Host, hole.port, pset, 0))))
        result.isFailure shouldBe true
        took should be < 1800.millis
      } finally hole.close()
    }
  }

  /** Runs `body` while every thread of the directory-login pool is busy, so that a further login step stays queued. */
  private def withNoFreeLoginThread[T](body: => T): T = {
    val release = new CountDownLatch(1)
    val busy    = new CountDownLatch(16)
    (1 to 16).foreach(_ => Future(SqlHelperPools.default.ldap.within(30.seconds.toNanos) { busy.countDown(); release.await() }))
    try { busy.await(5, TimeUnit.SECONDS) shouldBe true; body }
    finally release.countDown()
  }

  "a cancel connection's directory login" should {
    "end with the cancel connection's limit" in {
      val server = new FakeMysqlServer(loopback, stallCap = 2.seconds, login = Some(new FakeMysqlLogin.LdapSasl(4096, "pw")))
      val conn   = open(configFor("mysql", server.port), caps(15.seconds, 500.millis))
      try withNoFreeLoginThread {
        val (seconds, _) = bounded(5.seconds)(timedOut(conn, "SELECT SLEEP(30)"))
        seconds should be < 3.5
        server.sessions should have size 2
      } finally { server.close(); Try(conn.abort(_.run())); () }
    }
  }
}
