package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.nio.charset.StandardCharsets
import java.security.{PublicKey, Signature}
import java.time.Instant
import java.util.Base64

/** HEL-542 D6 and D7: the account to host rule, the key shapes accepted, and the signed token checked with the public key. */
class SnowflakeAccountKeySpec extends AnyWordSpec with Matchers {

  import SnowflakeTestKeys._

  private val suffix = ".snowflakecomputing.com"

  "SnowflakeAccount.parse" should {
    "build the host from the identifier, lower-cased with '_' as '-', and name the account for the token" in {
      val table = Seq(
        ("myorg-account123", "myorg-account123", "MYORG-ACCOUNT123"),
        ("acme-marketing_test_account", "acme-marketing-test-account", "ACME-MARKETING_TEST_ACCOUNT"),
        ("xy12345.us-east-2.aws", "xy12345.us-east-2.aws", "XY12345"),
        ("XY12345", "xy12345", "XY12345"),
        ("a.b.c.d", "a.b.c.d", "A"),
        ("cn-org", "cn-org", "CN-ORG")
      )
      for ((raw, host, name) <- table) withClue(raw) {
        val a = SnowflakeAccount.parse(raw).toOption.get
        a.host shouldBe host + suffix
        a.jwtName shouldBe name
      }
    }

    "refuse everything that could change the host" in {
      val bad = Seq(
        "", "   ", "evil.com/", "a@evil.com", "a:443", "a#b", "a%2eb", "a..b", ".a", "a.", "-a", "a-", "a_", "a b", "a\tb", "a\nb", "a\u0000b",
        "accountü", "ａccount", "a?x=1", "a\\b", "[::1]", "a.b.c.d.e", "a" * 64, ("a" * 60 + ".") * 3 + "a" * 30
      )
      for (raw <- bad) withClue(s"<$raw>: ")(SnowflakeAccount.parse(raw) shouldBe Left(SnowflakeAccount.Malformed))
    }

    "say why a URL, a private link account and a China region are refused" in {
      for (raw <- Seq("https://myorg-account.snowflakecomputing.com", "http://x/y", "myorg-account.snowflakecomputing.com/"))
        withClue(raw)(SnowflakeAccount.parse(raw) shouldBe Left(SnowflakeAccount.UrlGiven))
      // The host pasted without a scheme, which would otherwise read as labels and get the domain appended a second time.
      for (
        raw <- Seq(
          "myorg-account.snowflakecomputing.com", "MYORG-ACCOUNT.SnowflakeComputing.COM", "myorg-account.snowflakecomputing.com.",
          "xy12345.us-east-2.aws.snowflakecomputing.com", "xy12345.snowflakecomputing.cn", "xy12345.SNOWFLAKECOMPUTING.CN."
        )
      ) withClue(raw)(SnowflakeAccount.parse(raw) shouldBe Left(SnowflakeAccount.UrlGiven))
      for (raw <- Seq("myorg-account.privatelink", "xy12345.us-east-1.PrivateLink"))
        withClue(raw)(SnowflakeAccount.parse(raw) shouldBe Left(SnowflakeAccount.PrivateLink))
      for (raw <- Seq("xy12345.cn-northwest-1.aws", "xy12345.CN-north-1"))
        withClue(raw)(SnowflakeAccount.parse(raw) shouldBe Left(SnowflakeAccount.ChinaRegion))
    }
  }

  "SnowflakePrivateKey.parse" should {
    "accept an unencrypted PKCS#8 RSA key of 2048 bits and report Snowflake's fingerprint" in {
      val key = SnowflakePrivateKey.parse(privatePem).toOption.get
      key.fingerprint shouldBe SnowflakeTestKeys.fingerprint(pair.getPublic)
      SnowflakePrivateKey.parse(privatePem.replace("\n", "\r\n")).isRight shouldBe true
    }

    "refuse each unsuitable key with its own message, quoting none of the input" in {
      val cases = Seq(
        pem("ENCRYPTED PRIVATE KEY", Array.fill[Byte](64)(1))                             -> SnowflakePrivateKey.Encrypted,
        "-----BEGIN RSA PRIVATE KEY-----\nProc-Type: 4,ENCRYPTED\nMARKERTEXT\n-----END RSA PRIVATE KEY-----" -> SnowflakePrivateKey.Encrypted,
        pem("RSA PRIVATE KEY", pair.getPrivate.getEncoded)                               -> SnowflakePrivateKey.Pkcs1,
        pkcs8Pem(ec())                                                                    -> SnowflakePrivateKey.NotRsa,
        pkcs8Pem(rsa(1024))                                                               -> SnowflakePrivateKey.TooShort,
        "MARKERTEXT"                                                                      -> SnowflakePrivateKey.Malformed,
        ""                                                                                -> SnowflakePrivateKey.Malformed,
        pem("PRIVATE KEY", "MARKERTEXT".getBytes)                                         -> SnowflakePrivateKey.Malformed,
        privatePem + privatePem                                                           -> SnowflakePrivateKey.Malformed,
        pem("PUBLIC KEY", pair.getPublic.getEncoded)                                      -> SnowflakePrivateKey.Malformed
      )
      for ((input, message) <- cases) SnowflakePrivateKey.parse(input) shouldBe Left(message)
      for ((_, message) <- cases) message should not include "MARKERTEXT"
      SnowflakePrivateKey.Encrypted should include("openssl")
      SnowflakePrivateKey.Pkcs1 should include("openssl")
    }

    "keep the key out of toString" in {
      val text = SnowflakePrivateKey.parse(privatePem).toOption.get.toString
      privateBody.foreach(line => text should not include line)
      text should include("redacted")
    }
  }

  "the token" should {
    "be an RS256 JWT the public key verifies, naming account, user and fingerprint, valid for at most five minutes" in {
      val key     = SnowflakePrivateKey.parse(privatePem).toOption.get
      val account = SnowflakeAccount.parse("myorg-acct_one").toOption.get
      val now     = Instant.parse("2026-12-26T10:00:00Z")
      val jwt     = key.jwt(account, "helio_svc", now)
      val parts   = jwt.split('.')
      parts should have size 3
      def decode(s: String) = new String(Base64.getUrlDecoder.decode(s), StandardCharsets.UTF_8).parseJson.asJsObject.fields
      decode(parts(0))("alg") shouldBe JsString("RS256")
      val claims = decode(parts(1))
      claims("iss") shouldBe JsString("MYORG-ACCT_ONE.HELIO_SVC." + SnowflakeTestKeys.fingerprint(pair.getPublic))
      claims("sub") shouldBe JsString("MYORG-ACCT_ONE.HELIO_SVC")
      claims("iat") shouldBe JsNumber(now.getEpochSecond)
      val JsNumber(exp) = claims("exp"): @unchecked
      (exp.toLong - now.getEpochSecond) should (be > 0L and be <= 300L)

      def verifies(k: PublicKey) = {
        val v = Signature.getInstance("SHA256withRSA")
        v.initVerify(k)
        v.update(s"${parts(0)}.${parts(1)}".getBytes(StandardCharsets.US_ASCII))
        v.verify(Base64.getUrlDecoder.decode(parts(2)))
      }
      verifies(pair.getPublic) shouldBe true
      verifies(otherPair.getPublic) shouldBe false
      privateBody.foreach(line => jwt should not include line)
    }

    "quote a user name that needs JSON escaping" in {
      val key = SnowflakePrivateKey.parse(privatePem).toOption.get
      val jwt = key.jwt(SnowflakeAccount.parse("a").toOption.get, "o\"ne", Instant.now())
      new String(Base64.getUrlDecoder.decode(jwt.split('.')(1)), StandardCharsets.UTF_8).parseJson.asJsObject.fields("sub") shouldBe JsString("A.O\"NE")
    }
  }
}
