package com.helio.domain.connectors

import com.helio.domain.model.{AuthenticatedUser, ConnectorCredentialId, S3SourceConfig, UserId}
import com.typesafe.config.ConfigFactory
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers.{ETag, EntityTag, `Raw-Request-URI`}
import org.scalatest.{BeforeAndAfterAll, Suite}
import spray.json._

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.ConcurrentLinkedQueue
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.jdk.CollectionConverters._

/** HEL-568: a loopback S3 stub (nothing here reaches a real AWS or S3-compatible endpoint). It records every request (method, the request target
 *  exactly as it arrived in the `Raw-Request-URI` header, the received `Host`, the `Authorization`, `If-Match`) and VERIFIES the signature: it
 *  recomputes AWS Signature Version 4 from the raw request target and the received Host with its own HMAC chain (independent of the code under
 *  test) and the known test secret, and answers `403` when the signature does not match. `Seen.verified` records the outcome.
 *
 *  AWS's documented example key id and secret are used (they are public documentation values, not credentials). */
trait S3Stub extends BeforeAndAfterAll { this: Suite =>

  protected val testKeyId: String  = "AKIAIOSFODNN7EXAMPLE"
  protected val testSecret: String = "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY"

  protected implicit val s3System: ActorSystem[Nothing] = ActorSystem[Nothing](
    Behaviors.empty[Nothing],
    "s3-stub",
    ConfigFactory
      .parseString(
        """pekko.http.server.raw-request-uri-header = on
          |pekko.loglevel = DEBUG
          |pekko.loggers = ["org.apache.pekko.event.slf4j.Slf4jLogger"]
          |pekko.logging-filter = "org.apache.pekko.event.slf4j.Slf4jLoggingFilter"""".stripMargin
      )
      .withFallback(ConfigFactory.load())
  )
  protected implicit val s3Ec: ExecutionContext = s3System.executionContext

  /** The stub SERVER runs in its own, silent system: its parser warns about the signed `Authorization` header it receives (the `/` of the credential
   *  scope), and that is the stub's log line, not the client's. The client's system above logs at DEBUG, so a leak spec reads only the client's lines. */
  private val s3ServerSystem: ActorSystem[Nothing] = ActorSystem[Nothing](
    Behaviors.empty[Nothing],
    "s3-stub-server",
    ConfigFactory.parseString("pekko.http.server.raw-request-uri-header = on\npekko.loglevel = OFF").withFallback(ConfigFactory.load())
  )

  /** One request the stub saw. `rawTarget` is the request target as the client wrote it (path and query, not decoded). */
  case class Seen(
      method: String,
      rawTarget: String,
      host: String,
      authorization: String,
      ifMatch: Option[String],
      credentialId: String,
      verified: Boolean
  )

  protected val seen = new ConcurrentLinkedQueue[Seen]()
  @volatile protected var script: Seen => HttpResponse = _ => HttpResponse(StatusCodes.NotFound)
  /** Off only for a spec of the raw HEAD fetch, which sends no signature; every other spec runs with the verifier on. */
  @volatile protected var enforceSignature: Boolean = true
  private var binding: Http.ServerBinding              = _
  protected var s3Port: Int                            = _

  protected def seenList: List[Seen]       = seen.asScala.toList
  protected def getRequests: List[Seen]    = seenList.filter(_.method == "GET")
  protected def headRequests: List[Seen]   = seenList.filter(_.method == "HEAD")
  protected def stubOrigin: String         = s"http://127.0.0.1:$s3Port"

  protected val etag: String = "\"etag-1\""

  protected def reset(f: Seen => HttpResponse): Unit = { seen.clear(); script = f }

  protected def status(code: Int, body: String = "<Error><Message>UPSTREAM-SECRET-BODY</Message></Error>"): HttpResponse =
    HttpResponse(StatusCodes.custom(code, "x"), entity = HttpEntity(ContentTypes.`text/xml(UTF-8)`, body))

  /** HEAD answers the object's size (its byte length) and `etag`; GET answers the bytes only for `If-Match: etag`, else 412. */
  protected def objectScript(body: String, objectEtag: String = etag): Seen => HttpResponse = s => {
    val bytes = body.getBytes(StandardCharsets.UTF_8)
    val tag   = ETag(EntityTag(objectEtag.stripPrefix("\"").stripSuffix("\"")))
    if (s.method == "HEAD") HttpResponse(headers = List(tag), entity = HttpEntity(ContentTypes.`application/octet-stream`, bytes))
    else if (s.ifMatch.contains(objectEtag)) HttpResponse(headers = List(tag), entity = HttpEntity(ContentTypes.`application/octet-stream`, bytes))
    else status(412)
  }

  private def sha256Hex(b: Array[Byte]): String = MessageDigest.getInstance("SHA-256").digest(b).map(x => f"${x & 0xff}%02x").mkString
  private def hmac(key: Array[Byte], data: String): Array[Byte] = {
    val m = Mac.getInstance("HmacSHA256"); m.init(new SecretKeySpec(key, "HmacSHA256")); m.doFinal(data.getBytes(StandardCharsets.UTF_8))
  }

  /** The signature check: canonical request from the RECEIVED raw target and Host, for the signed-header list the client declared. */
  private def verify(req: HttpRequest, rawTarget: String): (Boolean, String, String) = {
    val auth = req.headers.find(_.is("authorization")).map(_.value).getOrElse("")
    val m = """AWS4-HMAC-SHA256 Credential=([^/]+)/(\d{8})/([^/]+)/s3/aws4_request, SignedHeaders=([^,]+), Signature=([0-9a-f]{64})""".r
    auth match {
      case m(id, date, region, signed, signature) =>
        def header(n: String): String = req.headers.find(_.is(n)).map(_.value).getOrElse("")
        val canonicalHeaders = signed.split(";").map(n => s"$n:${header(n)}\n").mkString
        val path             = rawTarget.takeWhile(_ != '?')
        val query            = if (rawTarget.contains('?')) rawTarget.dropWhile(_ != '?').drop(1) else ""
        val canonical        = s"${req.method.value}\n$path\n$query\n$canonicalHeaders\n$signed\n${header("x-amz-content-sha256")}"
        val amzDate          = header("x-amz-date")
        val scope            = s"$date/$region/s3/aws4_request"
        val toSign           = s"AWS4-HMAC-SHA256\n$amzDate\n$scope\n${sha256Hex(canonical.getBytes(StandardCharsets.UTF_8))}"
        val kDate            = hmac(("AWS4" + testSecret).getBytes(StandardCharsets.UTF_8), date)
        val key              = hmac(hmac(hmac(kDate, region), "s3"), "aws4_request")
        val expected         = hmac(key, toSign).map(x => f"${x & 0xff}%02x").mkString
        (expected == signature && amzDate.startsWith(date), id, auth)
      case _ => (false, "", auth)
    }
  }

  override def beforeAll(): Unit = {
    super.beforeAll()
    val handler: HttpRequest => Future[HttpResponse] = req =>
      req.entity.toStrict(5.seconds).map { _ =>
        val raw = req.header[`Raw-Request-URI`].map(_.uri).getOrElse(req.uri.toRelative.toString)
        val (ok, id, auth) = verify(req, raw)
        val host = req.headers.find(_.is("host")).map(_.value).getOrElse("")
        val s = Seen(req.method.value, raw, host, auth, req.headers.find(_.is("if-match")).map(_.value), id, ok)
        seen.add(s)
        if (!ok && enforceSignature) status(403, "<Error><Code>SignatureDoesNotMatch</Code></Error>") else script(s)
      }
    binding = Await.result(Http(s3ServerSystem.classicSystem).newServerAt("127.0.0.1", 0).bind(handler), 10.seconds)
    s3Port = binding.localAddress.getPort
  }

  override def afterAll(): Unit = {
    Await.result(binding.unbind(), 10.seconds)
    s3System.terminate()
    s3ServerSystem.terminate()
    super.afterAll()
  }

  protected val caller: AuthenticatedUser = AuthenticatedUser(UserId("00000000-0000-0000-0000-000000000009"))

  protected def cfg(
      bucket: String = "my-bucket",
      objectKey: String = "data/a b.csv",
      region: String = "us-east-1",
      format: Option[String] = None,
      rowCap: Option[Int] = None
  ): S3SourceConfig = S3SourceConfig(bucket, objectKey, region, None, format, rowCap, ConnectorCredentialId("cred-1"))

  /** The stored credential JSON of the test key. */
  protected val keyJson: String =
    JsObject("accessKeyId" -> JsString(testKeyId), "secretAccessKey" -> JsString(testSecret)).compactPrint
}
