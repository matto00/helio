package com.helio.domain.connectors

import java.nio.file.{Files, Path}
import java.security.KeyStore
import java.util.UUID
import javax.net.ssl.{KeyManagerFactory, SSLContext}

/** HEL-1864 D6: self-signed test certificates minted at TEST RUNTIME with the JDK `keytool` (PKCS12), under a caller-owned temp directory.
 *  Nothing is committed and nothing is printed: the store password is random per fixture and only ever handed to the JDK. */
final case class SqlTlsTestCerts(dir: Path, name: String, password: String, keyStore: Path, trustStore: Path) {

  /** The server side of a fake database: the private key of this certificate. */
  def serverContext: SSLContext = {
    val ks = KeyStore.getInstance("PKCS12")
    val in = Files.newInputStream(keyStore)
    try ks.load(in, password.toCharArray)
    finally in.close()
    val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm)
    kmf.init(ks, password.toCharArray)
    val ctx = SSLContext.getInstance("TLS")
    ctx.init(kmf.getKeyManagers, null, null)
    ctx
  }

  /** The client-side seam value: a trust store holding only this certificate. */
  def testTrust: SqlTls.TestTrust = SqlTls.TestTrust(trustStore.toString, password)
}

object SqlTlsTestCerts {

  /** A self-signed certificate whose subject alternative names are `sans` (e.g. `dns:localhost,ip:127.0.0.1`). */
  def mint(dir: Path, name: String, cn: String, sans: String): SqlTlsTestCerts = {
    val password = UUID.randomUUID().toString
    val ks       = dir.resolve(s"$name.p12")
    val cer      = dir.resolve(s"$name.cer")
    val ts       = dir.resolve(s"$name-trust.p12")
    keytool("-genkeypair", "-alias", "srv", "-keyalg", "RSA", "-keysize", "2048", "-validity", "1", "-dname", s"CN=$cn", "-ext", s"SAN=$sans",
      "-storetype", "PKCS12", "-keystore", ks.toString, "-storepass", password, "-keypass", password)
    keytool("-exportcert", "-alias", "srv", "-keystore", ks.toString, "-storepass", password, "-file", cer.toString)
    keytool("-importcert", "-noprompt", "-alias", "srv", "-file", cer.toString, "-keystore", ts.toString, "-storetype", "PKCS12", "-storepass", password)
    SqlTlsTestCerts(dir, name, password, ks, ts)
  }

  private def keytool(args: String*): Unit = {
    val pb   = new ProcessBuilder(("keytool" +: args): _*).redirectErrorStream(true)
    val p    = pb.start()
    // Drained and discarded: keytool's output is never shown (it can echo a distinguished name, never a key).
    p.getInputStream.readAllBytes()
    val exit = p.waitFor()
    require(exit == 0, s"keytool ${args.headOption.getOrElse("")} failed with exit $exit")
  }
}
