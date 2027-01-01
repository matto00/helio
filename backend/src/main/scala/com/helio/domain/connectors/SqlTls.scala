package com.helio.domain.connectors

import com.helio.domain.model.SqlTlsMode
import com.mysql.cj.Messages
import com.mysql.cj.exceptions.UnableToConnectException
import org.postgresql.ssl.{LibPQFactory, PGjdbcHostnameVerifier, WrappedFactory}
import org.postgresql.util.{GT, PSQLException, PSQLState}

import java.io.IOException
import java.net.{InetAddress, Socket}
import java.nio.file.{Files, Paths}
import java.security.KeyStore
import java.security.cert.CertificateException
import java.util.Properties
import javax.net.ssl.{HostnameVerifier, SSLContext, SSLException, SSLSession, SSLSocketFactory, TrustManagerFactory}

/** HEL-1864 D4: a `verify` source's connection was refused for a TLS reason (no TLS offered, an untrusted certificate, or a certificate for another host).
 *  Typed, like [[SqlEgressRefusedException]], so every surface can tell it from any other driver failure without matching text. The cause is kept
 *  for the server log only; the message is the fixed, value-free [[SqlTls.RefusedMessage]]. */
final class SqlTlsRefusedException(cause: Throwable) extends RuntimeException(SqlTls.RefusedMessage, cause)

/** Thrown by [[SqlTlsPgHostnameVerifier]] instead of returning false, so a Postgres host mismatch is typed in the cause chain (pgjdbc's own mismatch error is
 *  a cause-less `CONNECTION_FAILURE` with localizable text). Value-free. */
final class SqlTlsHostMismatchException extends RuntimeException("TLS host name mismatch")

/** HEL-1864 D2: pgjdbc `sslfactory` for `verify`. pgjdbc's default factory reads `~/.postgresql/root.crt`, not the JVM trust store. With no
 *  `sslfactoryarg` this wraps the JVM default `SSLSocketFactory` (exactly what pgjdbc's own `DefaultJavaSSLFactory` does); with one (test-only, via
 *  [[SqlTls.TestTrust]]) it trusts only the PKCS12 store at that path. Constructed by pgjdbc with the connection Properties. */
final class SqlTlsPgSslFactory(info: Properties) extends WrappedFactory {
  factory = Option(info.getProperty("sslfactoryarg")).filter(_.nonEmpty) match {
    case None       => SSLSocketFactory.getDefault.asInstanceOf[SSLSocketFactory]
    case Some(path) => SqlTlsPgSslFactory.trustOnly(path, info.getProperty(SqlTls.PgTrustPasswordProperty, ""))
  }

  // HEL-2346: pgjdbc layers TLS over its connected socket; the result is wrapped so that what it decrypts is checked. The other
  // overloads would make a socket without the check, and pgjdbc does not call them.
  override def createSocket(socket: Socket, host: String, port: Int, autoClose: Boolean): Socket =
    PgCheckedSslSocket.around(socket)(super.createSocket(socket, host, port, autoClose))

  override def createSocket(host: String, port: Int): Socket                                           = PgTlsOverloads.refuse()
  override def createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket   = PgTlsOverloads.refuse()
  override def createSocket(host: InetAddress, port: Int): Socket                                      = PgTlsOverloads.refuse()
  override def createSocket(address: InetAddress, port: Int, local: InetAddress, localPort: Int): Socket = PgTlsOverloads.refuse()
}

/** HEL-2346: pgjdbc `sslfactory` for `insecure`: pgjdbc's own [[LibPQFactory]] (no verification under `sslmode=prefer`, as before), with
 *  the TLS socket wrapped as for `verify`. */
final class SqlTlsPgPreferFactory(info: Properties) extends LibPQFactory(info) {
  override def createSocket(socket: Socket, host: String, port: Int, autoClose: Boolean): Socket =
    PgCheckedSslSocket.around(socket)(super.createSocket(socket, host, port, autoClose))

  override def createSocket(host: String, port: Int): Socket                                           = PgTlsOverloads.refuse()
  override def createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket   = PgTlsOverloads.refuse()
  override def createSocket(host: InetAddress, port: Int): Socket                                      = PgTlsOverloads.refuse()
  override def createSocket(address: InetAddress, port: Int, local: InetAddress, localPort: Int): Socket = PgTlsOverloads.refuse()
}

private object PgTlsOverloads {
  def refuse(): Nothing = throw new IOException("TLS is layered over a checked socket only")
}

object SqlTlsPgSslFactory {
  private def trustOnly(path: String, password: String): SSLSocketFactory = {
    val ks = KeyStore.getInstance("PKCS12")
    val in = Files.newInputStream(Paths.get(path))
    try ks.load(in, password.toCharArray)
    finally in.close()
    val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm)
    tmf.init(ks)
    val ctx = SSLContext.getInstance("TLS")
    ctx.init(null, tmf.getTrustManagers, null)
    ctx.getSocketFactory
  }
}

/** HEL-1864 D2: pgjdbc `sslhostnameverifier` for `verify-full`: pgjdbc's own verifier, but a mismatch throws the typed [[SqlTlsHostMismatchException]]. */
final class SqlTlsPgHostnameVerifier extends HostnameVerifier {
  override def verify(hostname: String, session: SSLSession): Boolean =
    if (PGjdbcHostnameVerifier.INSTANCE.verify(hostname, session)) true else throw new SqlTlsHostMismatchException
}

/** HEL-1864 D2/D4: the one place that maps `(dialect, SqlTlsMode)` to driver connection Properties and classifies a driver failure as a TLS refusal.
 *  No TLS literal appears anywhere else. Every key is a Property, never URL text (the URL keeps only host, port and database). */
object SqlTls {

  /** The curated, value-free refusal text: no host, user, password, certificate content or driver text. The literal key `tlsMode` lets API and MCP callers act on it. */
  val RefusedMessage: String =
    "The database server did not pass TLS verification (it offered no TLS, or its certificate is untrusted or for another host). " +
      "If it has no publicly trusted certificate for its host, set the source's tlsMode to \"insecure\" (encrypts when offered, never verified)."

  /** Test-only trust seam (D2): a PKCS12 trust store and its password. Production callers never pass one and no config key reaches it. */
  final case class TestTrust(path: String, password: String)

  /** Helio-owned Property carrying the test trust store's password to [[SqlTlsPgSslFactory]]. */
  val PgTrustPasswordProperty = "helioTlsTrustStorePassword"

  def properties(dialect: String, mode: SqlTlsMode, testTrust: Option[TestTrust]): Map[String, String] =
    (dialect, mode) match {
      case ("postgresql", SqlTlsMode.Verify) =>
        Map(
          "sslmode"             -> "verify-full",
          "sslfactory"          -> classOf[SqlTlsPgSslFactory].getName,
          "sslhostnameverifier" -> classOf[SqlTlsPgHostnameVerifier].getName
        ) ++ testTrust.map(t => Map("sslfactoryarg" -> t.path, PgTrustPasswordProperty -> t.password)).getOrElse(Map.empty)
      case ("postgresql", SqlTlsMode.Insecure) => Map("sslmode" -> "prefer", "sslfactory" -> classOf[SqlTlsPgPreferFactory].getName)
      case (_, SqlTlsMode.Verify) =>
        testTrust match {
          case None => Map("sslMode" -> "VERIFY_IDENTITY", "fallbackToSystemTrustStore" -> "true")
          case Some(t) =>
            Map(
              "sslMode"                          -> "VERIFY_IDENTITY",
              "trustCertificateKeyStoreUrl"      -> s"file:${t.path}",
              "trustCertificateKeyStoreType"     -> "PKCS12",
              "trustCertificateKeyStorePassword" -> t.password,
              "fallbackToSystemTrustStore"       -> "false"
            )
        }
      // An `insecure` source already accepts an unverified server, so public-key retrieval stays here only (caching_sha2_password over plaintext).
      case (_, SqlTlsMode.Insecure) => Map("sslMode" -> "PREFERRED", "allowPublicKeyRetrieval" -> "true")
    }

  /** The typed refusal for a failure of `connect`, or `None`. Only `Verify` classifies: under `Insecure` a broken TLS handshake keeps the generic message
   *  (telling an `insecure` owner to choose `insecure` is wrong). No host, user or Helio-written text is ever matched. */
  def classify(mode: SqlTlsMode, failure: Throwable): Option[SqlTlsRefusedException] =
    if (mode != SqlTlsMode.Verify) None
    else if (chain(failure).exists(isTlsFailure)) Some(new SqlTlsRefusedException(failure))
    else None

  private def chain(e: Throwable): Iterator[Throwable] = Iterator.iterate(e)(_.getCause).takeWhile(_ != null).take(20)

  private def isTlsFailure(t: Throwable): Boolean = t match {
    case _: SSLException | _: SqlTlsHostMismatchException | _: CertificateException => true
    // The driver's own localizer, evaluated at runtime, so it tracks the driver's locale.
    case p: PSQLException => p.getSQLState == PSQLState.CONNECTION_REJECTED.getState && p.getMessage == GT.tr("The server does not support SSL.")
    // Connector/J's "SSL Connection required, but not provided by server." resource; the other UnableToConnectExceptions differ.
    case u: UnableToConnectException => u.getMessage == Messages.getString("MysqlIO.15")
    case _ => false
  }
}
