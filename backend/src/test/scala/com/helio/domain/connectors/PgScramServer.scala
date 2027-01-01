package com.helio.domain.connectors

import com.helio.testkit.VerifiedEmbeddedPostgres
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres

import java.nio.charset.StandardCharsets.US_ASCII
import java.nio.file.{Files, Path, Paths}
import java.nio.file.attribute.PosixFilePermissions
import java.security.KeyStore
import java.util.{Arrays, Base64}

/** HEL-2346: an embedded PostgreSQL whose user `helio` logs in with SCRAM, with TLS when `cert` is given. */
object PgScramServer {

  val User     = "helio"
  val Password = "helio-scram-password"

  def cluster(cert: Option[SqlTlsTestCerts], setup: Seq[String]): EmbeddedPostgres = {
    val pg = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder())
    val admin = pg.getPostgresDatabase.getConnection
    try {
      val statement = admin.createStatement()
      statement.execute("SET password_encryption = 'scram-sha-256'")
      statement.execute(s"CREATE ROLE $User LOGIN PASSWORD '$Password'")
      setup.foreach(sql => statement.execute(sql))
      val rs = statement.executeQuery("SHOW data_directory")
      rs.next()
      val data = Paths.get(rs.getString(1))
      cert.foreach { c =>
        val (certificate, key) = pemFiles(c, data)
        statement.execute(s"ALTER SYSTEM SET ssl_cert_file = '$certificate'")
        statement.execute(s"ALTER SYSTEM SET ssl_key_file = '$key'")
        statement.execute("ALTER SYSTEM SET ssl = 'on'")
      }
      Files.write(data.resolve("pg_hba.conf"), Arrays.asList(
        s"host all $User 127.0.0.1/32 scram-sha-256",
        "host all all 127.0.0.1/32 trust",
        "host all all ::1/128 trust",
        "local all all trust"
      ))
      statement.execute("SELECT pg_reload_conf()")
    } finally admin.close()
    pg
  }

  private def pemFiles(cert: SqlTlsTestCerts, dir: Path): (Path, Path) = {
    val store = KeyStore.getInstance("PKCS12")
    val in    = Files.newInputStream(cert.keyStore)
    try store.load(in, cert.password.toCharArray)
    finally in.close()
    def pem(name: String, kind: String, der: Array[Byte]): Path = {
      val body = Base64.getMimeEncoder(64, "\n".getBytes(US_ASCII)).encodeToString(der)
      val file = Files.createFile(dir.resolve(name), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
      Files.write(file, s"-----BEGIN $kind-----\n$body\n-----END $kind-----\n".getBytes(US_ASCII))
    }
    (pem("answers.crt", "CERTIFICATE", store.getCertificate("srv").getEncoded),
      pem("answers.key", "PRIVATE KEY", store.getKey("srv", cert.password.toCharArray).getEncoded))
  }
}
