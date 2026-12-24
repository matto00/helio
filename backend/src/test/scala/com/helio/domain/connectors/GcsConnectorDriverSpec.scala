package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.features.FeatureFlags
import com.helio.domain.model.{GcsSourceConfig, UserId}
import com.helio.services.sources.formats.ObjectFormatLimits.Caps
import com.helio.services.sources.formats.{ParquetChildProcess, ParquetTestSupport}
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.InetAddress
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.duration._
import scala.concurrent.{Await, Future, Promise}
import scala.util.Success

/** HEL-564: the GCS driver against a loopback Cloud Storage stub. The overridable seams are `storageBase` (the stub), `accessToken` (no token
 *  endpoint) and `loadKey` (no credential repository); the object reads, size checks, permit, deadline and error mapping all run for real. */
class GcsConnectorDriverSpec extends AnyWordSpec with Matchers with GcsStub {

  private val smallCaps = Caps.Default.copy(maxBytes = 1000L)

  private class TestDriver(
      token: Future[Either[String, String]] = Future.successful(Right("test-token")),
      total: FiniteDuration = 15.seconds,
      keyText: => Either[String, String] = Right(validKeyJson),
      gate: Future[Option[Boolean]] = Future.successful(Some(true)),
      caps: Caps = Caps.Default,
      permits: LargeReadGate = new LargeReadGate(),
      pool: WeightedReadPool = new WeightedReadPool(SourceReadLimits.SourceRowsPoolBytes, SourceReadLimits.SourceRowsFairnessMillis)
  ) extends GcsConnectorDriver(
        null,
        _ => gate,
        (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))),
        (_, _) => false,
        total,
        pool,
        permits,
        caps
      )(gcsSystem) {
    val keyLoads = new AtomicInteger(0)
    override protected def storageBase: String = storageBaseUrl
    // A forked test JVM's java.class.path is sbt's worker jars: the Parquet child needs the test class path (as in the HEL-578 specs).
    override protected def parquetChild: ParquetChildProcess.Settings = ParquetTestSupport.settings
    override protected def loadKey(config: GcsSourceConfig, ownerId: UserId): Future[Either[String, ServiceAccountKey]] = {
      keyLoads.incrementAndGet()
      Future.successful(keyText.flatMap(ServiceAccountKey.parse))
    }
    override protected def accessToken(key: ServiceAccountKey): Future[Either[String, String]] = token
  }

  private def fetch(d: GcsConnectorDriver, config: GcsSourceConfig, maxRows: Int = 100): Either[String, FetchOutcome] =
    Await.result(d.fetchInUnit(config, maxRows, caller.id, null), 60.seconds)

  "a CSV object" should {
    "be read by metadata then media, pinned to the generation the size check saw, with GET requests only" in {
      reset(objectScript("name,n\na,1\nb,2\n", generation = "4242"))
      val out = fetch(new TestDriver(), cfg()).toOption.get
      out.rows.size shouldBe 2
      seenList.map(_.method).toSet shouldBe Set("GET")
      seenList.size shouldBe 2
      seenList.head.query should include("fields=size,generation")
      mediaRequests.head.query should include("generation=4242")
      seenList.foreach(_.authorization shouldBe Some("Bearer test-token"))
    }

    "send a nested key's slash as %2F and its space as %20 in the raw request path" in {
      reset(objectScript("a\n1\n"))
      fetch(new TestDriver(), cfg(objectKey = "a/b c.csv")) shouldBe a[Right[_, _]]
      seenList.map(_.path).foreach(_ should endWith("/b/my-bucket/o/a%2Fb%20c.csv"))
    }

    "cut the rows to the cap and report the truncation" in {
      reset(objectScript("n\n1\n2\n3\n4\n5\n"))
      val out = fetch(new TestDriver(), cfg(), maxRows = 2).toOption.get
      out.rows.size shouldBe 2
      out.truncated shouldBe true
    }
  }

  "the other formats" should {
    "read a JSON array, NDJSON and an explicit format over the key's extension" in {
      reset(objectScript("""[{"a":1},{"a":2}]"""))
      fetch(new TestDriver(), cfg(objectKey = "x.json")).toOption.get.rows.size shouldBe 2
      reset(objectScript("{\"a\":1}\n{\"a\":2}\n{\"a\":3}\n"))
      fetch(new TestDriver(), cfg(objectKey = "x.ndjson")).toOption.get.rows.size shouldBe 3
      reset(objectScript("{\"a\":1}\n{\"a\":2}\n"))
      fetch(new TestDriver(), cfg(objectKey = "noext", format = Some("ndjson"))).toOption.get.rows.size shouldBe 2
    }

    "read a Parquet object end to end (metadata, generation-pinned media, the Parquet child), with GET requests only" in {
      val bytes = ParquetTestSupport.fixture("types_none.parquet")
      reset(s =>
        if (s.isMedia) HttpResponse(entity = HttpEntity(ContentTypes.`application/octet-stream`, bytes))
        else metadataJson(bytes.length.toString)
      )
      val out = fetch(new TestDriver(), cfg(objectKey = "data/types.parquet")).toOption.get
      out.rows.size shouldBe 3
      out.rows.head.toString should include("alice")
      seenList.map(_.method).toSet shouldBe Set("GET")
      mediaRequests.map(_.query).foreach(_ should include("generation=77"))
    }

    "refuse an unknown format before any request" in {
      reset(objectScript("x"))
      fetch(new TestDriver(), cfg(objectKey = "noext")).left.toOption.get should include("format")
      seenList shouldBe empty
    }
  }

  "size" should {
    "refuse an object whose metadata is over the cap, with no media request, as a read limit" in {
      reset(s => if (s.isMedia) mediaBytes("x") else metadataJson("1001"))
      val msg = fetch(new TestDriver(caps = smallCaps), cfg()).left.toOption.get
      SourceReadLimits.isLimitError(msg) shouldBe true
      mediaRequests shouldBe empty
    }

    "refuse a missing or non-numeric size and read nothing" in {
      for (body <- Seq("""{"generation":"1"}""", """{"size":"12abc","generation":"1"}""", """{"size":"-5","generation":"1"}""")) {
        reset(s => if (s.isMedia) mediaBytes("a\n1\n") else HttpResponse(entity = HttpEntity(ContentTypes.`application/json`, body)))
        fetch(new TestDriver(), cfg()) shouldBe a[Left[_, _]]
        mediaRequests shouldBe empty
      }
    }

    "stop a declared body longer than the cap, and a streamed one" in {
      reset(s => if (s.isMedia) mediaBytes("x" * 5000) else metadataJson("10"))
      val declared = fetch(new TestDriver(caps = smallCaps), cfg()).left.toOption.get
      SourceReadLimits.isLimitError(declared) shouldBe true
      val chunks = Source(List.fill(10)(ByteString("y" * 500)))
      reset(s => if (s.isMedia) HttpResponse(entity = HttpEntity.Chunked.fromData(ContentTypes.`application/octet-stream`, chunks)) else metadataJson("10"))
      val streamed = fetch(new TestDriver(caps = smallCaps), cfg()).left.toOption.get
      SourceReadLimits.isLimitError(streamed) shouldBe true
    }
  }

  "upstream failures" should {
    def msgFor(code: Int): String = {
      reset(_ => status(code))
      val m = fetch(new TestDriver(), cfg()).left.toOption.get
      m should not include "UPSTREAM-SECRET-BODY"
      m should not include "test-token"
      m
    }

    "name a missing object, a permission problem and any other status with a curated message" in {
      msgFor(404).toLowerCase should include("not found")
      msgFor(403).toLowerCase should include("permission")
      msgFor(401).toLowerCase should include("permission")
      msgFor(429).toLowerCase should include("cloud storage")
      msgFor(503).toLowerCase should include("cloud storage")
    }

    "refuse a redirect and never follow it" in {
      reset(_ => HttpResponse(StatusCodes.Found, headers = List(headers.Location("http://127.0.0.1:1/"))))
      fetch(new TestDriver(), cfg()) shouldBe a[Left[_, _]]
      seenList.size shouldBe 1
    }

    "map a failed token exchange to a curated key message with no request to storage" in {
      reset(objectScript("a\n1\n"))
      val m = fetch(new TestDriver(token = Future.successful(Left(GcsConnectorDriver.AuthMessage))), cfg()).left.toOption.get
      m shouldBe GcsConnectorDriver.AuthMessage
      seenList shouldBe empty
    }

    "map a parse failure to the parse layer's curated text" in {
      reset(objectScript("not json {"))
      fetch(new TestDriver(), cfg(objectKey = "x.json")).left.toOption.get should include("JSON")
    }

    "end at the deadline with the timeout message" in {
      reset(s => { if (s.isMetadata) Thread.sleep(2500); metadataJson("4") })
      val started = System.nanoTime()
      val m       = fetch(new TestDriver(total = 600.millis), cfg()).left.toOption.get
      m should include("did not finish within")
      ((System.nanoTime() - started) / 1000000L) should be < 2000L
    }
  }

  "the large-read permit and the deadline" should {
    // HEL-568 D3a (changed by a driver ruling of 2026-12-23, not the owner's): a stalled request is aborted at the deadline, so it no longer holds
    // the permit. Work that cannot be aborted still does (`ObjectStorageLatePermitSpec`). A real socket server, to observe the close.
    "abort a stalled media request at the deadline and give the permit back (D6 a, D3a)" in {
      // The retake waits long enough for a slow runner, and still ends before the 1.5 s stall does: only an aborted request frees it in time.
      val gate     = new LargeReadGate(1, 600.millis)
      val metadata = """{"size":"4","generation":"77"}"""
      val stalling = new StallingServer((r, c) =>
        if (r.requestLine.contains("alt=media")) { Thread.sleep(1500); c.send(StallingServer.head(length = 4) + "a\n1\n") }
        else c.send(StallingServer.head(length = metadata.length) + metadata))
      try {
        val driver = new TestDriver(total = 400.millis, permits = gate) {
          override protected def storageBase: String = s"http://127.0.0.1:${stalling.port}/storage/v1/"
        }
        val m = fetch(driver, cfg()).left.toOption.get
        m should include("did not finish within")
        Await.result(gate.withPermit(Long.MaxValue, 0L)(Future.successful(Right(1)))(gcsEc), 5.seconds) shouldBe Right(1)
        stalling.clientClosedWithin(5.seconds, _.requestLine.contains("alt=media")) shouldBe true
      } finally stalling.close()
    }

    "make no media request when the permit arrives after the deadline (D6 b)" in {
      val gate    = new LargeReadGate(1, 5.seconds)
      val release = Promise[Either[String, Int]]()
      val holder  = gate.withPermit(Long.MaxValue, 0L)(release.future)(gcsEc)
      reset(objectScript("a\n1\n"))
      val m = fetch(new TestDriver(total = 400.millis, permits = gate), cfg()).left.toOption.get
      m should include("did not finish within")
      release.success(Right(1))
      Await.result(holder, 5.seconds)
      Thread.sleep(700)
      mediaRequests shouldBe empty
    }

    "return the rows to the pool when a read ends" in {
      val pool = new WeightedReadPool(SourceReadLimits.SourceRowsPoolBytes, SourceReadLimits.SourceRowsFairnessMillis)
      reset(objectScript("n\n1\n2\n"))
      fetch(new TestDriver(pool = pool), cfg()) shouldBe a[Right[_, _]]
      pool.inUse shouldBe 0L
    }
  }

  "the owner gate and the key" should {
    "refuse every read while the flag is off for the owner, before any key or request" in {
      reset(objectScript("a\n1\n"))
      val d = new TestDriver(gate = Future.successful(Some(false)))
      fetch(d, cfg()).left.toOption.get shouldBe FeatureFlags.GcsSourceOffMessage
      SourceReadLimits.isLimitError(FeatureFlags.GcsSourceOffMessage) shouldBe true
      d.keyLoads.get shouldBe 0
      seenList shouldBe empty
    }

    "fail closed when the owner's tier cannot be read" in {
      reset(objectScript("a\n1\n"))
      val d = new TestDriver(gate = Future.successful(None))
      fetch(d, cfg()) shouldBe a[Left[_, _]]
      d.keyLoads.get shouldBe 0
      seenList shouldBe empty
    }

    "refuse a driver built without a gate" in {
      reset(objectScript("a\n1\n"))
      val d = new GcsConnectorDriver(null, resolveHost = (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))), isBlocked = (_, _) => false)(gcsSystem) {
        override protected def storageBase: String = storageBaseUrl
      }
      fetch(d, cfg()) shouldBe a[Left[_, _]]
      seenList shouldBe empty
    }

    "refuse a missing or malformed stored key with no request" in {
      reset(objectScript("a\n1\n"))
      fetch(new TestDriver(keyText = Left("The stored service-account key is missing; recreate the source")), cfg()) shouldBe a[Left[_, _]]
      val bad = fetch(new TestDriver(keyText = Right("NOT-A-KEY-SECRET-TEXT")), cfg()).left.toOption.get
      bad should not include "SECRET-TEXT"
      seenList shouldBe empty
    }

    "test a connection with metadata only" in {
      reset(objectScript("a\n1\n"))
      val d = new TestDriver()
      Await.result(d.testWithKey(cfg(), () => Future.successful(ServiceAccountKey.parse(validKeyJson)), caller.id), 30.seconds) shouldBe Right(())
      seenList.size shouldBe 1
      mediaRequests shouldBe empty
    }

    "infer a schema from the object" in {
      reset(objectScript("name,n\na,1\nb,2\n"))
      val s = Await.result(new TestDriver().inferSchemaFor(cfg(), caller.id), 30.seconds).toOption.get
      s.fields.map(_.name).toSet shouldBe Set("name", "n")
    }
  }
}
