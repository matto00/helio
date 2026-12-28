package com.helio.domain.connectors

import com.helio.api.protocols.sources.{GcsConfigCodec, S3ConfigCodec}
import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.{GcsSourceConfig, InferredSchema, S3SourceConfig, UserId}
import com.helio.services.sources.formats.{ParquetChildProcess, ParquetTestSupport}
import com.helio.services.sources.formats.ObjectFormatLimits.Caps
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers.{ETag, EntityTag}
import org.scalatest.Suite
import spray.json._

import java.net.{InetAddress, URLDecoder}
import java.nio.charset.StandardCharsets
import java.util.Arrays
import scala.concurrent.duration._
import scala.concurrent.{Await, Future}
import scala.util.Success

/** One object of a fake bucket. `version` is the generation (GCS) or the unquoted ETag (S3) the listing reports; `extra` are more list fields
 *  (GCS `contentEncoding`, `updated`). `written` is the write time the listing reports (GCS `timeCreated`, S3 `LastModified`), `None` = no such
 *  field; the S3 listing puts it into the XML unescaped, so a test can also send the element twice. `binary` replaces `body` for a format
 *  that is not text. */
final case class FakeObject(
    key: String,
    body: String,
    version: String = "",
    extra: Map[String, String] = Map.empty,
    written: Option[String] = Some(FakeObject.DefaultWritten),
    binary: Option[Array[Byte]] = None
) {
  def bytes: Array[Byte] = binary.getOrElse(body.getBytes(StandardCharsets.UTF_8))
}

object FakeObject {
  val DefaultWritten: String = "2026-01-01T00:00:00.000Z"
}

/** HEL-583: what a prefix or glob source needs from a fake bucket, the same for both vendors. Nothing here reaches a real storage endpoint. */
trait MultiObjectHarness {

  /** Serves `objects` (listed in ascending key order, `pageSize` names a page). `content` may override the answer to one object's content request. */
  def serve(objects: Seq[FakeObject], pageSize: Int = 1000, content: FakeObject => Option[HttpResponse] = _ => None, listStatus: Option[Int] = None): Unit

  def fetch(key: String, objectMatch: Option[String], maxRows: Int = 1000, format: Option[String] = None, refreshMode: Option[String] = None): Either[String, FetchOutcome]
  def infer(key: String, objectMatch: Option[String], rowCap: Option[Int] = None, refreshMode: Option[String] = None): Either[String, InferredSchema]
  def test(key: String, objectMatch: Option[String], refreshMode: Option[String] = None): Either[String, Unit]
  def preview(key: String, objectMatch: Option[String], refreshMode: Option[String] = None): Either[String, FetchOutcome]

  /** The keys of the metadata requests (GCS metadata GET, S3 HEAD). */
  def statKeys: List[String]

  def listRequestCount: Int
  /** The keys of the content (media) requests, in the order they arrived. */
  def contentKeys: List[String]
  def requestCount: Int
}

object MultiObjectHarness {

  def sorted(objects: Seq[FakeObject]): Vector[FakeObject] =
    objects.toVector.sortWith((a, b) => Arrays.compareUnsigned(a.key.getBytes(StandardCharsets.UTF_8), b.key.getBytes(StandardCharsets.UTF_8)) < 0)
      .zipWithIndex.map { case (o, i) => if (o.version.isEmpty) o.copy(version = (1000 + i).toString) else o }

  def decode(s: String): String = URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")

  def queryParams(raw: String): Map[String, String] =
    raw.split('&').filter(_.nonEmpty).map { p =>
      val i = p.indexOf('=')
      if (i < 0) decode(p) -> "" else decode(p.substring(0, i)) -> decode(p.substring(i + 1))
    }.toMap

  /** The page of `objects` under `prefix` that starts at `token` (an index), and the next token. */
  def page(objects: Vector[FakeObject], prefix: String, token: Option[String], pageSize: Int): (Vector[FakeObject], Option[String]) = {
    val under = objects.filter(_.key.startsWith(prefix))
    val from  = token.map(_.stripPrefix("t").toInt).getOrElse(0)
    val to    = from + pageSize
    (under.slice(from, to), if (to < under.size) Some(s"t$to") else None)
  }

  def config(
      vendor: Map[String, JsValue],
      key: String,
      objectMatch: Option[String],
      format: Option[String],
      rowCap: Option[Int],
      refreshMode: Option[String] = None
  ): String =
    JsObject(vendor ++ Map("bucket" -> JsString("my-bucket"), "objectKey" -> JsString(key), "credentialId" -> JsString("cred-1")) ++
      objectMatch.map("objectMatch" -> JsString(_)) ++ format.map("format" -> JsString(_)) ++ rowCap.map("rowCap" -> JsNumber(_)) ++
      refreshMode.map("refreshMode" -> JsString(_))).compactPrint
}

trait GcsMultiObjectHarness extends MultiObjectHarness with GcsStub { this: Suite =>

  protected def driverCaps: Caps                  = Caps.Default
  protected def driverTimeout: FiniteDuration     = 15.seconds
  protected def driverPool: WeightedReadPool      = new WeightedReadPool(SourceReadLimits.SourceRowsPoolBytes, 10000L)
  protected def driverGate: LargeReadGate         = new LargeReadGate()
  protected def ownerGateAnswer: Option[Boolean]  = Some(true)

  protected def driver: GcsConnectorDriver = new GcsConnectorDriver(
    null,
    _ => Future.successful(ownerGateAnswer),
    (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))),
    (_, _) => false,
    driverTimeout,
    driverPool,
    driverGate,
    driverCaps
  )(gcsSystem) {
    override protected def storageBase: String = storageBaseUrl
    override protected def parquetChild: ParquetChildProcess.Settings = ParquetTestSupport.settings
    override protected def loadKey(config: GcsSourceConfig, ownerId: UserId): Future[Either[String, ServiceAccountKey]] =
      Future.successful(ServiceAccountKey.parse(validKeyJson))
    override protected def accessToken(key: ServiceAccountKey): Future[Either[String, String]] = Future.successful(Right("test-token"))
  }

  def gcsConfig(key: String, objectMatch: Option[String], format: Option[String] = None, rowCap: Option[Int] = None, refreshMode: Option[String] = None): GcsSourceConfig =
    GcsConfigCodec.decode(MultiObjectHarness.config(
      Map("clientEmail" -> JsString("sa@my-project.iam.gserviceaccount.com")), key, objectMatch, format, rowCap, refreshMode))

  private def json(v: JsValue): HttpResponse = HttpResponse(entity = HttpEntity(ContentTypes.`application/json`, v.compactPrint))

  private def meta(o: FakeObject): Map[String, JsValue] =
    Map("name" -> JsString(o.key), "size" -> JsString(o.bytes.length.toString), "generation" -> JsString(o.version)) ++
      o.written.map("timeCreated" -> JsString(_)) ++ o.extra.map { case (k, v) => k -> JsString(v) }

  def serve(objects: Seq[FakeObject], pageSize: Int, content: FakeObject => Option[HttpResponse], listStatus: Option[Int]): Unit = {
    val all = MultiObjectHarness.sorted(objects)
    reset { s =>
      if (s.path.endsWith("/o")) listStatus.map(status(_)).getOrElse {
        val q            = MultiObjectHarness.queryParams(s.query)
        val (items, next) = MultiObjectHarness.page(all, q.getOrElse("prefix", ""), q.get("pageToken"), pageSize)
        json(JsObject(Map[String, JsValue]("items" -> JsArray(items.map(o => JsObject(meta(o))))) ++ next.map("nextPageToken" -> JsString(_))))
      }
      else {
        val key = MultiObjectHarness.decode(s.path.substring(s.path.indexOf("/o/") + 3))
        all.find(_.key == key) match {
          case None    => status(404)
          case Some(o) =>
            if (s.isMedia) content(o).getOrElse(
              if (MultiObjectHarness.queryParams(s.query).get("generation").contains(o.version))
                HttpResponse(entity = HttpEntity(ContentTypes.`application/octet-stream`, o.bytes))
              else status(404))
            else json(JsObject(meta(o)))
        }
      }
    }
  }

  def fetch(key: String, objectMatch: Option[String], maxRows: Int, format: Option[String], refreshMode: Option[String]): Either[String, FetchOutcome] =
    Await.result(driver.fetchInUnit(gcsConfig(key, objectMatch, format, None, refreshMode), maxRows, caller.id, null), 60.seconds)
  def infer(key: String, objectMatch: Option[String], rowCap: Option[Int], refreshMode: Option[String]): Either[String, InferredSchema] =
    Await.result(driver.inferSchemaFor(gcsConfig(key, objectMatch, None, rowCap, refreshMode), caller.id), 60.seconds)
  def test(key: String, objectMatch: Option[String], refreshMode: Option[String]): Either[String, Unit] =
    Await.result(driver.testWithKey(
      gcsConfig(key, objectMatch, None, None, refreshMode), () => Future.successful(ServiceAccountKey.parse(validKeyJson)), caller.id), 60.seconds)
  def preview(key: String, objectMatch: Option[String], refreshMode: Option[String]): Either[String, FetchOutcome] =
    Await.result(driver.preview(gcsConfig(key, objectMatch, None, None, refreshMode), caller.id), 60.seconds)
  def statKeys: List[String] = seenList.filter(_.isMetadata).map(s => MultiObjectHarness.decode(s.path.substring(s.path.indexOf("/o/") + 3)))

  def listRequestCount: Int     = seenList.count(_.path.endsWith("/o"))
  def contentKeys: List[String] = mediaRequests.map(s => MultiObjectHarness.decode(s.path.substring(s.path.indexOf("/o/") + 3)))
  def requestCount: Int         = seenList.size
}

trait S3MultiObjectHarness extends MultiObjectHarness with S3Stub { this: Suite =>

  protected def driverCaps: Caps                 = Caps.Default
  protected def driverTimeout: FiniteDuration    = 15.seconds
  protected def driverPool: WeightedReadPool     = new WeightedReadPool(SourceReadLimits.SourceRowsPoolBytes, 10000L)
  protected def driverGate: LargeReadGate        = new LargeReadGate()
  protected def ownerGateAnswer: Option[Boolean] = Some(true)

  protected def driver: S3ConnectorDriver = new S3ConnectorDriver(
    null,
    _ => Future.successful(ownerGateAnswer),
    (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))),
    (_, _) => false,
    driverTimeout,
    driverPool,
    driverGate,
    driverCaps
  )(s3System) {
    override protected def endpointBase: Option[String] = Some(stubOrigin)
    override protected def parquetChild: ParquetChildProcess.Settings = ParquetTestSupport.settings
    override protected def loadKey(config: S3SourceConfig, ownerId: UserId): Future[Either[String, S3AccessKey]] =
      Future.successful(S3AccessKey.parse(keyJson))
  }

  def s3Config(key: String, objectMatch: Option[String], format: Option[String] = None, rowCap: Option[Int] = None, refreshMode: Option[String] = None): S3SourceConfig =
    S3ConfigCodec.decode(MultiObjectHarness.config(Map("region" -> JsString("us-east-1")), key, objectMatch, format, rowCap, refreshMode))

  private def xml(text: String): String = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

  protected def listXml(items: Seq[FakeObject], next: Option[String]): HttpResponse = {
    val contents = items.map(o =>
      s"<Contents><Key>${xml(o.key)}</Key>${o.written.fold("")(w => s"<LastModified>$w</LastModified>")}<ETag>&quot;${o.version}&quot;</ETag>" +
        s"<Size>${o.bytes.length}</Size><StorageClass>STANDARD</StorageClass></Contents>").mkString
    val tail = next.fold("<IsTruncated>false</IsTruncated>")(t => s"<IsTruncated>true</IsTruncated><NextContinuationToken>${xml(t)}</NextContinuationToken>")
    HttpResponse(entity = HttpEntity(ContentTypes.`text/xml(UTF-8)`,
      s"""<?xml version="1.0" encoding="UTF-8"?><ListBucketResult xmlns="http://s3.amazonaws.com/doc/2006-03-01/"><Name>my-bucket</Name>$tail$contents</ListBucketResult>"""))
  }

  private def isList(s: Seen): Boolean = s.rawTarget.takeWhile(_ != '?') == "/my-bucket" && s.rawTarget.contains("list-type=2")
  private def keyOf(s: Seen): String    = MultiObjectHarness.decode(s.rawTarget.takeWhile(_ != '?').stripPrefix("/my-bucket/"))

  def serve(objects: Seq[FakeObject], pageSize: Int, content: FakeObject => Option[HttpResponse], listStatus: Option[Int]): Unit = {
    val all = MultiObjectHarness.sorted(objects)
    reset { s =>
      if (isList(s)) listStatus.map(status(_)).getOrElse {
        val q            = MultiObjectHarness.queryParams(s.rawTarget.dropWhile(_ != '?').drop(1))
        val (items, next) = MultiObjectHarness.page(all, q.getOrElse("prefix", ""), q.get("continuation-token"), pageSize)
        listXml(items, next)
      }
      else all.find(_.key == keyOf(s)) match {
        case None => status(404)
        case Some(o) =>
          val tag = ETag(EntityTag(o.version))
          val ok  = HttpResponse(headers = List(tag), entity = HttpEntity(ContentTypes.`application/octet-stream`, o.bytes))
          if (s.method == "HEAD") ok
          else content(o).getOrElse(if (s.ifMatch.contains("\"" + o.version + "\"")) ok else status(412))
      }
    }
  }

  def fetch(key: String, objectMatch: Option[String], maxRows: Int, format: Option[String], refreshMode: Option[String]): Either[String, FetchOutcome] =
    Await.result(driver.fetchInUnit(s3Config(key, objectMatch, format, None, refreshMode), maxRows, caller.id, null), 60.seconds)
  def infer(key: String, objectMatch: Option[String], rowCap: Option[Int], refreshMode: Option[String]): Either[String, InferredSchema] =
    Await.result(driver.inferSchemaFor(s3Config(key, objectMatch, None, rowCap, refreshMode), caller.id), 60.seconds)
  def test(key: String, objectMatch: Option[String], refreshMode: Option[String]): Either[String, Unit] =
    Await.result(driver.testWithKey(
      s3Config(key, objectMatch, None, None, refreshMode), () => Future.successful(S3AccessKey.parse(keyJson)), caller.id), 60.seconds)
  def preview(key: String, objectMatch: Option[String], refreshMode: Option[String]): Either[String, FetchOutcome] =
    Await.result(driver.preview(s3Config(key, objectMatch, None, None, refreshMode), caller.id), 60.seconds)
  def statKeys: List[String] = headRequests.map(keyOf)

  def listRequestCount: Int     = seenList.count(isList)
  def contentKeys: List[String] = getRequests.filterNot(isList).map(keyOf)
  def requestCount: Int         = seenList.size
}
