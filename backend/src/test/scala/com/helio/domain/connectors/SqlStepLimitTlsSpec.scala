package com.helio.domain.connectors

import com.helio.testkit.{TempDirectorySupport, VerifiedEmbeddedPostgres}
import com.helio.testsupport.SqlGateProxy
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.nio.charset.StandardCharsets.US_ASCII
import java.nio.file.{Files, Path}
import java.nio.file.attribute.PosixFilePermissions
import java.security.KeyStore
import java.util.Base64
import scala.concurrent.duration._
import scala.concurrent.Future
import scala.util.Try

/** HEL-2264: an encrypted connection whose server stops reading, so that the client's write blocks. Real embedded PostgreSQL with TLS. */
class SqlStepLimitTlsSpec extends AnyWordSpec with Matchers with SqlStepSpecSupport with TempDirectorySupport {

  private var tls: EmbeddedPostgres = _

  override def beforeAll(): Unit = {
    super.beforeAll()
    val dir   = newTempDir("helio-step-tls-")
    val certs = SqlTlsTestCerts.mint(dir, "step", "localhost", "dns:localhost,ip:127.0.0.1")
    val store = KeyStore.getInstance("PKCS12")
    val in    = Files.newInputStream(certs.keyStore)
    try store.load(in, certs.password.toCharArray)
    finally in.close()
    val cert = pem(dir.resolve("server.crt"), "CERTIFICATE", store.getCertificate("srv").getEncoded)
    val key  = pem(dir.resolve("server.key"), "PRIVATE KEY", store.getKey("srv", certs.password.toCharArray).getEncoded)
    Files.setPosixFilePermissions(key, PosixFilePermissions.fromString("rw-------"))
    tls = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder()
      .setServerConfig("ssl", "on").setServerConfig("ssl_cert_file", cert.toString).setServerConfig("ssl_key_file", key.toString))
  }

  override def afterAll(): Unit = { tls.close(); super.afterAll() }

  private def pem(path: Path, label: String, der: Array[Byte]): Path = {
    val body = Base64.getMimeEncoder(64, "\n".getBytes(US_ASCII)).encodeToString(der)
    Files.writeString(path, s"-----BEGIN $label-----\n$body\n-----END $label-----\n")
  }

  /** A query text far larger than the socket buffers between the client and a proxy that stops reading. */
  private lazy val largeQuery = s"SELECT '${"x" * (8 * 1024 * 1024)}' AS v"

  private def behindTlsProxy[T](body: SqlGateProxy => T): T = {
    val proxy = new SqlGateProxy(tls.getPort)
    try body(proxy)
    finally proxy.close()
  }

  "a read whose query is being written to a server that stopped reading" should {
    "end at the read's own deadline" in behindTlsProxy { proxy =>
      val limits = caps(5.seconds, 10.seconds).copy(deadline = 1500.millis)
      val cfg    = configFor("postgresql", proxy.port, largeQuery)
      val (rows, claim) = newClaim()
      val (result, _) = bounded(6.seconds)(SqlConnectorDriver.readOn(cfg, 10, limits, null, claim) { () =>
        val conn = open(cfg, limits)
        val ssl  = conn.createStatement().executeQuery("SELECT ssl FROM pg_stat_ssl WHERE pid = pg_backend_pid()")
        ssl.next() shouldBe true
        ssl.getBoolean(1) shouldBe true
        proxy.stopReadingAfter(64 * 1024)
        conn
      })
      result.left.map(_.getClass) shouldBe Left(classOf[SqlReadDeadlineException])
      rows.inUse shouldBe 0L
    }
  }

  "a step around the same write" should {
    "end at its limit" in behindTlsProxy { proxy =>
      val conn = open(configFor("postgresql", proxy.port), caps(5.seconds, 1.second))
      proxy.stopReadingAfter(64 * 1024)
      val running = Future(Try(SqlOpenConnection.step(conn)(conn.prepareStatement(largeQuery).executeQuery())))
      val (result, _) = bounded(6.seconds)(running)
      result.failed.get shouldBe a[SqlStepLimitException]
    }
  }
}
