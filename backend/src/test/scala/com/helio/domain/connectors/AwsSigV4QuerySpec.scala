package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.time.Instant

/** HEL-583 task 1.3: the canonical query string against AWS's PUBLISHED vectors. Every expected value is a literal copied from the publication, never
 *  computed by the code under test.
 *
 *  S3 examples ("Signature Calculations for the Authorization Header", S3 API reference):
 *  https://docs.aws.amazon.com/AmazonS3/latest/API/sig-v4-header-based-auth.html (read 2026-12-24 through the web.archive.org copy; the live URL
 *  redirects to the guide's front page).
 *  Signature V4 test suite (AWS's `aws-c-auth`):
 *  https://github.com/awslabs/aws-c-auth/tree/main/tests/aws-signing-test-suite/v4 */
class AwsSigV4QuerySpec extends AnyWordSpec with Matchers {

  private val emptyHash = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"

  private def s3Signature(query: String): String =
    AwsSigV4.sign(
      method = "GET",
      canonicalUri = "/",
      canonicalQuery = query,
      headers = Vector("host" -> "examplebucket.s3.amazonaws.com", "x-amz-content-sha256" -> emptyHash, "x-amz-date" -> "20130524T000000Z"),
      signedHeaders = Vector("host", "x-amz-content-sha256", "x-amz-date"),
      payloadHash = emptyHash,
      region = "us-east-1",
      service = "s3",
      time = Instant.parse("2013-05-24T00:00:00Z"),
      key = S3AccessKey.validated("AKIAIOSFODNN7EXAMPLE", "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY").toOption.get
    ).signature

  private def suiteSignature(query: String): String =
    AwsSigV4.sign(
      method = "GET",
      canonicalUri = "/",
      canonicalQuery = query,
      headers = Vector("host" -> "example.amazonaws.com", "x-amz-date" -> "20150830T123600Z"),
      signedHeaders = Vector("host", "x-amz-date"),
      payloadHash = emptyHash,
      region = "us-east-1",
      service = "service",
      time = Instant.parse("2015-08-30T12:36:00Z"),
      key = S3AccessKey.validated("AKIDEXAMPLE", "wJalrXUtnFEMI/K7MDENG+bPxRfiCYEXAMPLEKEY").toOption.get
    ).signature

  "the canonical query" should {
    "sort by name and give the documented signature of GET Bucket (List Objects)" in {
      val query = AwsSigV4.canonicalQuery(Seq("prefix" -> "J", "max-keys" -> "2"))
      query shouldBe "max-keys=2&prefix=J"
      s3Signature(query) shouldBe "34b48302e7b5fa45bde8084f4b7868a86f0a534bc59db6670ed5711ef69dc6f7"
    }

    "write a parameter without a value with its '=' (the documented GET Bucket lifecycle example)" in {
      val query = AwsSigV4.canonicalQuery(Seq("lifecycle" -> ""))
      query shouldBe "lifecycle="
      s3Signature(query) shouldBe "fea454ca298b7da1c68078a5d1bdbfbbe0d65c699e0f91ac7a200a0136783543"
    }

    "match the suite's get-vanilla-query-order-key-case" in {
      val query = AwsSigV4.canonicalQuery(Seq("Param2" -> "value2", "Param1" -> "value1"))
      query shouldBe "Param1=value1&Param2=value2"
      suiteSignature(query) shouldBe "b97d918cfa904a5beff61c982a1b6f458b799221646efd99d3219ec94cdf2500"
    }

    "match the suite's get-vanilla-query-order-encoded (names sorted as encoded)" in {
      val query = AwsSigV4.canonicalQuery(Seq("Param-3" -> "Value3", "Param" -> "Value2", "\u1234" -> "Value1"))
      query shouldBe "%E1%88%B4=Value1&Param=Value2&Param-3=Value3"
      suiteSignature(query) shouldBe "371d3713e185cc334048618a97f809c9ffe339c62934c032af5a0e595648fcac"
    }

    "match the suite's get-vanilla-query-unreserved (nothing unreserved is encoded)" in {
      val all   = "-._~0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
      val query = AwsSigV4.canonicalQuery(Seq(all -> all))
      query shouldBe s"$all=$all"
      suiteSignature(query) shouldBe "9c3e54bfcdf0b19771a7f523ee5669cdf59bc7cc0884027167c21bb143a40197"
    }

    "encode '/', '+', space, '=', '&' and non-ASCII bytes in a value" in {
      AwsSigV4.canonicalQuery(Seq("prefix" -> "a/b c+d=e&é")) shouldBe "prefix=a%2Fb%20c%2Bd%3De%26%C3%A9"
    }
  }
}
