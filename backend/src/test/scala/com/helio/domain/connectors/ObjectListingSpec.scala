package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.features.FeatureFlags
import com.helio.domain.model.{GcsSourceConfig, S3SourceConfig, UserId}
import org.apache.pekko.http.scaladsl.model._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.InetAddress
import java.nio.charset.StandardCharsets
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.util.Success

/** HEL-583 task 7.2: what a listing is allowed to say. */
class ObjectListingParseSpec extends AnyWordSpec with Matchers {

  import FakeBucket.{csv, limits, ok, read, ref}

  private implicit val ec: ExecutionContext = ExecutionContext.global

  private def bytes(s: String): Array[Byte] = s.getBytes(StandardCharsets.UTF_8)

  private def s3(body: String, truncated: String = "false"): Either[ObjectFailure, ObjectPage] =
    S3ListingXml.parse(bytes(s"""<?xml version="1.0"?><ListBucketResult><IsTruncated>$truncated</IsTruncated>$body</ListBucketResult>"""))

  private def entry(key: String = "a", size: String = "1", etag: String = "&quot;e&quot;"): String =
    s"<Contents><Key>$key</Key><Size>$size</Size><ETag>$etag</ETag></Contents>"

  "an S3 listing" should {
    "give each entry's key, size and ETag, the ETag's quotes included, and an ignored sibling element" in {
      s3(entry("a b&amp;c") + "<CommonPrefixes><Prefix>x/</Prefix></CommonPrefixes>") shouldBe
        Right(ObjectPage(Vector(ObjectRef("a b&c", 1L, "\"e\"", 1L)), None))
    }

    "give the continuation token of a truncated page, and refuse a truncated page without one" in {
      s3(entry() + "<NextContinuationToken>t+/=</NextContinuationToken>", "true").map(_.nextToken) shouldBe Right(Some("t+/="))
      s3(entry(), "true") shouldBe Left(ObjectFailure.BadListing)
    }

    "refuse a DTD, an external entity, another root, a missing or odd IsTruncated, and text that is not XML" in {
      val dtd = """<?xml version="1.0"?><!DOCTYPE l [<!ENTITY x SYSTEM "file:///etc/hostname">]><ListBucketResult><IsTruncated>false</IsTruncated>""" +
        "<Contents><Key>&x;</Key><Size>1</Size><ETag>e</ETag></Contents></ListBucketResult>"
      val refused = Seq(
        dtd,
        """<!DOCTYPE l><ListBucketResult><IsTruncated>false</IsTruncated></ListBucketResult>""",
        "<Error><Code>x</Code></Error>",
        "<ListBucketResult></ListBucketResult>",
        "<ListBucketResult><IsTruncated>maybe</IsTruncated></ListBucketResult>",
        "not xml",
        "<ListBucketResult><IsTruncated>false</IsTruncated>"
      )
      refused.foreach(body => withClue(body)(S3ListingXml.parse(bytes(body)) shouldBe Left(ObjectFailure.BadListing)))
    }

    "refuse a key XML cannot carry" in {
      s3(entry("a&#1;b")) shouldBe Left(ObjectFailure.BadListing)
      s3(entry("a\u0001b")) shouldBe Left(ObjectFailure.BadListing)
    }

    "refuse a missing or malformed size, a missing ETag, an empty key and a repeated field" in {
      val bad = Seq(
        entry(size = "-1"), entry(size = "1e3"), entry(size = ""), entry(size = "9999999999999999999"), entry(etag = ""), entry(etag = "a b"), entry(key = ""),
        "<Contents><Key>a</Key><ETag>e</ETag></Contents>", "<Contents><Key>a</Key><Size>1</Size></Contents>",
        "<Contents><Key>a</Key><Key>b</Key><Size>1</Size><ETag>e</ETag></Contents>"
      )
      bad.foreach(body => withClue(body)(s3(body) shouldBe Left(ObjectFailure.BadListing)))
    }

    "refuse more than 1,000 entries" in {
      s3(entry() * 1000).map(_.refs.size) shouldBe Right(1000)
      s3(entry() * 1001) shouldBe Left(ObjectFailure.BadListing)
    }
  }

  "a Cloud Storage listing" should {
    def gcs(json: String) = GcsBucketSession.parsePage(bytes(json))
    val item = """{"name":"a","size":"3","generation":"7"}"""

    "give each item, and no items for an empty page" in {
      gcs(s"""{"items":[$item],"nextPageToken":"t"}""") shouldBe Right(ObjectPage(Vector(ObjectRef("a", 3L, "7", 3L)), Some("t")))
      gcs("{}") shouldBe Right(ObjectPage(Vector.empty, None))
    }

    "bound an object's content by its size, except one with a content encoding" in {
      gcs("""{"items":[{"name":"a","size":"3","generation":"7","contentEncoding":"gzip"}]}""").map(_.refs.head.readBound) shouldBe Right(ObjectRef.UnknownBound)
    }

    "refuse anything else" in {
      val refused = Seq(
        "[]", "x", """{"items":{}}""", """{"items":[1]}""", """{"items":[{"name":"a","size":3,"generation":"7"}]}""",
        """{"items":[{"name":"a","size":"x","generation":"7"}]}""", """{"items":[{"name":"a","size":"3"}]}""",
        """{"items":[],"nextPageToken":5}""", """{"items":[],"nextPageToken":""}""", s"""{"items":[${Seq.fill(1001)(item).mkString(",")}]}"""
      )
      refused.foreach(body => withClue(body.take(60))(gcs(body) shouldBe Left(ObjectFailure.BadListing)))
    }
  }

  "the order and token rules" should {
    def run(pages: Vector[ObjectPage]) = read(new FakeBucket(pages, _ => ok(csv("1"))), limits()).map(_.rows.size)

    "compare keys as UTF-8 bytes (a supplementary character sorts after U+FFFD, unlike in UTF-16)" in {
      run(Vector(ObjectPage(Vector(ref("\ufffd", 1L), ref("\ud83d\ude00", 1L)), None))) shouldBe Right(2)
      run(Vector(ObjectPage(Vector(ref("\ud83d\ude00", 1L), ref("\ufffd", 1L)), None))) shouldBe Left(MultiObjectMessages.Unordered)
    }

    "refuse keys out of order or repeated, across pages too" in {
      run(Vector(ObjectPage(Vector(ref("b", 1L), ref("a", 1L)), None))) shouldBe Left(MultiObjectMessages.Unordered)
      run(Vector(ObjectPage(Vector(ref("b", 1L)), Some("1")), ObjectPage(Vector(ref("a", 1L)), None))) shouldBe Left(MultiObjectMessages.Unordered)
      run(Vector(ObjectPage(Vector(ref("a", 1L)), Some("1")), ObjectPage(Vector(ref("a", 1L)), None))) shouldBe Left(MultiObjectMessages.Unordered)
    }

    "refuse a repeated page token" in {
      run(Vector(ObjectPage(Vector(ref("a", 1L)), Some("1")), ObjectPage(Vector(ref("b", 1L)), Some("1")))) shouldBe Left(MultiObjectMessages.BadListing)
    }
  }

  "the new errors" should {
    "all be read limits, with and without an object position, and quote nothing" in {
      val texts = Seq(
        MultiObjectMessages.GcsListRefused, MultiObjectMessages.S3ListRefused, MultiObjectMessages.BucketNotFound, MultiObjectMessages.ReadRefused,
        MultiObjectMessages.Changed, MultiObjectMessages.NoMatch, MultiObjectMessages.NoMatchWithinList, MultiObjectMessages.Unordered,
        MultiObjectMessages.BadListing, MultiObjectMessages.at(3, MultiObjectMessages.UnknownFormat),
        MultiObjectMessages.at(3, MultiObjectMessages.UnreadableName), MultiObjectMessages.typeClash(3, 2),
        MultiObjectMessages.cells(10L), MultiObjectMessages.budget(1024L * 1024L), "Amazon S3 read did not finish within 15 s" + MultiObjectMessages.TimeoutAdvice,
        // HEL-587: the newest-mode texts, and an object's own error under the newest label.
        MultiObjectMessages.NewestNotCertain, MultiObjectMessages.NoWriteTime, MultiObjectMessages.newestObject(MultiObjectMessages.UnknownFormat),
        MultiObjectMessages.newestCells(10L), MultiObjectMessages.newestBudget(1024L * 1024L),
        "Amazon S3 read did not finish within 15 s" + MultiObjectMessages.NewestTimeoutAdvice
      )
      texts.foreach(t => withClue(t)(SourceReadLimits.isLimitError(t) shouldBe true))
      SourceReadLimits.forSource("src", MultiObjectMessages.typeClash(3, 2)) should startWith("""Source "src": Object 3 (in name order): column 2""")
      SourceReadLimits.isLimitError("Object 3 (in name order): The CSV object could not be read") shouldBe false
    }
  }
}

/** HEL-583 tasks 7.2 and 7.6: the list request on the wire, behind the flag and the egress guard, for both vendors. */
trait ListRequestBehaviours extends Matchers { this: AnyWordSpec with MultiObjectHarness =>

  protected def offMessage: String
  protected def flagOff(): Unit
  protected def flagOn(): Unit
  protected def blockedRead(key: String): Either[String, FetchOutcome]
  protected def blockedMessage: String

  private val prefix = "dir a/+=&%~é/"

  "a list request" should {
    "carry a prefix with a space, '+', '/', '=', '&', '%' and non-ASCII characters exactly" in {
      serve(Seq(FakeObject(prefix + "x y+1.csv", "a\n1\n"), FakeObject("dir a/other.csv", "a\n2\n")), 1000, _ => None, None)
      fetch(prefix, Some("prefix")).map(_.rows.size) shouldBe Right(1)
    }

    "refuse a listing page over 4 MiB" in {
      val long = (1 to 5).map(i => FakeObject(s"p/$i" + "k" * (1024 * 1024), "a\n1\n"))
      serve(long, 1000, _ => None, None)
      fetch("p/", Some("prefix")) shouldBe Left(MultiObjectMessages.BadListing)
    }

    "not be made while the vendor's flag is off for the owner" in {
      serve(Seq(FakeObject("p/a.csv", "a\n1\n")), 1000, _ => None, None)
      flagOff()
      try {
        fetch("p/", Some("prefix")) shouldBe Left(offMessage)
        requestCount shouldBe 0
      } finally flagOn()
    }

    "not leave the server when the egress guard refuses the host" in {
      serve(Seq(FakeObject("p/a.csv", "a\n1\n")), 1000, _ => None, None)
      blockedRead("p/") shouldBe Left(blockedMessage)
      requestCount shouldBe 0
    }

    "map a missing bucket, and another status to the vendor's own text" in {
      serve(Seq.empty, 1000, _ => None, Some(404))
      fetch("p/", Some("prefix")) shouldBe Left(MultiObjectMessages.BucketNotFound)
      serve(Seq.empty, 1000, _ => None, Some(503))
      val err = fetch("p/", Some("prefix")).left.toOption.get
      err should include("HTTP 503")
      err should not include "UPSTREAM"
    }

    "not be made at all for an invalid objectMatch" in {
      serve(Seq(FakeObject("p/a.csv", "a\n1\n")), 1000, _ => None, None)
      fetch("p/a.csv", Some("Prefix")) shouldBe Left(ObjectMatch.InvalidMessage)
      requestCount shouldBe 0
    }
  }
}

class GcsListRequestSpec extends AnyWordSpec with GcsMultiObjectHarness with ListRequestBehaviours {
  private var on: Boolean = true
  override protected def ownerGateAnswer: Option[Boolean] = Some(on)
  protected def flagOff(): Unit          = on = false
  protected def flagOn(): Unit           = on = true
  protected def offMessage: String       = FeatureFlags.GcsSourceOffMessage
  protected def blockedMessage: String   = GcsObjectStoreClient.BlockedMessage
  protected def blockedRead(key: String): Either[String, FetchOutcome] = {
    val blocked = new GcsConnectorDriver(null, _ => Future.successful(Some(true)), (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))), (_, _) => true)(gcsSystem) {
      override protected def storageBase: String = storageBaseUrl
      override protected def loadKey(c: GcsSourceConfig, o: UserId): Future[Either[String, ServiceAccountKey]] =
        Future.successful(ServiceAccountKey.parse(validKeyJson))
      override protected def accessToken(key: ServiceAccountKey): Future[Either[String, String]] = Future.successful(Right("t"))
    }
    Await.result(blocked.fetchInUnit(gcsConfig(key, Some("prefix")), 10, caller.id, null), 30.seconds)
  }
}

class S3ListRequestSpec extends AnyWordSpec with S3MultiObjectHarness with ListRequestBehaviours {
  private var on: Boolean = true
  override protected def ownerGateAnswer: Option[Boolean] = Some(on)
  protected def flagOff(): Unit          = on = false
  protected def flagOn(): Unit           = on = true
  protected def offMessage: String       = FeatureFlags.S3SourceOffMessage
  protected def blockedMessage: String   = S3ObjectStoreClient.BlockedMessage
  protected def blockedRead(key: String): Either[String, FetchOutcome] = {
    val blocked = new S3ConnectorDriver(null, _ => Future.successful(Some(true)), (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))), (_, _) => true)(s3System) {
      override protected def endpointBase: Option[String] = Some(stubOrigin)
      override protected def loadKey(c: S3SourceConfig, o: UserId): Future[Either[String, S3AccessKey]] =
        Future.successful(S3AccessKey.parse(keyJson))
    }
    Await.result(blocked.fetchInUnit(s3Config(key, Some("prefix")), 10, caller.id, null), 30.seconds)
  }

  "every S3 list and read request" should {
    "be signed as sent, its query in canonical form" in {
      serve(Seq(FakeObject("a b+/c=&é.csv", "a\n1\n")), 1, _ => None, None)
      fetch("a b+/c=&", Some("prefix")).map(_.rows.size) shouldBe Right(1)
      seenList.forall(_.verified) shouldBe true
      seenList.head.rawTarget shouldBe "/my-bucket?list-type=2&max-keys=1000&prefix=a%20b%2B%2Fc%3D%26"
    }

    "page with the continuation token in the signed query" in {
      serve((1 to 3).map(i => FakeObject(s"p/$i.csv", "a\n1\n")), 2, _ => None, None)
      fetch("p/", Some("prefix")).map(_.rows.size) shouldBe Right(3)
      seenList.forall(_.verified) shouldBe true
      seenList.map(_.rawTarget).filter(_.contains("continuation-token=t2")) should have size 1
    }
  }
}
