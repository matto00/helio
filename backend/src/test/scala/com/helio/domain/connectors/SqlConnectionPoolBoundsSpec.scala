package com.helio.domain.connectors

import com.helio.domain.model.DataSourceId
import com.helio.services.sources.ContentSourceSupport
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.InetAddress
import java.util.concurrent.atomic.AtomicReference
import scala.concurrent.duration._
import scala.jdk.CollectionConverters._

/** HEL-534: the egress re-check on borrow, expiry, the pool-count cap, eviction and shutdown. */
class SqlConnectionPoolBoundsSpec extends AnyWordSpec with Matchers with SqlPoolSpecSupport {

  private final class Clock { @volatile var now = 1000000L; val fn: () => Long = () => now }

  "the egress re-check" should {
    "refuse a borrow whose host now resolves to a blocked address, close the pool and send no query" in {
      val server  = new FakePgJdbc.Server()
      val reg     = registryFor(server)
      @volatile var blocked = false
      val gate: (String, InetAddress) => Boolean = (_, _) => blocked
      value(read(source(), reg, gate))
      val s = server.sessions.head
      blocked = true
      val res = read(source(), reg, gate)
      res.left.toOption.get should startWith("Egress refused")
      s.closed shouldBe true
      s.calls.count(_ == s"sql:$PidQuery") shouldBe 1
      reg.poolCount shouldBe 0
      reg.closeAll()
    }

    "not evict another source's pool when a borrow is refused (re-check runs before the pool is looked up)" in {
      val server = new FakePgJdbc.Server()
      val reg    = registryFor(server, SqlPoolBounds(maxPools = 1))
      val gate: (String, InetAddress) => Boolean = (_, _) => false
      val bad: (String, InetAddress) => Boolean  = (h, _) => h == "bad.example.com"
      val good = source(id = "keep")
      value(read(good, reg, gate))
      val refused = source(id = "other").copy(config = source().config.copy(host = "bad.example.com"))
      read(refused, reg, bad).left.toOption.get should startWith("Egress refused")
      server.sessions.head.closed shouldBe false
      reg.idleCount(good.id) shouldBe 1
      reg.poolCount shouldBe 1
      reg.closeAll()
    }

    "give a pooled read the same refusal message an unpooled read gets" in {
      val server   = new FakePgJdbc.Server()
      val reg      = registryFor(server)
      val denyAll: (String, InetAddress) => Boolean = (_, _) => true
      val pooled   = read(source(), reg, denyAll)
      val unpooled = await(SqlConnectorDriver.execute(source().config, 10, resolvePublic, denyAll))
      pooled shouldBe unpooled
      server.openCount shouldBe 0
      reg.closeAll()
    }

    "honour an injected predicate when the pool opens a new physical connection (the connect chokepoint, on the borrowing thread)" in {
      // A pool that opened connections through DriverManager directly would see the production denylist (loopback blocked).
      val seen = new AtomicReference[String]()
      val reg = new SqlPoolRegistry(opener = (c, r, b) => { seen.set(Thread.currentThread.getName); SqlConnectorDriver.connect(c, r, b) })
      val loop = source().copy(config = source().config.copy(host = "localhost", port = 1))
      val admitLocalhost: (String, InetAddress) => Boolean = (h, a) => if (h == "localhost") false else ContentSourceSupport.isBlockedAddress(a)
      read(loop, reg, admitLocalhost).isLeft shouldBe true // port 1: refused by the OS, not by egress
      seen.get() should not be null
      val denied = await(SqlConnectorDriver.executePooled(loop, 10, ContentSourceSupport.defaultResolveHost, (_, _) => true, reg))
      denied.left.toOption.get should startWith("Egress refused")
      reg.closeAll()
    }
  }

  "pool bounds" should {
    "close a connection idle longer than the idle timeout and open a new one" in {
      val clock  = new Clock
      val server = new FakePgJdbc.Server()
      val reg    = registryFor(server, SqlPoolBounds(idleTimeout = 5.minutes, maxLifetime = 1.hour, poolIdleTimeout = 1.hour), clock.fn)
      val first  = value(read(source(), reg))
      clock.now += 6.minutes.toMillis
      value(read(source(), reg)) should not be first
      server.sessions.head.closed shouldBe true
      reg.closeAll()
    }

    "never keep a connection beyond its maximum lifetime, even when it is used often" in {
      val clock  = new Clock
      val server = new FakePgJdbc.Server()
      val reg    = registryFor(server, SqlPoolBounds(idleTimeout = 5.minutes, maxLifetime = 30.minutes, poolIdleTimeout = 1.hour), clock.fn)
      val first  = value(read(source(), reg))
      (1 to 8).foreach { _ => clock.now += 4.minutes.toMillis; value(read(source(), reg)) }
      server.sessions.head.closed shouldBe true
      server.openCount should be >= 2
      value(read(source(), reg)) should not be first
      reg.closeAll()
    }

    "close, not keep, a connection whose maximum lifetime ended while it was serving the read" in {
      val clock  = new Clock
      val server = new FakePgJdbc.Server()
      server.configure = s => s.onQuery = () => clock.now += 31.minutes.toMillis
      val reg = registryFor(server, SqlPoolBounds(maxLifetime = 30.minutes), clock.fn)
      value(read(source(), reg))
      server.sessions.head.closed shouldBe true
      reg.idleCount(source().id) shouldBe 0
      reg.closeAll()
    }

    "close a whole pool that has had no borrow for the pool idle timeout" in {
      val clock  = new Clock
      val server = new FakePgJdbc.Server()
      val reg    = registryFor(server, SqlPoolBounds(idleTimeout = 1.hour, maxLifetime = 1.hour, poolIdleTimeout = 10.minutes), clock.fn)
      value(read(source(), reg))
      clock.now += 11.minutes.toMillis
      reg.sweep()
      reg.poolCount shouldBe 0
      server.sessions.head.closed shouldBe true
    }

    "cap the number of pools, closing the least-recently-borrowed pool first" in {
      val clock  = new Clock
      val server = new FakePgJdbc.Server()
      val reg    = registryFor(server, SqlPoolBounds(maxPools = 2), clock.fn)
      def tick() = clock.now += 1000
      value(read(source(id = "a"), reg)); tick()
      value(read(source(id = "b"), reg)); tick()
      value(read(source(id = "a"), reg)); tick()
      value(read(source(id = "c"), reg))
      reg.poolCount shouldBe 2
      val byId = server.sessions
      byId(1).closed shouldBe true // b, the least recently borrowed
      byId(0).closed shouldBe false
      byId(2).closed shouldBe false
      reg.closeAll()
    }

    "close a source's pool on evict" in {
      val server = new FakePgJdbc.Server()
      val reg    = registryFor(server)
      value(read(source(id = "x"), reg))
      reg.idleCount(DataSourceId("x")) shouldBe 1
      reg.evict(DataSourceId("x"))
      server.sessions.head.closed shouldBe true
      reg.poolCount shouldBe 0
    }

    "close every pool on closeAll" in {
      val server = new FakePgJdbc.Server()
      val reg    = registryFor(server)
      value(read(source(id = "p"), reg)); value(read(source(id = "q"), reg))
      reg.closeAll()
      server.liveSessions shouldBe empty
      reg.poolCount shouldBe 0
    }

    "leak no thread from a test registry, and shut a sweeping registry's single daemon thread down on closeAll" in {
      def sweepers = Thread.getAllStackTraces.keySet.asScala.filter(_.getName == "sql-pool-sweeper").toList
      val before   = sweepers.size
      (1 to 3).foreach(_ => new SqlPoolRegistry().closeAll())
      sweepers.size shouldBe before
      val sweeping = new SqlPoolRegistry(startSweeper = true)
      sweepers.size shouldBe before + 1
      sweepers.forall(_.isDaemon) shouldBe true
      sweeping.closeAll()
      val deadline = System.currentTimeMillis() + 3000
      while (sweepers.size > before && System.currentTimeMillis() < deadline) Thread.sleep(20)
      sweepers.size shouldBe before
    }
  }
}
