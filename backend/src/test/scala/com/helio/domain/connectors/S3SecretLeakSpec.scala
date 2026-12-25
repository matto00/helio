package com.helio.domain.connectors

import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.{Level, Logger => LogbackLogger}
import ch.qos.logback.core.read.ListAppender
import com.helio.domain.model.{S3SourceConfig, UserId}
import com.helio.services.sources.formats.ObjectFormatLimits.Caps
import org.apache.pekko.http.scaladsl.model._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.slf4j.LoggerFactory

import java.net.InetAddress
import java.nio.charset.StandardCharsets
import java.time.Instant
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import scala.collection.mutable.ArrayBuffer
import scala.concurrent.duration._
import scala.concurrent.{Await, Future}
import scala.jdk.CollectionConverters._
import scala.util.Success

/** HEL-568 P4: with every logger at DEBUG (Pekko's included), across every failure case and a successful read, the secret, the signing key (hex),
 *  the signature, the `Authorization` value and the string to sign appear in no captured log line, no `Left` message and no `toString` of the key,
 *  the signer's result or the client session. The Pekko DEBUG line captured first is the positive control: the absence checks are not vacuous. */
class S3SecretLeakSpec extends AnyWordSpec with Matchers with S3Stub {

  private class Driver(
      keyText: Either[String, String] = Right(keyJson),
      total: FiniteDuration = 15.seconds,
      blocked: Boolean = false,
      base: => String = stubOrigin,
      caps: Caps = Caps.Default
  ) extends S3ConnectorDriver(
        null,
        _ => Future.successful(Some(true)),
        (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))),
        (_, _) => blocked,
        total,
        caps = caps
      )(s3System) {
    override protected def endpointBase: Option[String] = Some(base)
    override protected def loadKey(c: S3SourceConfig, o: UserId): Future[Either[String, S3AccessKey]] = Future.successful(keyText.flatMap(S3AccessKey.parse))
  }

  private def hex(b: Array[Byte]): String = b.map(x => f"${x & 0xff}%02x").mkString
  private def hmac(key: Array[Byte], data: String): Array[Byte] = {
    val m = Mac.getInstance("HmacSHA256"); m.init(new SecretKeySpec(key, "HmacSHA256")); m.doFinal(data.getBytes(StandardCharsets.UTF_8))
  }
  /** The signing key the test secret derives for a date and region: derived here with the test's own HMAC chain. */
  private def signingKeyHex(date: String, region: String): String =
    hex(hmac(hmac(hmac(hmac(("AWS4" + testSecret).getBytes(StandardCharsets.UTF_8), date), region), "s3"), "aws4_request"))

  "every secret-bearing value" should {
    "stay out of every log line at DEBUG, every Left message and every toString" in {
      val root     = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).asInstanceOf[LogbackLogger]
      val appender = new ListAppender[ILoggingEvent]()
      appender.start()
      val previous = root.getLevel
      root.setLevel(Level.DEBUG)
      root.addAppender(appender)
      val messages = ArrayBuffer.empty[String]
      try {
        val cases: Seq[(Seen => HttpResponse, Driver)] = Seq(
          (objectScript("a\n1\n"), new Driver()),
          (_ => status(404), new Driver()),
          (_ => status(403), new Driver()),
          (_ => status(400), new Driver()),
          (_ => status(500), new Driver()),
          (_ => HttpResponse(StatusCodes.Found, headers = List(headers.Location("http://127.0.0.1:1/"))), new Driver()),
          (s => if (s.method == "HEAD") objectScript("a\n1\n")(s) else status(412), new Driver()),
          (objectScript("a\n1\n"), new Driver(keyText = Right("""{"accessKeyId":"AKIAOK","secretAccessKey":"bad secret"}"""))),
          (s => { if (s.method == "HEAD") Thread.sleep(1500); objectScript("a\n")(s) }, new Driver(total = 400.millis)),
          (_ => HttpResponse(entity = HttpEntity.Empty), new Driver()), // empty or unsized
          (objectScript("a\n1\n"), new Driver(caps = Caps.Default.copy(maxBytes = 2L))), // over the size cap
          (objectScript("a\n1\n"), new Driver(blocked = true)), // the egress guard
          (objectScript("a\n1\n"), new Driver(base = "http://127.0.0.1:1")), // unreachable
          (objectScript("\"unterminated"), new Driver()) // a parse failure
        )
        var successes = 0
        for ((sc, d) <- cases) {
          reset(sc)
          Await.result(d.fetchInUnit(cfg(), 10, caller.id, null), 30.seconds).fold(messages += _, _ => successes += 1)
        }
        // every case but the first is a failure the check below reads the message of
        withClue(s"messages: $messages: ")((successes, messages.size) shouldBe ((1, cases.size - 1)))
        messages should contain allOf (S3ObjectStoreClient.EmptyOrUnsizedMessage, S3ObjectStoreClient.BlockedMessage, S3ObjectStoreClient.UnreachableMessage)

        // HEL-583: the list request and the reads behind it, succeeding and refused, under the same DEBUG capture.
        val prefixed = cfg(objectKey = "p/").copy(objectMatch = Some("prefix"))
        val listing =
          """<ListBucketResult><IsTruncated>false</IsTruncated><Contents><Key>p/k.csv</Key><Size>4</Size><ETag>&quot;etag-1&quot;</ETag></Contents></ListBucketResult>"""
        reset { s =>
          if (s.rawTarget.contains("list-type=2")) HttpResponse(entity = HttpEntity(ContentTypes.`text/xml(UTF-8)`, listing)) else objectScript("a\n1\n")(s)
        }
        Await.result(new Driver().fetchInUnit(prefixed, 10, caller.id, null), 30.seconds).map(_.rows.size) shouldBe Right(1)
        reset(_ => status(403))
        val refused = Await.result(new Driver().fetchInUnit(prefixed, 10, caller.id, null), 30.seconds)
        refused shouldBe Left(MultiObjectMessages.S3ListRefused)
        messages += MultiObjectMessages.S3ListRefused
        val client = new S3ObjectStoreClient(Some(stubOrigin), "us-east-1", new GuardedObjectFetch((_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))), (_, _) => false)(s3System), () => Future.successful(S3AccessKey.parse(keyJson)), () => 10.seconds, () => Instant.parse("2026-12-23T10:00:00Z"))
        reset(objectScript("a\n1\n"))
        val session = Await.result(client.open(ObjectLocation("my-bucket", "k.csv")), 10.seconds).toOption.get
        Await.result(session.stat(), 10.seconds)
        val key    = S3AccessKey.parse(keyJson).toOption.get
        val signed = AwsSigV4.sign("GET", "/k", "", Vector("host" -> "h", "x-amz-date" -> "20261223T100000Z"), Vector("host", "x-amz-date"), "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", "us-east-1", "s3", Instant.parse("2026-12-23T10:00:00Z"), key)
        val strings = Seq(key.toString, signed.toString, session.toString)

        val lines    = appender.list.asScala.toList
        val captured = lines.map(e => e.getLoggerName + " " + e.getFormattedMessage + Option(e.getThrowableProxy).map(_.getMessage).getOrElse(""))
        withClue("positive control: a Pekko DEBUG line must have been captured: ")(lines.exists(e => e.getLoggerName.startsWith("org.apache.pekko") && e.getLevel == Level.DEBUG) shouldBe true)

        val signatures = seenList.map(_.authorization).filter(_.nonEmpty)
        signatures should not be empty
        val scopes    = signatures.flatMap(a => """Credential=[^/]+/(\d{8})/([^/]+)/""".r.findFirstMatchIn(a).map(m => signingKeyHex(m.group(1), m.group(2))))
        val forbidden = Seq(testSecret, "Signature=", "AWS4-HMAC-SHA256") ++ scopes ++
          signatures ++ signatures.flatMap(a => """Signature=([0-9a-f]{64})""".r.findFirstMatchIn(a).map(_.group(1)))
        for (text <- captured ++ messages ++ strings; f <- forbidden) withClue(s"'$text' leaks '${f.take(12)}...': ")(text should not include f)
        // the signing key and signature of the test's own signer result are also absent from its toString
        strings.foreach { s => s should not include signed.signature; s should not include signed.stringToSign; s should not include testSecret }
      } finally {
        root.detachAppender(appender)
        root.setLevel(previous)
      }
    }
  }
}
