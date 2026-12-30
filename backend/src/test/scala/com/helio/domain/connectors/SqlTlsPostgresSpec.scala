package com.helio.domain.connectors

import com.helio.domain.model.{SqlSourceConfig, SqlTlsMode}
import com.helio.testkit.{TempDirectorySupport, VerifiedEmbeddedPostgres}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.InetAddress
import scala.concurrent.{Await, ExecutionContext}
import scala.concurrent.duration._
import scala.util.{Success, Try}

/** HEL-1864 D6: Postgres TLS verification against local fakes with test-runtime certificates. No test touches a real external database and none
 *  sets a global `javax.net.ssl.*` property: trust reaches the driver only through the private[connectors] `testTrustStore` seam. */
class SqlTlsPostgresSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll with TempDirectorySupport {

  // HEL-2088: the connect is pinned to the address the resolver returns, so "localhost" is mapped to the local fake's own address.
  private val resolveLocal: String => Try[Array[InetAddress]] = _ => Success(Array(InetAddress.getByName("127.0.0.1")))
  private val admitAll: (String, InetAddress) => Boolean       = (_, _) => false

  private lazy val dir      = newTempDir("helio-tls-pg-")
  private lazy val selfSignedLocalhost = SqlTlsTestCerts.mint(dir, "pg-local", "localhost", "dns:localhost,ip:127.0.0.1")
  private lazy val otherHost           = SqlTlsTestCerts.mint(dir, "pg-other", "other.example", "dns:other.example")

  private def cfg(port: Int, mode: SqlTlsMode, query: String = "SELECT 1") =
    SqlSourceConfig("postgresql", "localhost", port, "postgres", "someuser", "somepassword", query, tlsMode = mode)

  private def connect(c: SqlSourceConfig, trust: Option[SqlTls.TestTrust] = None) =
    SqlConnectorDriver.connect(c, resolveLocal, admitAll, testTrustStore = trust)

  private def withServer[T](server: FakePgTlsServer)(body: FakePgTlsServer => T): T =
    try body(server)
    finally server.close()

  "verify against a self-signed server" should {

    "be refused with SqlTlsRefusedException and send no StartupMessage" in withServer(new FakePgTlsServer(Some(selfSignedLocalhost.serverContext))) { fake =>
      intercept[SqlTlsRefusedException](connect(cfg(fake.port, SqlTlsMode.Verify)))
      fake.settle()
      fake.startupReceived.get shouldBe false
    }

    "surface the exact curated message through execute" in withServer(new FakePgTlsServer(Some(selfSignedLocalhost.serverContext))) { fake =>
      val res = Await.result(SqlConnectorDriver.execute(cfg(fake.port, SqlTlsMode.Verify), 10, resolveLocal, admitAll)(ExecutionContext.global), 30.seconds)
      res shouldBe Left(SqlTls.RefusedMessage)
    }
  }

  "verify against a server with no TLS" should {

    "be refused with SqlTlsRefusedException and send no StartupMessage" in withServer(new FakePgTlsServer(None)) { fake =>
      intercept[SqlTlsRefusedException](connect(cfg(fake.port, SqlTlsMode.Verify)))
      fake.settle()
      fake.startupReceived.get shouldBe false
    }
  }

  "verify against a trusted certificate for another host" should {

    "be refused with SqlTlsRefusedException (host mismatch)" in withServer(new FakePgTlsServer(Some(otherHost.serverContext))) { fake =>
      intercept[SqlTlsRefusedException](connect(cfg(fake.port, SqlTlsMode.Verify), Some(otherHost.testTrust)))
      fake.settle()
      fake.tlsCompleted.get shouldBe true
      fake.startupReceived.get shouldBe false
    }
  }

  "verify against a trusted certificate for localhost (positive control)" should {

    "get past TLS: the StartupMessage arrives and the failure is not a TLS refusal" in withServer(new FakePgTlsServer(Some(selfSignedLocalhost.serverContext))) { fake =>
      val ex = intercept[Exception](connect(cfg(fake.port, SqlTlsMode.Verify), Some(selfSignedLocalhost.testTrust)))
      ex should not be a[SqlTlsRefusedException]
      fake.settle()
      fake.tlsCompleted.get shouldBe true
      fake.startupReceived.get shouldBe true
    }
  }

  "insecure" should {

    "complete the TLS handshake with a self-signed server" in withServer(new FakePgTlsServer(Some(selfSignedLocalhost.serverContext))) { fake =>
      val ex = intercept[Exception](connect(cfg(fake.port, SqlTlsMode.Insecure)))
      ex should not be a[SqlTlsRefusedException]
      fake.settle()
      fake.tlsCompleted.get shouldBe true
    }

    "keep today's generic message when the TLS handshake breaks" in withServer(new FakePgTlsServer(Some(selfSignedLocalhost.serverContext), breakTls = true)) { fake =>
      val ex = intercept[Exception](connect(cfg(fake.port, SqlTlsMode.Insecure)))
      ex should not be a[SqlTlsRefusedException]
      val res = Await.result(SqlConnectorDriver.execute(cfg(fake.port, SqlTlsMode.Insecure), 10, resolveLocal, admitAll)(ExecutionContext.global), 30.seconds)
      res shouldBe Left("SQL execution failed")
    }

    "connect to a server that offers no TLS (embedded Postgres)" in {
      val pg = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder())
      try {
        val conn = connect(SqlSourceConfig("postgresql", "localhost", pg.getPort, "postgres", "postgres", "postgres", "SELECT 1", tlsMode = SqlTlsMode.Insecure))
        try conn.isValid(5) shouldBe true
        finally conn.close()
      } finally pg.close()
    }

    "be the mode that connects where verify is refused (embedded Postgres, no TLS)" in {
      val pg = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder())
      try intercept[SqlTlsRefusedException](connect(SqlSourceConfig("postgresql", "localhost", pg.getPort, "postgres", "postgres", "postgres", "SELECT 1", tlsMode = SqlTlsMode.Verify)))
      finally pg.close()
    }
  }
}
