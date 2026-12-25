package com.helio.domain.connectors

import com.helio.api.JsonProtocols
import com.helio.api.protocols.sources.{GcsConfigCodec, GcsSourceConfigPayload, S3ConfigCodec, S3SourceConfigPayload}
import com.helio.domain.model.{GcsSourceConfig, S3SourceConfig, UserId}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.net.InetAddress
import scala.concurrent.duration._
import scala.concurrent.{Await, Future}
import scala.util.Success

/** HEL-583 task 1.1: guards that pin a SINGLE-object source as it is before prefix and glob reads exist. They pass on the base commit and must keep
 *  passing: stored configs (every optional field set) decode and re-encode to the same bytes, and a read sends the same requests in the same order. */
object ObjectStorageGoldenConfigs {
  val Gcs: String =
    """{"rowCap":500,"clientEmail":"sa@my-project.iam.gserviceaccount.com","bucket":"my-bucket","credentialId":"cred-1","objectKey":"data/a*b?.csv","format":"csv"}"""
  val S3: String =
    """{"rowCap":500,"credentialId":"cred-1","objectKey":"data/a*b?.csv","format":"ndjson","bucket":"my-bucket","region":"us-east-1","endpoint":"https://minio.example.com:9000"}"""
}

class GcsSingleObjectGuardSpec extends AnyWordSpec with Matchers with GcsStub with JsonProtocols {

  private def driver = new GcsConnectorDriver(
    null,
    _ => Future.successful(Some(true)),
    (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))),
    (_, _) => false
  )(gcsSystem) {
    override protected def storageBase: String = storageBaseUrl
    override protected def loadKey(config: GcsSourceConfig, ownerId: UserId): Future[Either[String, ServiceAccountKey]] =
      Future.successful(ServiceAccountKey.parse(validKeyJson))
    override protected def accessToken(key: ServiceAccountKey): Future[Either[String, String]] = Future.successful(Right("test-token"))
  }

  "a stored single-object gcs config" should {
    "decode and re-encode to the same bytes" in {
      GcsConfigCodec.encode(GcsConfigCodec.decode(ObjectStorageGoldenConfigs.Gcs)) shouldBe ObjectStorageGoldenConfigs.Gcs
    }

    "answer with the same response fields" in {
      GcsSourceConfigPayload.fromDomain(GcsConfigCodec.decode(ObjectStorageGoldenConfigs.Gcs)).toJson.asJsObject.fields.keySet shouldBe
        Set("bucket", "objectKey", "format", "rowCap", "clientEmail", "hasServiceAccountKey")
    }

    "read a key holding a star and a question mark as exactly that object, with a metadata GET then a generation-pinned media GET" in {
      reset(objectScript("n\n1\n", generation = "4242"))
      val out = Await.result(driver.fetchInUnit(GcsConfigCodec.decode(ObjectStorageGoldenConfigs.Gcs), 100, caller.id, null), 30.seconds)
      out.map(_.rows) shouldBe Right(Vector(JsObject("n" -> JsString("1"))))
      seenList.map(s => (s.method, s.path, s.query)) shouldBe List(
        // The path as the server renders it back: the client sends `%2A`, the stub's parser shows `*`.
        ("GET", "/storage/v1/b/my-bucket/o/data%2Fa*b%3F.csv", "fields=size,generation"),
        ("GET", "/storage/v1/b/my-bucket/o/data%2Fa*b%3F.csv", "alt=media&generation=4242")
      )
    }

    "keep its failure texts" in {
      def failureOf(code: Int): String = {
        reset(_ => status(code))
        Await.result(driver.fetchInUnit(cfg(), 100, caller.id, null), 30.seconds).left.toOption.get
      }
      failureOf(404) shouldBe "The object was not found: check the bucket name and the object path"
      failureOf(403) shouldBe "Cloud Storage refused access to this object: grant the service account permission to read it"
    }
  }
}

class S3SingleObjectGuardSpec extends AnyWordSpec with Matchers with S3Stub with JsonProtocols {

  private def driver = new S3ConnectorDriver(
    null,
    _ => Future.successful(Some(true)),
    (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))),
    (_, _) => false
  )(s3System) {
    override protected def endpointBase: Option[String] = Some(stubOrigin)
    override protected def loadKey(config: S3SourceConfig, ownerId: UserId): Future[Either[String, S3AccessKey]] =
      Future.successful(S3AccessKey.parse(keyJson))
  }

  "a stored single-object s3 config" should {
    "decode and re-encode to the same bytes" in {
      S3ConfigCodec.encode(S3ConfigCodec.decode(ObjectStorageGoldenConfigs.S3)) shouldBe ObjectStorageGoldenConfigs.S3
    }

    "answer with the same response fields" in {
      S3SourceConfigPayload.fromDomain(S3ConfigCodec.decode(ObjectStorageGoldenConfigs.S3)).toJson.asJsObject.fields.keySet shouldBe
        Set("bucket", "objectKey", "region", "endpoint", "format", "rowCap", "hasAccessKey")
    }

    "read a key holding a star and a question mark as exactly that object, with a HEAD then an If-Match GET" in {
      reset(objectScript("{\"n\":1}\n"))
      val config = S3ConfigCodec.decode(ObjectStorageGoldenConfigs.S3)
      val out    = Await.result(driver.fetchInUnit(config, 100, caller.id, null), 30.seconds)
      out.map(_.rows) shouldBe Right(Vector(JsObject("n" -> JsNumber(1))))
      seenList.map(s => (s.method, s.rawTarget, s.ifMatch, s.verified)) shouldBe List(
        ("HEAD", "/my-bucket/data/a%2Ab%3F.csv", None, true),
        ("GET", "/my-bucket/data/a%2Ab%3F.csv", Some(etag), true)
      )
    }

    "keep its failure texts" in {
      def failureOf(code: Int): String = {
        reset(_ => status(code))
        Await.result(driver.fetchInUnit(cfg(), 100, caller.id, null), 30.seconds).left.toOption.get
      }
      failureOf(404) shouldBe "The object was not found: check the bucket name and the object path"
      failureOf(403) shouldBe "S3 refused access to this object: check the access key's permission to read it, and the secret and the region"
    }
  }
}
