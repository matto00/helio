package com.helio.domain.connectors

import com.helio.domain.model.SqlSourceConfig
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.{AcceptRecordingListener, SqlTestTls}
import com.mysql.cj.conf.DefaultPropertySet
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.{InetAddress, Socket}
import java.sql.SQLException
import java.util.concurrent.atomic.AtomicReference
import scala.util.{Success, Try}

/** HEL-2088 D5 / D6 (f): a query-timeout cancel opens a side connection, and that connection too must go only to the validated address.
 *
 *  PostgreSQL: a REAL query timeout against an embedded server reached through a `.invalid` host the fake resolver maps to loopback.
 *  pgjdbc's cancel stream reuses the connection's factory instance on a timer thread (no thread-local there), so it can only succeed if
 *  that factory captured the pinned target; a cancel that looked the `.invalid` name up would fail and the sleep would run to the end.
 *
 *  MySQL: the END-TO-END proof (a real query timeout against a fake MySQL server) is `SqlHostSeamMysqlCancelSpec` (HEL-2101). The cases below are
 *  its UNIT-LEVEL companions (fail-closed and predicate cases): Connector/J's `CancelQueryTaskImpl` builds a new `NativeSession` over the
 *  SAME `PropertySet` instance (verified in the 8.3.0 sources) and a new factory on a new thread, so the spec calls
 *  `MysqlEgressSocketFactory.connect` on a fresh thread with the original `PropertySet`, with no thread-local set. */
class SqlHostSeamCancelSpec extends AnyWordSpec with Matchers {

  private val loopback = InetAddress.getByName("127.0.0.1")

  "a postgresql query timeout reached through a fake .invalid host" should {

    "be cancelled by pgjdbc's side connection, which connects to the pinned address" in {
      // HEL-2126: the only case that needs a server, so it starts (and closes) its own embedded Postgres; the MySQL cases pay nothing.
      val embeddedPostgres = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder())
      try {
        val cfg = SqlTestTls.insecure(SqlSourceConfig("postgresql", "db.seam-f.invalid", embeddedPostgres.getPort, "postgres", "postgres", "postgres", "SELECT 1"))
        val conn = SqlConnectorDriver.connect(cfg, _ => Success(Array(loopback)), (_, _) => false)
        try {
          val stmt = conn.createStatement()
          stmt.setQueryTimeout(1)
          val started = System.nanoTime()
          val failure = Try(stmt.execute("SELECT pg_sleep(8)")).failed.get
          val seconds = (System.nanoTime() - started) / 1e9
          failure shouldBe a[SQLException]
          failure.asInstanceOf[SQLException].getSQLState shouldBe "57014"
          seconds should be < 6.0
        } finally conn.close()
      } finally embeddedPostgres.close()
    }
  }

  "the mysql factory on a cancel session (unit-level: fresh thread, original PropertySet, no thread-local)" should {

    def connectOnFreshThread(pset: DefaultPropertySet, host: String, port: Int): Try[Socket] = {
      val out = new AtomicReference[Try[Socket]]()
      val t   = new Thread(() => out.set(Try(new MysqlEgressSocketFactory().connect[Socket](host, port, pset, 0))))
      t.start()
      t.join(10000)
      out.get()
    }

    "connect only to the pinned address registered by the original connect, whatever host name it is given" in {
      val listener = AcceptRecordingListener.start(InetAddress.getByName("127.0.0.2"), 0)
      try {
        val pset   = new DefaultPropertySet()
        val target = ConnectTarget(Vector(InetAddress.getByName("127.0.0.2")), listener.port, _ => false, "db.seam-f.invalid")
        EgressConnectGuard.withTarget(target)(new MysqlEgressSocketFactory().connect[Socket]("db.seam-f.invalid", listener.port, pset, 0)).close()
        listener.awaitAccepted(1) shouldBe true

        val cancel = connectOnFreshThread(pset, "other-name.invalid", listener.port)
        cancel.isSuccess shouldBe true
        // GUARD, not a proof: the listener is bound only to 127.0.0.2, so a successful connect to it has that peer address by construction (only a
        // foreign listener coincidentally on this port could differ). The proof is `isSuccess` plus `awaitAccepted(2)` below, with the fail-closed cases.
        cancel.get.getInetAddress shouldBe InetAddress.getByName("127.0.0.2")
        cancel.get.close()
        listener.awaitAccepted(2) shouldBe true
      } finally listener.close()
    }

    "refuse a session whose PropertySet no connect registered (fail closed), opening no connection" in {
      val listener = AcceptRecordingListener.start()
      try {
        val cancel = connectOnFreshThread(new DefaultPropertySet(), "db.seam-f.invalid", listener.port)
        cancel.failed.get shouldBe an[EgressConnectRefusedException]
        val (accepted, sentinel) = listener.acceptedThroughSentinel()
        accepted shouldBe List(sentinel)
      } finally listener.close()
    }

    "apply the original connect's predicate on the cancel session, not the production denylist" in {
      val listener = AcceptRecordingListener.start()
      try {
        val pset   = new DefaultPropertySet()
        val target = ConnectTarget(Vector(loopback), listener.port, a => a == loopback, "db.seam-f.invalid")
        EgressConnectGuard.withTarget(target)(Try(new MysqlEgressSocketFactory().connect[Socket]("db.seam-f.invalid", listener.port, pset, 0))).failed.get shouldBe an[EgressConnectRefusedException]
        val cancel = connectOnFreshThread(pset, "db.seam-f.invalid", listener.port)
        cancel.failed.get shouldBe an[EgressConnectRefusedException]
        val (accepted, sentinel) = listener.acceptedThroughSentinel()
        accepted shouldBe List(sentinel)
      } finally listener.close()
    }
  }
}
