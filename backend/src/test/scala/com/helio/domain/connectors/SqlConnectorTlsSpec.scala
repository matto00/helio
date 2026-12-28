package com.helio.domain.connectors

import com.helio.domain.model.{SqlSourceConfig, SqlTlsMode}
import com.helio.testkit.TempDirectorySupport
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.InetAddress
import java.nio.file.{Files, Path}
import java.nio.file.attribute.PosixFilePermissions
import java.sql.{Connection, DriverManager, SQLException}
import java.util.UUID
import scala.util.{Success, Try}

/** HEL-998 D4: pgjdbc wraps the factory's plain socket in TLS itself after the SSLRequest exchange,
 *  so the factory must not stand between the driver and the handshake. Proven against a real
 *  TLS-enabled Postgres with a throwaway self-signed certificate; cancelled (not passed) where
 *  `openssl` is unavailable to mint one. */
class SqlConnectorTlsSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll with TempDirectorySupport {

  private var certDir: Path                      = _
  private var tlsPostgres: Option[EmbeddedPostgres] = None

  private def opensslAvailable: Boolean = Try(new ProcessBuilder("openssl", "version").redirectErrorStream(true).start().waitFor() == 0).getOrElse(false)

  override def beforeAll(): Unit =
    if (opensslAvailable) {
      certDir = newTempDir("helio-tls-")
      val key  = certDir.resolve("server.key")
      val cert = certDir.resolve("server.crt")
      val exit = new ProcessBuilder("openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-keyout", key.toString,
        "-out", cert.toString, "-subj", "/CN=localhost", "-days", "1").redirectErrorStream(true).start().waitFor()
      require(exit == 0, "openssl failed to mint the test certificate")
      Files.setPosixFilePermissions(key, PosixFilePermissions.fromString("rw-------"))
      tlsPostgres = Some(
        VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder()
          .setServerConfig("ssl", "on")
          .setServerConfig("ssl_cert_file", cert.toString)
          .setServerConfig("ssl_key_file", key.toString)
          )
      )
    }

  override def afterAll(): Unit =
    try tlsPostgres.foreach(_.close())
    finally super.afterAll()

  // HEL-1864 D6 (c): the sslmode=require cases build Properties for Insecure (no verifying factory), keeping their meaning.
  private def config(port: Int, mode: SqlTlsMode = SqlTlsMode.Insecure) =
    SqlSourceConfig("postgresql", "localhost", port, "postgres", "postgres", "postgres", "SELECT 1", tlsMode = mode)

  /** The server's own openssl certificate (CN=localhost) as a PKCS12 trust store, so a Verify read can trust exactly it through the test seam. */
  private def trustOfServerCert(): SqlTls.TestTrust = {
    val store    = certDir.resolve("trust.p12")
    val password = UUID.randomUUID().toString
    val exit = new ProcessBuilder("keytool", "-importcert", "-noprompt", "-alias", "srv", "-file", certDir.resolve("server.crt").toString,
      "-keystore", store.toString, "-storetype", "PKCS12", "-storepass", password).redirectErrorStream(true).start().waitFor()
    require(exit == 0, "keytool failed to build the trust store")
    SqlTls.TestTrust(store.toString, password)
  }

  // HEL-2088: the connect is pinned to the address the resolver returns, so "localhost" maps to the embedded server's own address.
  private val localhostResolver: String => Try[Array[InetAddress]] = _ => Success(Array(InetAddress.getByName("127.0.0.1")))

  /** The pinned target for a raw `DriverManager` connect (the guard's `withPredicate` alone no longer names a destination). */
  private def localTarget(port: Int, predicate: InetAddress => Boolean) =
    ConnectTarget(Vector(InetAddress.getByName("127.0.0.1")), port, predicate, "localhost")

  private def sessionUsesTls(conn: Connection): Boolean = {
    val rs = conn.createStatement().executeQuery("SELECT ssl FROM pg_stat_ssl WHERE pid = pg_backend_pid()")
    rs.next() && rs.getBoolean(1)
  }

  "pgjdbc through PgEgressSocketFactory" should {

    "complete sslmode=require and report an encrypted session" in {
      assume(tlsPostgres.isDefined, "openssl unavailable: cannot mint a certificate for the TLS proof")
      val cfg   = config(tlsPostgres.get.getPort)
      val props = SqlConnectorDriver.connectionProperties(cfg)
      props.setProperty("sslmode", "require")
      val conn = EgressConnectGuard.withTarget(localTarget(cfg.port, _ => false))(DriverManager.getConnection(SqlConnectorDriver.buildJdbcUrl(cfg), props))
      try sessionUsesTls(conn) shouldBe true
      finally conn.close()
    }

    "use TLS through SqlConnectorDriver.connect under an explicit Insecure mode (sslmode=prefer)" in {
      assume(tlsPostgres.isDefined, "openssl unavailable: cannot mint a certificate for the TLS proof")
      val conn = SqlConnectorDriver.connect(
        config(tlsPostgres.get.getPort, SqlTlsMode.Insecure),
        localhostResolver,
        (_, _) => false
      )
      try sessionUsesTls(conn) shouldBe true
      finally conn.close()
    }

    "refuse the same self-signed server under Verify with SqlTlsRefusedException" in {
      assume(tlsPostgres.isDefined, "openssl unavailable: cannot mint a certificate for the TLS proof")
      intercept[SqlTlsRefusedException](SqlConnectorDriver.connect(
        config(tlsPostgres.get.getPort, SqlTlsMode.Verify),
        localhostResolver,
        (_, _) => false
      ))
    }

    "run a real query end to end under Verify once the server certificate is trusted through the test seam" in {
      assume(tlsPostgres.isDefined, "openssl unavailable: cannot mint a certificate for the TLS proof")
      val conn = SqlConnectorDriver.connect(
        config(tlsPostgres.get.getPort, SqlTlsMode.Verify),
        localhostResolver,
        (_, _) => false,
        testTrustStore = Some(trustOfServerCert())
      )
      try sessionUsesTls(conn) shouldBe true
      finally conn.close()
    }

    "still refuse a blocked address when sslmode=require is set" in {
      assume(tlsPostgres.isDefined, "openssl unavailable: cannot mint a certificate for the TLS proof")
      val cfg   = config(tlsPostgres.get.getPort)
      val props = SqlConnectorDriver.connectionProperties(cfg)
      props.setProperty("sslmode", "require")
      val ex = intercept[SQLException](EgressConnectGuard.withTarget(localTarget(cfg.port, _ => true))(DriverManager.getConnection(SqlConnectorDriver.buildJdbcUrl(cfg), props)))
      Iterator.iterate[Throwable](ex)(_.getCause).takeWhile(_ != null).exists(_.isInstanceOf[SqlEgressRefusedException]) shouldBe true
    }
  }
}
