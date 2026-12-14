package com.helio.domain.connectors

import com.helio.domain.model.{SqlSourceConfig, SqlTlsMode}
import com.helio.testkit.TempDirectorySupport
import com.helio.testsupport.FakeMysqlServer
import javax.net.ssl.SSLContext
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.InetAddress
import scala.concurrent.{Await, ExecutionContext}
import scala.concurrent.duration._
import scala.util.{Success, Try}

/** HEL-1864 D6: MySQL TLS verification against a fake server speaking just the greeting and the first client packets. */
class SqlTlsMysqlSpec extends AnyWordSpec with Matchers with TempDirectorySupport {

  // HEL-2088: the connect is pinned to the address the resolver returns, so "localhost" is mapped to the local fake's own address.
  private val resolveLocal: String => Try[Array[InetAddress]] = _ => Success(Array(InetAddress.getByName("127.0.0.1")))
  private val admitAll: (String, InetAddress) => Boolean       = (_, _) => false

  private lazy val dir        = newTempDir("helio-tls-my-")
  private lazy val localhost  = SqlTlsTestCerts.mint(dir, "my-local", "localhost", "dns:localhost,ip:127.0.0.1")
  private lazy val otherHost  = SqlTlsTestCerts.mint(dir, "my-other", "other.example", "dns:other.example")

  private def cfg(port: Int, mode: SqlTlsMode) =
    SqlSourceConfig("mysql", "localhost", port, "appdb", "someuser", "somepassword", "SELECT 1", tlsMode = mode)

  private def connect(c: SqlSourceConfig, trust: Option[SqlTls.TestTrust] = None) =
    SqlConnectorDriver.connect(c, resolveLocal, admitAll, testTrustStore = trust)

  /** The one MySQL fake in TLS handshake-probe mode, bound to the address the resolver maps `localhost` to. */
  private def probe(tls: Option[SSLContext], offerSsl: Boolean, breakTls: Boolean = false) =
    new FakeMysqlServer(InetAddress.getByName("127.0.0.1"), tls = FakeMysqlServer.HandshakeProbe(tls, offerSsl, breakTls))

  private def withServer[T](server: FakeMysqlServer)(body: FakeMysqlServer => T): T =
    try body(server)
    finally server.close()

  "verify against a self-signed server" should {

    "be refused with SqlTlsRefusedException and receive no HandshakeResponse" in withServer(probe(Some(localhost.serverContext), offerSsl = true)) { fake =>
      intercept[SqlTlsRefusedException](connect(cfg(fake.port, SqlTlsMode.Verify)))
      fake.tlsResponse.get shouldBe false
      fake.plaintextResponse.get shouldBe false
    }

    "surface the exact curated message through execute" in withServer(probe(Some(localhost.serverContext), offerSsl = true)) { fake =>
      val res = Await.result(SqlConnectorDriver.execute(cfg(fake.port, SqlTlsMode.Verify), 10, resolveLocal, admitAll)(ExecutionContext.global), 30.seconds)
      res shouldBe Left(SqlTls.RefusedMessage)
    }
  }

  "verify against a trusted certificate for another host" should {

    "be refused with SqlTlsRefusedException (host mismatch)" in withServer(probe(Some(otherHost.serverContext), offerSsl = true)) { fake =>
      intercept[SqlTlsRefusedException](connect(cfg(fake.port, SqlTlsMode.Verify), Some(otherHost.testTrust)))
      fake.tlsResponse.get shouldBe false
    }
  }

  "verify against a trusted certificate for localhost (positive control)" should {

    "complete TLS and send the HandshakeResponse over it" in withServer(probe(Some(localhost.serverContext), offerSsl = true)) { fake =>
      val ex = intercept[Exception](connect(cfg(fake.port, SqlTlsMode.Verify), Some(localhost.testTrust)))
      ex should not be a[SqlTlsRefusedException]
      fake.tlsCompleted.get shouldBe true
      fake.tlsResponse.get shouldBe true
    }
  }

  "verify against a server without CLIENT_SSL" should {

    "be refused with SqlTlsRefusedException and receive no HandshakeResponse" in withServer(probe(None, offerSsl = false)) { fake =>
      intercept[SqlTlsRefusedException](connect(cfg(fake.port, SqlTlsMode.Verify)))
      fake.plaintextResponse.get shouldBe false
    }
  }

  "insecure" should {

    "send a plaintext HandshakeResponse to a server without TLS" in withServer(probe(None, offerSsl = false)) { fake =>
      val ex = intercept[Exception](connect(cfg(fake.port, SqlTlsMode.Insecure)))
      ex should not be a[SqlTlsRefusedException]
      fake.plaintextResponse.get shouldBe true
    }

    "complete the TLS handshake with a self-signed server" in withServer(probe(Some(localhost.serverContext), offerSsl = true)) { fake =>
      val ex = intercept[Exception](connect(cfg(fake.port, SqlTlsMode.Insecure)))
      ex should not be a[SqlTlsRefusedException]
      fake.tlsCompleted.get shouldBe true
    }

    "keep today's generic message when the TLS handshake breaks" in withServer(probe(Some(localhost.serverContext), offerSsl = true, breakTls = true)) { fake =>
      val res = Await.result(SqlConnectorDriver.execute(cfg(fake.port, SqlTlsMode.Insecure), 10, resolveLocal, admitAll)(ExecutionContext.global), 30.seconds)
      res shouldBe Left("SQL execution failed")
    }
  }
}
