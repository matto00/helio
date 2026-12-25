package com.helio.domain.connectors

import com.helio.api.protocols.sources.{GcsConfigCodec, S3ConfigCodec}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-587 task 1.1: a guard that passes on the base commit and must keep passing. Stored prefix and glob configs, written before `refreshMode`
 *  existed, decode and re-encode to the same bytes (the single-object ones are pinned by `ObjectStorageSingleObjectGuardSpec`). */
class ObjectSourceStoredConfigGuardSpec extends AnyWordSpec with Matchers {

  private val gcs = Seq(
    """{"objectKey":"exports/","objectMatch":"prefix","clientEmail":"sa@my-project.iam.gserviceaccount.com","bucket":"my-bucket","credentialId":"cred-1"}""",
    """{"rowCap":500,"objectMatch":"glob","clientEmail":"sa@my-project.iam.gserviceaccount.com","bucket":"my-bucket","credentialId":"cred-1","objectKey":"exports/*.csv","format":"csv"}"""
  )

  private val s3 = Seq(
    """{"objectKey":"exports/","objectMatch":"prefix","credentialId":"cred-1","bucket":"my-bucket","region":"us-east-1"}""",
    """{"rowCap":500,"objectMatch":"glob","credentialId":"cred-1","objectKey":"exports/**","format":"ndjson","bucket":"my-bucket","region":"us-east-1","endpoint":"https://minio.example.com:9000"}"""
  )

  "a stored prefix or glob config" should {
    "re-encode to the same bytes for gcs" in {
      gcs.foreach(raw => GcsConfigCodec.encode(GcsConfigCodec.decode(raw)) shouldBe raw)
    }

    "re-encode to the same bytes for s3" in {
      s3.foreach(raw => S3ConfigCodec.encode(S3ConfigCodec.decode(raw)) shouldBe raw)
    }
  }
}
