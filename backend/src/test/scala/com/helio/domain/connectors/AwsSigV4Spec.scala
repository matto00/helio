package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.time.Instant

/** HEL-568 P1: the SigV4 signer against two externally derived known-answer vectors (AWS's `get-vanilla` suite case and the S3 GetObject example
 *  of the S3 API reference), then S3-shaped path encodings. The expected strings are LITERALS copied from proofs.md, never recomputed. */
class AwsSigV4Spec extends AnyWordSpec with Matchers {

  private val emptyHash = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"

  "the signer on the AWS get-vanilla vector" should {
    val key = S3AccessKey.validated("AKIDEXAMPLE", "wJalrXUtnFEMI/K7MDENG+bPxRfiCYEXAMPLEKEY").toOption.get
    val signed = AwsSigV4.sign(
      method = "GET",
      canonicalUri = "/",
      canonicalQuery = "",
      headers = Vector("host" -> "example.amazonaws.com", "x-amz-date" -> "20150830T123600Z"),
      signedHeaders = Vector("host", "x-amz-date"),
      payloadHash = emptyHash,
      region = "us-east-1",
      service = "service",
      time = Instant.parse("2015-08-30T12:36:00Z"),
      key = key
    )

    "build the canonical request, hash it and sign it byte for byte" in {
      signed.canonicalRequest shouldBe "GET\n/\n\nhost:example.amazonaws.com\nx-amz-date:20150830T123600Z\n\nhost;x-amz-date\n" + emptyHash
      signed.canonicalRequestHash shouldBe "bb579772317eb040ac9ed261061d46c1f17a8133879d6129b6e1c25292927e63"
      signed.signature shouldBe "5fa00fa31553b73ebf1942676e86291e8372ff2a2260956d9b8aae1d763fbf31"
      signed.authorization shouldBe
        "AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/20150830/us-east-1/service/aws4_request, SignedHeaders=host;x-amz-date, Signature=5fa00fa31553b73ebf1942676e86291e8372ff2a2260956d9b8aae1d763fbf31"
    }
  }

  "the signer on the AWS S3 GetObject example" should {
    val key = S3AccessKey.validated("AKIAIOSFODNN7EXAMPLE", "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY").toOption.get
    val signed = AwsSigV4.sign(
      method = "GET",
      canonicalUri = "/test.txt",
      canonicalQuery = "",
      headers = Vector(
        "host"                 -> "examplebucket.s3.amazonaws.com",
        "range"                -> "bytes=0-9",
        "x-amz-content-sha256" -> emptyHash,
        "x-amz-date"           -> "20130524T000000Z"
      ),
      signedHeaders = Vector("host", "range", "x-amz-content-sha256", "x-amz-date"),
      payloadHash = emptyHash,
      region = "us-east-1",
      service = "s3",
      time = Instant.parse("2013-05-24T00:00:00Z"),
      key = key
    )

    "match the documented canonical-request hash and signature" in {
      signed.canonicalRequestHash shouldBe "7344ae5b7ee6c3e7e6b0fe0640412a37625d1fbfff95c48bbb2dc43964946972"
      signed.signature shouldBe "f0e8bdb87c964420e857bd35b5d6ed310bd44f0170aba48dd91039c6036bdb41"
    }

    "keep the signature, the string to sign and the authorization out of toString" in {
      val text = signed.toString
      text should not include signed.signature
      text should not include signed.authorization
      text should not include signed.stringToSign
      text should not include "AKIAIOSFODNN7EXAMPLE"
    }
  }

  "the canonical path" should {
    "percent-encode each key byte once, keep the unreserved set and the separators, and never normalise" in {
      val cases = Seq(
        "/bucket/a b.csv"   -> "/bucket/a%20b.csv",
        "/bucket/a+b.csv"   -> "/bucket/a%2Bb.csv",
        "/bucket/100%.csv"  -> "/bucket/100%25.csv",
        "/bucket/~t.csv"    -> "/bucket/~t.csv",
        "/bucket/a//b.csv"  -> "/bucket/a//b.csv",
        "/bucket/é.csv" -> "/bucket/%C3%A9.csv",
        "/bucket/x\r\ny.csv" -> "/bucket/x%0D%0Ay.csv",
        "/bucket/A-z_0.9"   -> "/bucket/A-z_0.9"
      )
      cases.foreach { case (in, out) => AwsSigV4.encodePath(in) shouldBe out }
    }
  }

  "S3AccessKey" should {
    "accept the documented shapes and keep the secret out of toString" in {
      val k = S3AccessKey.validated("minioadmin", "minioadmin").toOption.get
      k.toString should not include "minioadmin"
      S3AccessKey.validated("AKIAIOSFODNN7EXAMPLE", "s3cret/with+chars=").isRight shouldBe true
    }

    "refuse a short, long or badly shaped id, and an empty or over-long or spaced secret, quoting none of it" in {
      val bad = Seq("zq", "z" * 129, "has space", "a/b/c", "a,b,c", "a=b=c", "ééé") -> Seq("", "x" * 257, "has space", "tab\tx")
      bad._1.foreach(id => S3AccessKey.validated(id, "ok-secret").left.toOption.get should not include id)
      bad._2.foreach(s => S3AccessKey.validated("AKIAOK", s).left.toOption.get should not include "has space")
      S3AccessKey.validated("AKIAOK", "x" * 257).isLeft shouldBe true
    }

    "round-trip through the stored JSON and refuse a malformed blob with one fixed message" in {
      val k = S3AccessKey.validated("AKIAOK", "sec").toOption.get
      S3AccessKey.parse(k.toJson).isRight shouldBe true
      for (raw <- Seq("{not json", "[]", """{"accessKeyId":"AKIAOK"}""", """{"accessKeyId":1,"secretAccessKey":"x"}""", """{"accessKeyId":"a b","secretAccessKey":"x"}"""))
        S3AccessKey.parse(raw) shouldBe Left(S3AccessKey.Malformed)
    }
  }
}
