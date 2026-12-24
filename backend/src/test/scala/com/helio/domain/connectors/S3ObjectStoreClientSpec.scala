package com.helio.domain.connectors

import com.helio.domain.connectors.GuardedObjectFetch.Failure
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers.RawHeader
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.InetAddress
import java.time.Instant
import scala.concurrent.duration._
import scala.concurrent.{Await, Future}
import scala.util.Success

/** HEL-568 P2 and D5: the request sent is the request signed (a signature-verifying loopback stub recomputes SigV4 from the raw request target
 *  and the received Host), the URL builder on its own (the loopback stub base bypasses it), and the HEAD and GET shapes of the client. */
class S3ObjectStoreClientSpec extends AnyWordSpec with Matchers with S3Stub {

  private val fetcher = new GuardedObjectFetch((_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))), (_, _) => false)(s3System)
  private val fixedNow = Instant.parse("2026-12-23T10:00:00Z")

  private def client(base: Option[String] = Some(stubOrigin), keys: Future[Either[String, S3AccessKey]] = Future.successful(S3AccessKey.parse(keyJson))) =
    new S3ObjectStoreClient(base, "us-east-1", fetcher, () => keys, () => 10.seconds, () => fixedNow)

  private def stat(c: S3ObjectStoreClient, key: String): Either[String, ObjectStat] =
    Await.result(c.open(ObjectLocation("my-bucket", key)).flatMap {
      case Left(e)  => Future.successful(Left(e))
      case Right(s) => s.stat()
    }, 30.seconds)

  private def read(c: S3ObjectStoreClient, key: String): Either[String, Array[Byte]] =
    Await.result(c.open(ObjectLocation("my-bucket", key)).flatMap {
      case Left(e) => Future.successful(Left(e))
      case Right(s) =>
        s.stat().flatMap {
          case Left(e)   => Future.successful(Left(e))
          case Right(st) => s.read(st, 1000L)
        }
    }, 30.seconds)

  "the request target on the wire" should {
    val cases = Seq(
      "a b.csv"    -> "/my-bucket/a%20b.csv",
      "a+b.csv"    -> "/my-bucket/a%2Bb.csv",
      "100%.csv"   -> "/my-bucket/100%25.csv",
      "é.csv" -> "/my-bucket/%C3%A9.csv",
      "a//b.csv"   -> "/my-bucket/a//b.csv",
      "~t.csv"     -> "/my-bucket/~t.csv",
      "x\r\ny.csv" -> "/my-bucket/x%0D%0Ay.csv",
      "dir/in side/k.csv" -> "/my-bucket/dir/in%20side/k.csv"
    )

    "equal the signed canonical URI for every awkward key, on HEAD and on GET (the stub verified each signature)" in {
      for ((key, target) <- cases) {
        reset(objectScript("a\n1\n"))
        read(client(), key) shouldBe a[Right[_, _]]
        withClue(s"key $key: ")(seenList.map(_.rawTarget) shouldBe List(target, target))
        withClue(s"key $key: ")(seenList.map(_.verified) shouldBe List(true, true))
        seenList.map(_.method) shouldBe List("HEAD", "GET")
      }
    }

    "sign the Host the stub received, with the stub's non-default port" in {
      reset(objectScript("a\n1\n"))
      read(client(), "k.csv") shouldBe a[Right[_, _]]
      seenList.map(_.host).distinct shouldBe List(s"127.0.0.1:$s3Port")
      seenList.forall(_.verified) shouldBe true
    }

    "carry only the stored key's id in every Credential, send If-Match on the GET and nothing on the HEAD" in {
      reset(objectScript("a\n1\n"))
      read(client(), "k.csv") shouldBe a[Right[_, _]]
      seenList.map(_.credentialId).distinct shouldBe List(testKeyId)
      headRequests.head.ifMatch shouldBe None
      getRequests.head.ifMatch shouldBe Some(etag)
    }

    "be refused at the stub when signed with the wrong secret (the verifier is not a rubber stamp)" in {
      reset(objectScript("a\n1\n"))
      val wrongSecret = client(keys = Future.successful(S3AccessKey.validated(testKeyId, "not-the-right-secret")))
      read(wrongSecret, "k.csv").left.toOption.get shouldBe S3ObjectStoreClient.ForbiddenMessage
      seenList.map(_.verified) shouldBe List(false)
    }
  }

  "the URL builder" should {
    "use a virtual-hosted URL for a dotless bucket on AWS" in {
      S3ObjectStoreClient.target("my-bucket", "a b.csv", "eu-west-1", None) shouldBe
        Right(S3Target("https://my-bucket.s3.eu-west-1.amazonaws.com/a%20b.csv", "/a%20b.csv", "my-bucket.s3.eu-west-1.amazonaws.com"))
    }

    "use path-style for a dotted bucket on AWS (a wildcard certificate does not cover dotted names)" in {
      S3ObjectStoreClient.target("my.bucket", "k.csv", "eu-west-1", None) shouldBe
        Right(S3Target("https://s3.eu-west-1.amazonaws.com/my.bucket/k.csv", "/my.bucket/k.csv", "s3.eu-west-1.amazonaws.com"))
    }

    "always use path-style on an endpoint override, keeping a non-default port in the signed host" in {
      S3ObjectStoreClient.target("b", "k.csv", "auto", Some("https://minio.example.com:9443")) shouldBe
        Right(S3Target("https://minio.example.com:9443/b/k.csv", "/b/k.csv", "minio.example.com:9443"))
      S3ObjectStoreClient.target("b", "k.csv", "auto", Some("https://r2.example.com")) shouldBe
        Right(S3Target("https://r2.example.com/b/k.csv", "/b/k.csv", "r2.example.com"))
    }

    "sign the host Pekko will send: lowercased, with a default :443 dropped, never the raw input string" in {
      S3ObjectStoreClient.target("b", "k.csv", "auto", Some("https://MINIO.Example.com")).toOption.get.host shouldBe "minio.example.com"
      S3ObjectStoreClient.target("b", "k.csv", "auto", Some("https://r2.example.com:443")).toOption.get.host shouldBe "r2.example.com"
      S3ObjectStoreClient.target("b", "k.csv", "auto", Some("https://minio.example.com:9443")).toOption.get.host shouldBe "minio.example.com:9443"
    }

    "refuse an endpoint that is not an https URL with a host and nothing else" in {
      for (bad <- Seq("http://minio.local:9000", "https://u:p@minio.example.com", "https://minio.example.com/path", "https://minio.example.com/?q=1", "https://minio.example.com/#f", "minio.example.com", "ftp://x.example.com"))
        S3ObjectStoreClient.target("b", "k.csv", "auto", Some(bad)).isLeft shouldBe true
    }
  }

  "the stored endpoint" should {
    "be canonical: the host lowercased, a default :443 and a trailing slash dropped" in {
      S3ConnectorDriver.validateEndpoint("https://MINIO.Example.com") shouldBe Right("https://minio.example.com")
      S3ConnectorDriver.validateEndpoint("https://r2.example.com:443/") shouldBe Right("https://r2.example.com")
      S3ConnectorDriver.validateEndpoint("https://minio.example.com:9443") shouldBe Right("https://minio.example.com:9443")
    }

    "be refused with a message that quotes none of the input" in {
      for (bad <- Seq("http://minio.local:9000", "https://user:SECRET-PW@minio.example.com", "https://minio.example.com/SECRET-PATH", "https://x.example.com/?k=SECRET-Q")) {
        val msg = S3ConnectorDriver.validateEndpoint(bad).left.toOption.get
        msg should not include "SECRET"
        msg should not include "minio"
      }
    }
  }

  "a read" should {
    "stat with a signed HEAD for the size and the ETag, and no GET" in {
      reset(objectScript("a\n1\n"))
      stat(client(), "k.csv") shouldBe Right(ObjectStat(4L, etag))
      seenList.map(_.method) shouldBe List("HEAD")
    }

    "refuse an empty, zero-length or unsized HEAD and a missing ETag, never reading on" in {
      val noSize = HttpResponse(headers = List(RawHeader("ETag", etag)), entity = HttpEntity.Empty)
      val zero   = HttpResponse(headers = List(RawHeader("ETag", etag)), entity = HttpEntity(ContentTypes.`application/octet-stream`, Array.empty[Byte]))
      val noEtag = HttpResponse(entity = HttpEntity(ContentTypes.`application/octet-stream`, "abcd".getBytes))
      for (resp <- Seq(noSize, zero, noEtag)) {
        reset(_ => resp)
        stat(client(), "k.csv") shouldBe Left(S3ObjectStoreClient.EmptyOrUnsizedMessage)
        getRequests shouldBe empty
      }
    }

    "refuse a 412 on the GET with the changed-object text" in {
      reset(s => if (s.method == "HEAD") objectScript("a\n1\n")(s) else status(412))
      read(client(), "k.csv") shouldBe Left(S3ObjectStoreClient.ChangedMessage)
    }

    "stop a body that streams past the cap" in {
      reset(s => if (s.method == "HEAD") objectScript("a\n")(s) else HttpResponse(entity = HttpEntity(ContentTypes.`application/octet-stream`, ("x" * 5000).getBytes)))
      val c = client()
      val r = Await.result(c.open(ObjectLocation("my-bucket", "k.csv")).flatMap(_.toOption.get.read(ObjectStat(2L, etag), 100L)), 30.seconds)
      r shouldBe Left(ObjectStorageRead.OverCap)
    }

    "refuse an unusable key before any request" in {
      reset(objectScript("a\n1\n"))
      val r = Await.result(client(keys = Future.successful(Left(S3AccessKey.Malformed))).open(ObjectLocation("my-bucket", "k.csv")), 10.seconds)
      r.left.toOption.get shouldBe S3AccessKey.Malformed
      seenList shouldBe empty
    }
  }

  "GuardedObjectFetch.head" should {
    // The raw HEAD fetch sends no signature, so the verifier is off for exactly this call.
    def head(url: String) = {
      enforceSignature = false
      try Await.result(fetcher.head(url, None, Nil, 5.seconds), 10.seconds)
      finally enforceSignature = true
    }

    "report the declared size only for a sized entity and the ETag verbatim" in {
      reset(objectScript("hello"))
      val r = head(s"$stubOrigin/x").toOption.get
      r.declaredSize shouldBe Some(5L)
      r.etag shouldBe Some(etag)
    }

    "answer None for an empty entity and a Failure for a non-2xx, a 3xx and a blocked host" in {
      reset(_ => HttpResponse(entity = HttpEntity.Empty))
      head(s"$stubOrigin/x").toOption.get.declaredSize shouldBe None
      reset(_ => status(403))
      head(s"$stubOrigin/x") shouldBe Left(Failure.Status(403))
      reset(_ => HttpResponse(StatusCodes.Found, headers = List(headers.Location("http://127.0.0.1:1/"))))
      head(s"$stubOrigin/x") shouldBe Left(Failure.Status(302))
      seenList.size shouldBe 1 // the 3xx was recorded once and never followed
      reset(objectScript("hello"))
      Await.result(new GuardedObjectFetch()(s3System).head(s"$stubOrigin/x", None, Nil, 5.seconds), 10.seconds) shouldBe Left(Failure.Blocked)
      seenList shouldBe empty
    }
  }
}
