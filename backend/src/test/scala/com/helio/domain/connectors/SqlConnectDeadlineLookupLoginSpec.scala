package com.helio.domain.connectors

import com.helio.domain.model.{DataSourceId, SqlSource, UserId}
import com.helio.testsupport.{FakeMysqlLogin, FakeMysqlServer, KerberosTestKdc, SqlStallServer}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.time.Instant
import java.util.concurrent.{CountDownLatch, TimeUnit}
import scala.concurrent.duration._

/** HEL-2256: the two waits of a connect that are not on its socket, the host lookup and a login step, end at the deadline too. */
class SqlConnectDeadlineLookupLoginSpec extends AnyWordSpec with Matchers with SqlDeadlineSpecSupport {

  private val Limit = 1.second
  private val Wait  = Limit + 2500.millis

  /** A resolver that answers only once `release` is called. */
  private final class SlowResolver {
    private val latch = new CountDownLatch(1)
    val resolve: SqlDeadlineSeam.Resolve = h => { latch.await(20, TimeUnit.SECONDS); resolveLoopback(h) }
    def release(): Unit = latch.countDown()
  }

  private def withSlowLookup[T](dialect: String)(body: (SqlStallServer, SlowResolver) => T): T = {
    val server   = new SqlStallServer(dialect, SqlStallServer.Silent)
    val resolver = new SlowResolver
    try body(server, resolver)
    finally { resolver.release(); server.close() }
  }

  /** The late answer arrives and opens nothing. */
  private def opensNothing(server: SqlStallServer, resolver: SlowResolver): Unit = {
    resolver.release()
    Thread.sleep(400)
    server.accepted shouldBe 0
    ()
  }

  Seq("postgresql", "mysql").foreach { dialect =>
    s"a $dialect host lookup that has not answered" should {

      "end a read at the deadline, release the rows claim and open nothing later" in withSlowLookup(dialect) { (server, resolver) =>
        val (rows, claim) = newClaim()
        val (result, took) = bounded(Wait)(SqlDeadlineSeam.read(config(dialect, server.port), Limit, resolver.resolve, claim))
        result shouldBe Left(ReadFailed)
        took should be >= Limit * 9 / 10
        rows.inUse shouldBe 0L
        opensNothing(server, resolver)
      }

      "end schema inference at the deadline" in withSlowLookup(dialect) { (server, resolver) =>
        val (_, claim) = newClaim()
        bounded(Wait)(SqlDeadlineSeam.infer(config(dialect, server.port), Limit, resolver.resolve, claim))._1 shouldBe Left(ReadFailed)
        opensNothing(server, resolver)
      }

      "end a connection test at the deadline" in withSlowLookup(dialect) { (server, resolver) =>
        bounded(Wait)(SqlDeadlineSeam.test(config(dialect, server.port), Limit, resolver.resolve))._1 shouldBe Left(ConnectionFailed)
        opensNothing(server, resolver)
      }
    }
  }

  "the host re-check of a pooled borrow" should {
    "end at the deadline with the read's message and keep the source's pool" in {
      val fake     = new FakePgJdbc.Server()
      val registry = new SqlPoolRegistry(opener = fake.opener)
      val source   = SqlSource(DataSourceId("s-deadline"), "n", UserId("u-deadline"), Instant.now(), Instant.now(), config("postgresql", 5999))
      val resolver = new SlowResolver
      try {
        val (_, claim) = newClaim()
        bounded(Wait)(SqlDeadlineSeam.pooled(source, Limit, resolveLoopback, registry, claim))._1.isRight shouldBe true
        registry.poolCount shouldBe 1
        val (result, took) = bounded(Wait)(SqlDeadlineSeam.pooled(source, Limit, resolver.resolve, registry, claim))
        result shouldBe Left(ReadFailed)
        took should be >= Limit * 9 / 10
        registry.poolCount shouldBe 1
        registry.idleCount(source.id) shouldBe 1
        fake.openCount shouldBe 1
      } finally { resolver.release(); registry.closeAll() }
    }
  }

  private def withLogin[T](login: FakeMysqlLogin)(body: FakeMysqlServer => T): T = {
    val server = new FakeMysqlServer(loopback, login = Some(login))
    try body(server)
    finally server.close()
  }

  "a login step that has not finished by the deadline" should {

    "end an LDAP SASL login whose key takes longer than the limit" in {
      // A first, ordinary login, so the timed one below does not pay for loading the driver's classes.
      withLogin(new FakeMysqlLogin.LdapSasl(5000, "pw")) { server =>
        bounded(10.seconds)(SqlDeadlineSeam.test(config("mysql", server.port), 8.seconds, resolveLoopback))
      }
      val login = new FakeMysqlLogin.LdapSasl(10000000, "pw", verify = false)
      // An LDAP pool of one thread, this login's own, so that the test can ask whether the step is still on it.
      val pools = SqlHelperPools(SqlHelperPools.default.lookup, new SqlHelperPool("spec-expired-ldap", 1), SqlHelperPools.default.kerberos)
      withLogin(login) { server =>
        val started = System.nanoTime()
        val result = SqlConnectDeadline.run(SqlConnectDeadline(500.millis, pools)) {
          SqlConnectionProbe.test("SELECT 1", "mysql", () =>
            SqlConnectorDriver.connect(config("mysql", server.port), resolveLoopback, SqlDeadlineSeam.admit))
        }
        // The connect has returned while the driver's step still occupies the helper thread: it did not wait for the step.
        val helperFree = pools.ldap.within(50.millis.toNanos)(())
        result shouldBe Left(ConnectionFailed)
        helperFree shouldBe None
        // A guard against a hang only, not a measure of the limit.
        (System.nanoTime() - started).nanos should be < 20.seconds
        server.awaitEnded(1, 2.seconds) shouldBe true
        login.received shouldBe List("client-first")
      }
    }

    "end a Kerberos login whose key server never answers" in KerberosTestKdc.during {
      val login = new FakeMysqlLogin.Kerberos(s"mysql/$Host@${KerberosTestKdc.Realm}", KerberosTestKdc.Realm)
      withLogin(login) { server =>
        val before         = KerberosTestKdc.requests
        val (result, took) = bounded(Wait)(SqlDeadlineSeam.test(config("mysql", server.port), Limit, resolveLoopback))
        result shouldBe Left(ConnectionFailed)
        took should be < Limit + 1500.millis
        server.awaitEnded(1, 2.seconds) shouldBe true
        KerberosTestKdc.requests should be > before
      }
    }
  }
}
