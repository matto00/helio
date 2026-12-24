package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.features.FeatureFlags
import com.helio.domain.model.{S3SourceConfig, UserId}
import com.helio.services.sources.formats.ObjectFormatLimits.Caps
import com.helio.services.sources.formats.{ParquetChildProcess, ParquetTestSupport}
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers.{ETag, EntityTag, RawHeader}
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.InetAddress
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.duration._
import scala.concurrent.{Await, Future}
import scala.util.Success

/** HEL-568 tasks 4.4 to 4.6 and 4.9: the S3 driver against the signature-verifying loopback stub. The seams are `endpointBase` (the stub) and
 *  `loadKey` (no credential repository); the HEAD, size check, permit, deadline, signing and error mapping all run for real. */
class S3ConnectorDriverSpec extends AnyWordSpec with Matchers with S3Stub {

  private val smallCaps = Caps.Default.copy(maxBytes = 1000L)

  private class TestDriver(
      total: FiniteDuration = 15.seconds,
      keyText: => Either[String, String] = Right(keyJson),
      gate: Future[Option[Boolean]] = Future.successful(Some(true)),
      caps: Caps = Caps.Default,
      pool: WeightedReadPool = new WeightedReadPool(SourceReadLimits.SourceRowsPoolBytes, SourceReadLimits.SourceRowsFairnessMillis)
  ) extends S3ConnectorDriver(
        null,
        _ => gate,
        (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))),
        (_, _) => false,
        total,
        pool,
        new LargeReadGate(),
        caps
      )(s3System) {
    val keyLoads = new AtomicInteger(0)
    override protected def endpointBase: Option[String] = Some(stubOrigin)
    override protected def parquetChild: ParquetChildProcess.Settings = ParquetTestSupport.settings
    override protected def loadKey(config: S3SourceConfig, ownerId: UserId): Future[Either[String, S3AccessKey]] = {
      keyLoads.incrementAndGet()
      Future.successful(keyText.flatMap(S3AccessKey.parse))
    }
  }

  private def fetch(d: S3ConnectorDriver, config: S3SourceConfig, maxRows: Int = 100): Either[String, FetchOutcome] =
    Await.result(d.fetchInUnit(config, maxRows, caller.id, null), 60.seconds)

  "a CSV object" should {
    "be read by one signed HEAD then one signed GET pinned to the ETag, and nothing else" in {
      reset(objectScript("name,n\na,1\nb,2\n"))
      val out = fetch(new TestDriver(), cfg()).toOption.get
      out.rows.size shouldBe 2
      seenList.map(_.method) shouldBe List("HEAD", "GET")
      seenList.foreach(_.verified shouldBe true)
      getRequests.head.ifMatch shouldBe Some(etag)
    }

    "cut the rows to the cap and report the truncation" in {
      reset(objectScript("n\n1\n2\n3\n4\n5\n"))
      val out = fetch(new TestDriver(), cfg(), maxRows = 2).toOption.get
      out.rows.size shouldBe 2
      out.truncated shouldBe true
    }

    "honour the endpoint override path-style: /bucket/key on the stub's host" in {
      reset(objectScript("a\n1\n"))
      fetch(new TestDriver(), cfg(bucket = "bkt", objectKey = "k/v.csv")) shouldBe a[Right[_, _]]
      seenList.map(_.rawTarget).distinct shouldBe List("/bkt/k/v.csv")
    }
  }

  "the other formats (task 4.9, every one through the shared reader, no parse-layer code changed)" should {
    "read a JSON array, NDJSON and an explicit format over the key's extension" in {
      reset(objectScript("""[{"a":1},{"a":2}]"""))
      fetch(new TestDriver(), cfg(objectKey = "x.json")).toOption.get.rows.size shouldBe 2
      reset(objectScript("{\"a\":1}\n{\"a\":2}\n{\"a\":3}\n"))
      fetch(new TestDriver(), cfg(objectKey = "x.ndjson")).toOption.get.rows.size shouldBe 3
      reset(objectScript("{\"a\":1}\n{\"a\":2}\n"))
      fetch(new TestDriver(), cfg(objectKey = "noext", format = Some("ndjson"))).toOption.get.rows.size shouldBe 2
    }

    "read a Parquet object end to end, with HEAD and GET only" in {
      val bytes = ParquetTestSupport.fixture("types_none.parquet")
      reset { s =>
        val tag = ETag(EntityTag("etag-1"))
        if (s.method == "GET" && !s.ifMatch.contains(etag)) status(412)
        else HttpResponse(headers = List(tag), entity = HttpEntity(ContentTypes.`application/octet-stream`, bytes))
      }
      val out = fetch(new TestDriver(), cfg(objectKey = "data/types.parquet")).toOption.get
      out.rows.size shouldBe 3
      seenList.map(_.method).toSet shouldBe Set("HEAD", "GET")
    }

    "refuse an unknown format before any request" in {
      reset(objectScript("x"))
      fetch(new TestDriver(), cfg(objectKey = "noext")).left.toOption.get should include("format")
      seenList shouldBe empty
    }
  }

  "size (task 4.5)" should {
    "refuse an object whose HEAD size is over the cap, with no GET, as a read limit" in {
      reset(objectScript("x" * 1001))
      val msg = fetch(new TestDriver(caps = smallCaps), cfg()).left.toOption.get
      SourceReadLimits.isLimitError(msg) shouldBe true
      getRequests shouldBe empty
    }

    "refuse a HEAD with no Content-Length, a zero one and a non-numeric one, with no GET and the fixed text" in {
      val tag = ETag(EntityTag("etag-1"))
      val variants = Seq(
        HttpResponse(headers = List(tag), entity = HttpEntity.Empty),
        HttpResponse(headers = List(tag), entity = HttpEntity(ContentTypes.`application/octet-stream`, Array.empty[Byte])),
        HttpResponse(headers = List(tag, RawHeader("Content-Length", "12abc")), entity = HttpEntity.Empty)
      )
      for (v <- variants) {
        reset(_ => v)
        fetch(new TestDriver(), cfg()) shouldBe Left(S3ObjectStoreClient.EmptyOrUnsizedMessage)
        getRequests shouldBe empty
      }
    }

    "stop a body longer than its HEAD said, streamed or declared, as a read limit" in {
      val tag = ETag(EntityTag("etag-1"))
      def script(getEntity: ResponseEntity): Seen => HttpResponse = s =>
        if (s.method == "HEAD") HttpResponse(headers = List(tag), entity = HttpEntity(ContentTypes.`application/octet-stream`, ("x" * 10).getBytes))
        else HttpResponse(headers = List(tag), entity = getEntity)
      reset(script(HttpEntity(ContentTypes.`application/octet-stream`, ("x" * 5000).getBytes)))
      SourceReadLimits.isLimitError(fetch(new TestDriver(caps = smallCaps), cfg()).left.toOption.get) shouldBe true
      reset(script(HttpEntity.Chunked.fromData(ContentTypes.`application/octet-stream`, Source(List.fill(10)(ByteString("y" * 500))))))
      SourceReadLimits.isLimitError(fetch(new TestDriver(caps = smallCaps), cfg()).left.toOption.get) shouldBe true
    }

    "refuse a 412 on the GET (the object changed) with the curated text" in {
      reset(s => if (s.method == "HEAD") objectScript("a\n1\n")(s) else status(412))
      fetch(new TestDriver(), cfg()) shouldBe Left(S3ObjectStoreClient.ChangedMessage)
    }
  }

  "upstream failures (task 4.6)" should {
    def msgFor(code: Int): String = {
      reset(_ => status(code))
      val m = fetch(new TestDriver(), cfg()).left.toOption.get
      m should not include "UPSTREAM-SECRET-BODY"
      m should not include testSecret
      m should not include "Signature="
      m
    }

    "name each status with its fixed curated message" in {
      msgFor(404) shouldBe "The object was not found: check the bucket name and the object path"
      msgFor(403) shouldBe S3ObjectStoreClient.ForbiddenMessage
      msgFor(401) shouldBe S3ObjectStoreClient.ForbiddenMessage
      S3ObjectStoreClient.ForbiddenMessage.toLowerCase should include("permission")
      msgFor(400) shouldBe "S3 refused the request: check the region and bucket"
      msgFor(429) shouldBe "S3 returned an error (HTTP 429)"
      msgFor(503) shouldBe "S3 returned an error (HTTP 503)"
    }

    "refuse a redirect with the region hint and never follow it" in {
      reset(_ => HttpResponse(StatusCodes.MovedPermanently, headers = List(headers.Location("http://127.0.0.1:1/"))))
      fetch(new TestDriver(), cfg()) shouldBe Left("S3 answered with a redirect: check the bucket's region")
      seenList.size shouldBe 1
    }

    "refuse a blocked endpoint (the egress guard) without a request" in {
      reset(objectScript("a\n1\n"))
      val d = new S3ConnectorDriver(null, _ => Future.successful(Some(true)))(s3System) {
        override protected def endpointBase: Option[String] = Some(stubOrigin)
        override protected def loadKey(c: S3SourceConfig, o: UserId): Future[Either[String, S3AccessKey]] = Future.successful(S3AccessKey.parse(keyJson))
      }
      fetch(d, cfg()) shouldBe Left(S3ObjectStoreClient.BlockedMessage)
      seenList shouldBe empty
    }

    "map a parse failure to the parse layer's curated text" in {
      reset(objectScript("not json {"))
      fetch(new TestDriver(), cfg(objectKey = "x.json")).left.toOption.get should include("JSON")
    }

    "refuse a key with a dot segment at validation, with no request" in {
      reset(objectScript("a\n1\n"))
      for (k <- Seq("a/../b.csv", "./b.csv", "a/./b.csv", "..", "a/..")) {
        fetch(new TestDriver(), cfg(objectKey = k)) shouldBe a[Left[_, _]]
      }
      seenList shouldBe empty
    }

    "end at the deadline with the timeout message, well inside the 20 s request timeout" in {
      reset(s => { if (s.method == "HEAD") Thread.sleep(2500); objectScript("a\n")(s) })
      val started = System.nanoTime()
      val m       = fetch(new TestDriver(total = 600.millis), cfg()).left.toOption.get
      m should include("did not finish within")
      ((System.nanoTime() - started) / 1000000L) should be < 2000L
      S3ConnectorDriver.TotalTimeout should be < 20.seconds
    }
  }

  "the owner gate and the key" should {
    "refuse every read while the flag is off for the owner, before any key or request" in {
      reset(objectScript("a\n1\n"))
      val d = new TestDriver(gate = Future.successful(Some(false)))
      fetch(d, cfg()).left.toOption.get shouldBe FeatureFlags.S3SourceOffMessage
      SourceReadLimits.isLimitError(FeatureFlags.S3SourceOffMessage) shouldBe true
      d.keyLoads.get shouldBe 0
      seenList shouldBe empty
    }

    "fail closed when the owner's tier cannot be read, and for a driver built without a gate" in {
      reset(objectScript("a\n1\n"))
      val d = new TestDriver(gate = Future.successful(None))
      fetch(d, cfg()) shouldBe a[Left[_, _]]
      d.keyLoads.get shouldBe 0
      val ungated = new S3ConnectorDriver(null, resolveHost = (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))), isBlocked = (_, _) => false)(s3System) {
        override protected def endpointBase: Option[String] = Some(stubOrigin)
      }
      fetch(ungated, cfg()) shouldBe a[Left[_, _]]
      seenList shouldBe empty
    }

    "refuse a missing or malformed stored key with no request and no echo" in {
      reset(objectScript("a\n1\n"))
      fetch(new TestDriver(keyText = Left("The stored S3 access key is missing; recreate the source")), cfg()) shouldBe a[Left[_, _]]
      val bad = fetch(new TestDriver(keyText = Right("""{"accessKeyId":"AKIAOK","secretAccessKey":"has space SECRET-TEXT"}""")), cfg()).left.toOption.get
      bad should not include "SECRET-TEXT"
      seenList shouldBe empty
    }

    "test a connection with the HEAD only" in {
      reset(objectScript("a\n1\n"))
      Await.result(new TestDriver().testWithKey(cfg(), () => Future.successful(S3AccessKey.parse(keyJson)), caller.id), 30.seconds) shouldBe Right(())
      seenList.map(_.method) shouldBe List("HEAD")
    }

    "infer a schema from the object" in {
      reset(objectScript("name,n\na,1\nb,2\n"))
      val s = Await.result(new TestDriver().inferSchemaFor(cfg(), caller.id), 30.seconds).toOption.get
      s.fields.map(_.name).toSet shouldBe Set("name", "n")
    }
  }

  "config validation" should {
    "accept the documented shapes and refuse the rest, quoting none of the input" in {
      S3ConnectorDriver.validBucket("my-bucket") shouldBe true
      S3ConnectorDriver.validBucket("a.b-c.9") shouldBe true
      for (b <- Seq("ab", "UPPER", "-lead", "trail-", "a..b", "192.168.0.1", "a_b_c", "x" * 64)) withClue(b)(S3ConnectorDriver.validBucket(b) shouldBe false)
      S3ConnectorDriver.validRegion("us-east-1") shouldBe true
      S3ConnectorDriver.validRegion("auto") shouldBe true
      for (r <- Seq("", "US-EAST", "a" * 33, "us east")) S3ConnectorDriver.validRegion(r) shouldBe false
      S3ConnectorDriver.validateConfig(cfg(bucket = "BAD-SECRET")).left.toOption.get should not include "SECRET"
      S3ConnectorDriver.validateConfig(cfg(objectKey = "")) shouldBe a[Left[_, _]]
      S3ConnectorDriver.validateConfig(cfg(objectKey = "k" * 1100)) shouldBe a[Left[_, _]]
      S3ConnectorDriver.validateConfig(cfg()) shouldBe Right(())
    }
  }
}
