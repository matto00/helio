package com.helio.domain.connectors

import com.helio.domain.model.SqlTlsMode
import com.helio.testkit.TempDirectorySupport
import com.helio.testsupport.{FakeMysqlLogin, FakeMysqlServer, KerberosTestKdc, RootLogCapture}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.sql.Connection
import java.util.concurrent.{CountDownLatch, TimeUnit}
import javax.net.ssl.SSLContext
import scala.concurrent.duration._
import scala.concurrent.{Await, Future}

/** HEL-2256: the login methods under the connection deadline: they still log in, their pools are separate and bounded, and neither a
 *  refusal nor an expiry puts the password anywhere. */
class SqlConnectDeadlineLoginSpec extends AnyWordSpec with Matchers with SqlDeadlineSpecSupport with TempDirectorySupport {

  private def withLogin[T](login: FakeMysqlLogin, tls: Option[SSLContext] = None)(body: FakeMysqlServer => T): T = {
    val server = new FakeMysqlServer(loopback, login = Some(login), serverTls = tls)
    try body(server)
    finally server.close()
  }

  private def connect(port: Int, limit: FiniteDuration, password: String = "pw"): Connection =
    SqlConnectorDriver.connect(config("mysql", port, password = password), resolveLoopback, SqlDeadlineSeam.admit, caps = SqlDeadlineSeam.caps(limit))

  private def rows(port: Int, limit: FiniteDuration) = {
    val (_, claim) = newClaim()
    Await.result(SqlDeadlineSeam.read(config("mysql", port), limit, resolveLoopback, claim), 30.seconds)
  }

  private val Completed = List("client-first", "client-final", "proof-verified")

  "an LDAP SASL login" should {

    "complete in plaintext and run a query" in {
      val login = new FakeMysqlLogin.LdapSasl(10000, "pw")
      withLogin(login) { server =>
        rows(server.port, 10.seconds).map(_.size) shouldBe Right(1)
        login.received shouldBe Completed
        server.tlsCompleted.get shouldBe false
      }
    }

    "complete over TLS and run a query" in {
      val certs = SqlTlsTestCerts.mint(newTempDir("helio-login-tls-"), "login", "localhost", "dns:localhost,ip:127.0.0.1")
      val login = new FakeMysqlLogin.LdapSasl(10000, "pw")
      withLogin(login, Some(certs.serverContext)) { server =>
        rows(server.port, 10.seconds).map(_.size) shouldBe Right(1)
        login.received shouldBe Completed
        server.tlsCompleted.get shouldBe true
      }
    }

    "be passed to the driver at 10,000,000 iterations, and complete inside the limit" in {
      val login = new FakeMysqlLogin.LdapSasl(10000000, "pw")
      withLogin(login) { server =>
        connect(server.port, 25.seconds).close()
        login.received shouldBe Completed
      }
    }

    "be an ordinary failed connection at 10,000,001 iterations, with no answer to the server's message" in {
      val login = new FakeMysqlLogin.LdapSasl(10000001, "pw")
      withLogin(login) { server =>
        val (result, took) = bounded(10.seconds)(SqlDeadlineSeam.test(config("mysql", server.port), 8.seconds, resolveLoopback))
        result shouldBe Left(ConnectionFailed)
        took should be < 4.seconds
        server.awaitEnded(1, 2.seconds) shouldBe true
        login.received shouldBe List("client-first")
      }
    }
  }

  "a password login" should {

    def tls() = SqlTlsTestCerts.mint(newTempDir("helio-login-pw-"), "login", "localhost", "dns:localhost,ip:127.0.0.1").serverContext

    def logsIn(login: FakeMysqlLogin, over: Option[SSLContext] = None): Unit =
      withLogin(login, over) { server =>
        rows(server.port, 10.seconds).map(_.size) shouldBe Right(1)
        login.received shouldBe List("password-verified")
        server.tlsCompleted.get shouldBe over.isDefined
        ()
      }

    "complete with mysql_native_password" in logsIn(new FakeMysqlLogin.NativePassword("pw"))

    "complete with caching_sha2_password, scramble only" in logsIn(new FakeMysqlLogin.CachingSha2("pw"))

    "complete with caching_sha2_password, full exchange over TLS" in logsIn(new FakeMysqlLogin.CachingSha2("pw", full = true), Some(tls()))

    "be refused with a wrong password" in {
      val login = new FakeMysqlLogin.NativePassword("another")
      withLogin(login) { server =>
        rows(server.port, 10.seconds) shouldBe Left(ReadFailed)
        login.received shouldBe Nil
      }
    }
  }

  "the login pools" should {

    def one(name: String) = new SqlHelperPool(name, 1)

    /** Holds the one thread of `pool` until the returned latch is counted down. */
    def occupy(pool: SqlHelperPool): CountDownLatch = {
      val release = new CountDownLatch(1)
      val started = new CountDownLatch(1)
      Future(pool.within(30.seconds.toNanos) { started.countDown(); release.await(20, TimeUnit.SECONDS) })
      started.await(2, TimeUnit.SECONDS) shouldBe true
      release
    }

    def under[T](pools: SqlHelperPools, limit: FiniteDuration)(body: => T): T =
      SqlConnectDeadline.run(SqlConnectDeadline(limit, pools))(body)

    "let an LDAP SASL login complete while every Kerberos helper is busy" in {
      val pools   = SqlHelperPools(SqlHelperPools.default.lookup, one("spec-ldap"), one("spec-kerberos"))
      val release = occupy(pools.kerberos)
      val login   = new FakeMysqlLogin.LdapSasl(10000, "pw")
      try
        withLogin(login) { server =>
          under(pools, 5.seconds)(connect(server.port, 5.seconds)).close()
          login.received shouldBe Completed
        }
      finally release.countDown()
    }

    "never start a step whose limit passed while it waited, and fail its caller at the deadline" in {
      val pools   = SqlHelperPools(SqlHelperPools.default.lookup, one("spec-ldap-full"), one("spec-kerberos-idle"))
      val release = occupy(pools.ldap)
      val login   = new FakeMysqlLogin.LdapSasl(10000, "pw")
      try
        withLogin(login) { server =>
          val started = System.nanoTime()
          intercept[SqlConnectDeadlineException](under(pools, 1.second)(connect(server.port, 1.second)))
          (System.nanoTime() - started).nanos should be < 2.seconds
          pools.ldap.queued shouldBe 0
          release.countDown()
          server.awaitEnded(1, 2.seconds) shouldBe true
          login.received shouldBe Nil
        }
      finally release.countDown()
    }
  }

  "a failed or expired login" should {

    "put the password in no log line and no exception message or cause" in KerberosTestKdc.during {
      val marker = "Zq7-marker-pw"
      def chain(e: Throwable): Seq[String] =
        Iterator.iterate(e)(_.getCause).takeWhile(_ != null).take(20).map(x => s"$x ${x.getSuppressed.mkString(" ")}").toSeq

      def attempt(login: FakeMysqlLogin, limit: FiniteDuration): Seq[String] =
        withLogin(login) { server =>
          val thrown = intercept[Exception](connect(server.port, limit, password = marker))
          val tested = Await.result(
            SqlDeadlineSeam.test(config("mysql", server.port, SqlTlsMode.Insecure, marker), limit, resolveLoopback), 20.seconds)
          val (_, claim) = newClaim()
          val read = Await.result(
            SqlDeadlineSeam.read(config("mysql", server.port, SqlTlsMode.Insecure, marker), limit, resolveLoopback, claim), 20.seconds)
          tested shouldBe Left(ConnectionFailed)
          read shouldBe Left(ReadFailed)
          chain(thrown)
        }

      val (thrown, lines) = RootLogCapture.during {
        // A wrong password, a count whose key outlasts the limit, a realm with no key server, and a silent key server.
        attempt(new FakeMysqlLogin.LdapSasl(10000, "another"), 5.seconds) ++
          attempt(new FakeMysqlLogin.LdapSasl(10000000, "another", verify = false), 500.millis) ++
          attempt(new FakeMysqlLogin.Kerberos("mysql/h@Y.INVALID", "Y.INVALID"), 5.seconds) ++
          attempt(new FakeMysqlLogin.Kerberos(s"mysql/h@${KerberosTestKdc.Realm}", KerberosTestKdc.Realm), 500.millis)
      }
      // The capture works: the deadline's own line is in it, and it names the limit only.
      val deadlineLines = lines.filter(_.contains("at its deadline"))
      deadlineLines should not be empty
      deadlineLines.filter(l => l.contains(Host) || l.contains(marker)) shouldBe empty
      thrown should not be empty
      lines.filter(_.contains(marker)) shouldBe empty
      thrown.filter(_.contains(marker)) shouldBe empty
    }
  }
}
