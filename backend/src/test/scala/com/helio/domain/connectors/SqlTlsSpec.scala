package com.helio.domain.connectors

import com.helio.api.protocols.sources.{DataSourceConfigCodec, SqlSourceConfigPayload}
import com.helio.domain.model.{SqlSourceConfig, SqlTlsMode}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-1864 D1/D2/D3/D6: the pure parts: the (dialect, mode, testTrustStore) mapping table, the payload's `tlsMode` validation, the stored decode, and the pool fingerprint. */
class SqlTlsSpec extends AnyWordSpec with Matchers {

  private def cfg(dialect: String = "postgresql", mode: SqlTlsMode = SqlTlsMode.Verify) =
    SqlSourceConfig(dialect, "db.example.com", 5432, "app", "reader", "pw", "SELECT 1", tlsMode = mode)

  private def payload(tlsMode: Option[JsValue]) =
    SqlSourceConfigPayload("postgresql", "h", 5432, "d", "u", "p", "SELECT 1", tlsMode = tlsMode)

  "SqlTls.properties" should {

    "map Postgres verify to verify-full with the Helio trust factory and hostname verifier" in {
      SqlTls.properties("postgresql", SqlTlsMode.Verify, None) shouldBe Map(
        "sslmode"            -> "verify-full",
        "sslfactory"         -> classOf[SqlTlsPgSslFactory].getName,
        "sslhostnameverifier" -> classOf[SqlTlsPgHostnameVerifier].getName
      )
    }

    "map Postgres verify with a test trust store to the factory argument and password" in {
      val props = SqlTls.properties("postgresql", SqlTlsMode.Verify, Some(SqlTls.TestTrust("/t/trust.p12", "secret")))
      props("sslmode") shouldBe "verify-full"
      props("sslfactoryarg") shouldBe "/t/trust.p12"
      props(SqlTls.PgTrustPasswordProperty) shouldBe "secret"
    }

    "map Postgres insecure to an explicit sslmode=prefer and nothing else" in {
      SqlTls.properties("postgresql", SqlTlsMode.Insecure, None) shouldBe
        Map("sslmode" -> "prefer", "sslfactory" -> classOf[SqlTlsPgPreferFactory].getName)
    }

    "map MySQL verify to VERIFY_IDENTITY on the system trust store, with no public key retrieval" in {
      val props = SqlTls.properties("mysql", SqlTlsMode.Verify, None)
      props shouldBe Map("sslMode" -> "VERIFY_IDENTITY", "fallbackToSystemTrustStore" -> "true")
      props.keySet should not contain "allowPublicKeyRetrieval"
    }

    "map MySQL verify with a test trust store to a PKCS12 trust store without the system fallback" in {
      val props = SqlTls.properties("mysql", SqlTlsMode.Verify, Some(SqlTls.TestTrust("/t/trust.p12", "secret")))
      props("sslMode") shouldBe "VERIFY_IDENTITY"
      props("trustCertificateKeyStoreUrl") shouldBe "file:/t/trust.p12"
      props("trustCertificateKeyStoreType") shouldBe "PKCS12"
      props("trustCertificateKeyStorePassword") shouldBe "secret"
      props("fallbackToSystemTrustStore") shouldBe "false"
    }

    "map MySQL insecure to PREFERRED and keep public key retrieval only there" in {
      SqlTls.properties("mysql", SqlTlsMode.Insecure, None) shouldBe Map("sslMode" -> "PREFERRED", "allowPublicKeyRetrieval" -> "true")
    }
  }

  "SqlConnectorDriver" should {

    "carry every TLS key in Properties and none in the URL" in {
      SqlConnectorDriver.buildJdbcUrl(cfg("postgresql")) shouldBe "jdbc:postgresql://db.example.com:5432/app"
      SqlConnectorDriver.buildJdbcUrl(cfg("mysql")) shouldBe "jdbc:mysql://db.example.com:5432/app"
      SqlConnectorDriver.connectionProperties(cfg("mysql")).getProperty("sslMode") shouldBe "VERIFY_IDENTITY"
      SqlConnectorDriver.connectionProperties(cfg("postgresql", SqlTlsMode.Insecure)).getProperty("sslmode") shouldBe "prefer"
    }
  }

  "SqlSourceConfigPayload.tlsMode" should {

    "default to verify when absent or null" in {
      SqlSourceConfigPayload.toDomainChecked(payload(None)).map(_.tlsMode) shouldBe Right(SqlTlsMode.Verify)
      SqlSourceConfigPayload.toDomainChecked(payload(Some(JsNull))).map(_.tlsMode) shouldBe Right(SqlTlsMode.Verify)
    }

    "accept verify and insecure" in {
      SqlSourceConfigPayload.toDomainChecked(payload(Some(JsString("verify")))).map(_.tlsMode) shouldBe Right(SqlTlsMode.Verify)
      SqlSourceConfigPayload.toDomainChecked(payload(Some(JsString("insecure")))).map(_.tlsMode) shouldBe Right(SqlTlsMode.Insecure)
    }

    "refuse any other value or type, naming tlsMode" in {
      for (bad <- Seq(JsString("off"), JsBoolean(true), JsNumber(1), JsString(""), JsString("VERIFY"))) {
        val res = SqlSourceConfigPayload.toDomainChecked(payload(Some(bad)))
        res.isLeft shouldBe true
        res.left.toOption.get should include("tlsMode")
      }
    }

    "be written by fromDomain so a round trip carries it" in {
      SqlSourceConfigPayload.fromDomain(cfg(mode = SqlTlsMode.Insecure)).tlsMode shouldBe Some(JsString("insecure"))
      SqlSourceConfigPayload.fromDomain(cfg()).tlsMode shouldBe Some(JsString("verify"))
    }

    "decode a stored config without the key, or with an unknown value, as verify" in {
      val base = """{"dialect":"postgresql","host":"h","port":5432,"database":"d","user":"u","password":"p","query":"SELECT 1""""
      DataSourceConfigCodec.decodeSql(base + "}").tlsMode shouldBe SqlTlsMode.Verify
      DataSourceConfigCodec.decodeSql(base + ""","tlsMode":"banana"}""").tlsMode shouldBe SqlTlsMode.Verify
      DataSourceConfigCodec.decodeSql(base + ""","tlsMode":"insecure"}""").tlsMode shouldBe SqlTlsMode.Insecure
    }

    "round trip through the stored codec" in {
      val stored = DataSourceConfigCodec.encodeSql(cfg(mode = SqlTlsMode.Insecure))
      DataSourceConfigCodec.decodeSql(stored).tlsMode shouldBe SqlTlsMode.Insecure
    }
  }

  "SqlPoolRegistry.fingerprint" should {

    "differ between tlsMode values and nothing else changing" in {
      SqlPoolRegistry.fingerprint(cfg(mode = SqlTlsMode.Verify)) should not be SqlPoolRegistry.fingerprint(cfg(mode = SqlTlsMode.Insecure))
      SqlPoolRegistry.fingerprint(cfg(mode = SqlTlsMode.Verify)) shouldBe SqlPoolRegistry.fingerprint(cfg(mode = SqlTlsMode.Verify))
    }
  }
}
