package com.helio.services.sources

import com.helio.api.protocols.sources.{CreateSourceResponse, PatchDataSourceRequest}
import com.helio.domain.connectors.{FakeObject, GcsMultiObjectHarness, MultiObjectHarness, S3MultiObjectHarness}
import com.helio.domain.model._
import com.helio.services.ServiceError
import org.scalatest.BeforeAndAfterAll
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

/** HEL-2316: an edit never changes where the stored storage key is used, also when an access token makes it. */
trait ObjectSourceKeyBoundBehaviours extends BeforeAndAfterAll { this: AnyWordSpec with ObjectSourceServiceFixture with MultiObjectHarness =>

  override def beforeAll(): Unit = { super.beforeAll(); startFixture() }
  override def afterAll(): Unit = { stopFixture(); super.afterAll() }

  /** Fails unless every recorded request named the stored bucket and, where it names an object, `objectKey`. */
  protected def assertStaysInBucket(objectKey: String): Unit

  /** What a vendor does with a one-file `..` whose format is stated, and the check of it. */
  protected def dotDotOutcome: String
  protected def assertDotDot(outcome: Either[ServiceError, CreateSourceResponse]): Unit

  private val token = AuthenticatedUser(owner, AuditSource.Mcp, Some(ApiTokenId("tok-1")))

  private def serveBucket(): Unit = serve(Seq(FakeObject("data.csv", "n\n1\n")), 1000, _ => None, None)

  private def source(name: String, objectMatch: Option[String] = None): DataSourceId = {
    serveBucket()
    created(name, "data.csv", objectMatch)
  }

  private def patch(id: DataSourceId, config: JsObject, caller: AuthenticatedUser = user): Either[ServiceError, CreateSourceResponse] =
    await(service.configEdit.patch(id, PatchDataSourceRequest(None, Some(config)), caller, unit()))

  private def rawConfig(id: DataSourceId): String = await(db.run(sql"SELECT config FROM data_sources WHERE id = ${id.value}".as[String].head))

  private val Fixed = Seq("bucket", "region", "endpoint", "serviceAccountKey", "accessKeyId", "secretAccessKey", "clientEmail", "hasServiceAccountKey", "hasAccessKey")

  "a fixed field" should {
    "be refused by name with any value, alone or beside an editable one, writing and reading nothing" in {
      val id     = source("fixed")
      val before = rawConfig(id)
      for (key <- Fixed; value <- Seq[JsValue](JsString("my-bucket"), JsString("other-bucket"), JsNull, JsTrue); beside <- Seq(false, true)) {
        serveBucket()
        val config = JsObject(Map(key -> value) ++ (if (beside) Map("rowCap" -> JsNumber(5)) else Map.empty[String, JsValue]))
        withClue(config.compactPrint) {
          patch(id, config).left.toOption.get.message shouldBe s"$key cannot be changed after the source is created; create a new source"
          requestCount shouldBe 0
        }
      }
      rawConfig(id) shouldBe before
    }
  }

  "an access token's objectKey" should {
    "be refused, or read only the stored bucket with that key" in {
      val hostile = Seq("..", "../other-bucket/x.csv", "/other/x.csv", "a?b.csv", "a#b.csv", "%2e%2e/x.csv", "a/../../x.csv")
      for ((key, i) <- hostile.zipWithIndex; objectMatch <- Seq(None, Some("prefix"))) withClue(s"$key $objectMatch: ") {
        val id = source(s"hostile-$i-${objectMatch.isDefined}", objectMatch)
        serve(Seq(FakeObject(key, "n\n1\n")), 1000, _ => None, None)
        patch(id, JsObject("objectKey" -> JsString(key)), token) match {
          case Left(refusal) =>
            refusal shouldBe a[ServiceError.BadRequest]
            requestCount shouldBe 0
          case Right(response) =>
            withClue(s"fetchError ${response.fetchError}: ")(requestCount should be > 0)
            assertStaysInBucket(key)
        }
      }
    }

    // Without a format `..` is refused only because its format cannot be told, so the path itself is never tried.
    s"$dotDotOutcome when it is `..` with a stated format" in {
      val id = source("dot-dot-csv")
      serveBucket()
      assertDotDot(patch(id, JsObject("objectKey" -> JsString(".."), "format" -> JsString("csv")), token))
    }
  }
}

class S3ObjectSourceKeyBoundSpec extends AnyWordSpec with S3ObjectSourceFixture with ObjectSourceKeyBoundBehaviours {
  protected def dotDotOutcome: String = "be refused before any request"

  protected def assertDotDot(outcome: Either[ServiceError, CreateSourceResponse]): Unit = {
    outcome.left.toOption shouldBe Some(ServiceError.BadRequest("The object path must not contain a '.' or '..' segment"))
    requestCount shouldBe 0
  }

  protected def assertStaysInBucket(objectKey: String): Unit = seenList.foreach { s =>
    val path = s.rawTarget.takeWhile(_ != '?')
    s.host shouldBe s"127.0.0.1:$s3Port"
    s.credentialId shouldBe testKeyId
    s.verified shouldBe true
    // A listing names the bucket alone; its prefix is a query parameter.
    if (path != "/my-bucket") {
      path should startWith("/my-bucket/")
      MultiObjectHarness.decode(path.stripPrefix("/my-bucket/")) shouldBe objectKey
    }
  }
}

class GcsObjectSourceKeyBoundSpec extends AnyWordSpec with GcsObjectSourceFixture with ObjectSourceKeyBoundBehaviours {
  protected def dotDotOutcome: String = "read nothing outside the stored bucket"

  // Accepted: the HTTP stack collapses `o/..`, so the request climbs back to the stored bucket itself and the read fails there.
  protected def assertDotDot(outcome: Either[ServiceError, CreateSourceResponse]): Unit = {
    outcome.map(_.fetchError.isDefined) shouldBe Right(true)
    seenList.map(_.path).distinct shouldBe List("/storage/v1/b/my-bucket/")
    seenList.map(_.authorization).distinct shouldBe List(Some("Bearer test-token"))
  }

  protected def assertStaysInBucket(objectKey: String): Unit = seenList.foreach { s =>
    s.path should startWith("/storage/v1/b/my-bucket/")
    // A listing names the bucket alone; an object request holds the whole key as ONE encoded segment.
    if (s.path != "/storage/v1/b/my-bucket/o") {
      val segment = s.path.stripPrefix("/storage/v1/b/my-bucket/o/")
      segment should not include "/"
      MultiObjectHarness.decode(segment) shouldBe objectKey
    }
  }
}
