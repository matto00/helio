package com.helio.domain.connectors

import com.helio.domain.model.DataSourceId
import com.helio.services.sources.ContentSourceSupport
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.{AcceptRecordingListener, SqlTestTls}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import scala.concurrent.Future

/** HEL-534: reuse, keying and bounds-of-retention behaviour of the saved-source pool (fake pgjdbc-shaped server). */
class SqlConnectionPoolSpec extends AnyWordSpec with Matchers with SqlPoolSpecSupport with BeforeAndAfterAll {

  private var embedded: EmbeddedPostgres = _
  override def beforeAll(): Unit = embedded = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder())
  override def afterAll(): Unit  = embedded.close()

  "a saved postgresql source" should {
    "run two consecutive reads on one physical connection" in {
      val server = new FakePgJdbc.Server()
      val reg    = registryFor(server)
      val a      = value(read(source(), reg))
      val b      = value(read(source(), reg))
      a shouldBe b
      server.openCount shouldBe 1
      reg.closeAll()
    }

    "reuse one REAL pgjdbc connection (same backend pid) when read through the connect chokepoint" in {
      val admitLocalhost: (String, InetAddress) => Boolean = (h, a) => if (h == "localhost") false else ContentSourceSupport.isBlockedAddress(a)
      val src = source(query = PidQuery).copy(config = SqlTestTls.insecure(source().config.copy(host = "localhost", port = embedded.getPort, database = "postgres", user = "postgres", password = "postgres")))
      val reg = new SqlPoolRegistry()
      try {
        val pid1 = value(await(SqlConnectorDriver.executePooled(src, 10, ContentSourceSupport.defaultResolveHost, admitLocalhost, reg)))
        val pid2 = value(await(SqlConnectorDriver.executePooled(src, 10, ContentSourceSupport.defaultResolveHost, admitLocalhost, reg)))
        pid1 shouldBe pid2
        reg.idleCount(src.id) shouldBe 1
      } finally reg.closeAll()
    }

    "still refuse a write that bypasses the lexical guard on a reused connection" in {
      val server = new FakePgJdbc.Server()
      val reg    = registryFor(server)
      value(read(source(), reg))
      val res = read(source(query = "SELECT do_write() AS v"), reg)
      res shouldBe Left(ReadOnlySqlGuard.ReadOnlyViolationMessage)
      server.openCount shouldBe 1
      reg.closeAll()
    }
  }

  "pool keying" should {
    "give two sources with byte-identical configs separate connections that are never handed across" in {
      val server = new FakePgJdbc.Server()
      val reg    = registryFor(server)
      val a1     = value(read(source(id = "a"), reg))
      val b1     = value(read(source(id = "b"), reg))
      a1 should not be b1
      server.openCount shouldBe 2
      value(read(source(id = "a"), reg)) shouldBe a1
      value(read(source(id = "b"), reg)) shouldBe b1
      server.openCount shouldBe 2
      reg.closeAll()
    }

    "key by owner as well as source id" in {
      val server = new FakePgJdbc.Server()
      val reg    = registryFor(server)
      val one    = value(read(source(owner = "u1"), reg))
      val two    = value(read(source(owner = "u2"), reg))
      one should not be two
      reg.closeAll()
    }

    "close the old pool when the stored password changes and not reuse its connection" in {
      val server = new FakePgJdbc.Server()
      val reg    = registryFor(server)
      val first  = value(read(source(password = "old"), reg))
      val second = value(read(source(password = "new"), reg))
      first should not be second
      server.sessions.head.closed shouldBe true
      server.openCount shouldBe 2
      reg.closeAll()
    }

    "fingerprint without ambiguity and without exposing the password" in {
      val c = source().config
      SqlPoolRegistry.fingerprint(c.copy(host = "a|b", database = "c")) should not be SqlPoolRegistry.fingerprint(c.copy(host = "a", database = "b|c"))
      SqlPoolRegistry.fingerprint(c.copy(password = "hunter2-marker")) should not include "hunter2-marker"
      SqlPoolRegistry.fingerprint(c.copy(password = "x")) should not be SqlPoolRegistry.fingerprint(c.copy(password = "y"))
    }
  }

  "reads that are not pooled" should {
    "never pool a mysql-dialect source" in {
      val server = new FakePgJdbc.Server()
      val reg    = registryFor(server)
      // HEL-2088: the resolver maps the host to loopback and the read is ADMITTED, so the unpooled mysql path really dials
      // the pinned address: a listener we own (never a real port) sees exactly that one connect, while the pool opener and the
      // pool stay untouched. A mysql source routed into SqlPooledAccess would hit the opener instead, and this goes red.
      val listener = AcceptRecordingListener.start()
      try {
        val src = source(dialect = "mysql")
        val res = read(src.copy(config = src.config.copy(port = listener.port)), reg)
        res.isLeft shouldBe true
        listener.awaitAccepted(1) shouldBe true
        listener.acceptedPorts should have size 1
        server.openCount shouldBe 0
        reg.poolCount shouldBe 0
      } finally { listener.close(); reg.closeAll() }
    }
  }

  "concurrent reads beyond the retained size" should {
    "all run without waiting, and only maxIdle connections stay open afterwards" in {
      val gate   = new CountDownLatch(1)
      val server = new FakePgJdbc.Server(Some(gate))
      val reg    = registryFor(server, SqlPoolBounds(maxIdlePerPool = 2))
      val slow   = source(query = "SELECT slow() AS v")
      val reads  = (1 to 3).map(_ => Future(read(slow, reg)))
      val deadline = System.currentTimeMillis() + 10000
      while (server.openCount < 3 && System.currentTimeMillis() < deadline) Thread.sleep(20)
      server.openCount shouldBe 3
      gate.countDown()
      reads.foreach(f => await(f).isRight shouldBe true)
      reg.idleCount(slow.id) shouldBe 2
      server.liveSessions.size shouldBe 2
      reg.closeAll()
    }
  }
}
