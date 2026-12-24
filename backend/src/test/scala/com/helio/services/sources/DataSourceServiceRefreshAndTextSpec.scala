package com.helio.services.sources

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.testsupport.StoredColumns
import com.helio.services.ServiceError
import com.helio.services.sources.{ContentSourceSupport, DataSourceService}
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.server.Directives._
import com.helio.api.protocols.sources.{StaticColumnPayload, StaticDataPayload, StaticDataSourceRequest, UpdateDataSourceRequest}
import com.helio.domain.model._
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json.{JsArray, JsNumber, JsString, JsValue}
import java.nio.charset.StandardCharsets
import java.time.Instant

/** HEL-1975: the static refresh and text-source tests of [[DataSourceServiceSpec]]; same subjects, shared setup in [[DataSourceServiceSupport]]. */
class DataSourceServiceRefreshAndTextSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with BeforeAndAfterAll with TempDirectorySupport with DataSourceServiceSupport {

  "DataSourceService.refresh (Static)" should {

    // HEL-904: there's no separate DataType row to orphan anymore — refresh re-writes
    // `inferred_schema` directly from an empty starting state.
    "re-populate the source's inferredSchema when it was empty (Fix D)" in {
      cleanDb()
      val createReq = StaticDataSourceRequest(
        name    = "Lookup",
        `type`  = "static",
        columns = Vector(StaticColumnPayload("id", "integer")),
        rows    = Vector(Vector(JsNumber(1)))
      )
      val src = await(service.createStatic(createReq, user)) match {
        case Right(s) => s
        case Left(e)  => fail(s"createStatic failed: $e")
      }
      await(dataSourceRepo.upsertInferredSchema(src.id, Vector.empty, Instant.now(), user))

      val refreshPayload = StaticDataPayload(
        columns = Vector(StaticColumnPayload("id", "integer"), StaticColumnPayload("label", "string")),
        rows    = Vector(Vector[JsValue](JsNumber(1), JsString("Alice")))
      )
      val result = await(service.refresh(src.id, Some(refreshPayload), user))

      result.isRight shouldBe true
      val recreated = await(StoredColumns.of(dataSourceRepo, src.id)(system.dispatcher))
      recreated.map(_.name) should contain allOf ("id", "label")
    }

    "canonicalize a non-canonical legacy column type on refresh, not just create (HEL-906 cycle 5)" in {
      cleanDb()
      val createReq = StaticDataSourceRequest(
        name = "RefreshLegacy", `type` = "static",
        columns = Vector(StaticColumnPayload("id", "integer")),
        rows = Vector(Vector(JsNumber(1)))
      )
      val src = await(service.createStatic(createReq, user)) match {
        case Right(s) => s
        case Left(e)  => fail(s"createStatic failed: $e")
      }
      val refreshPayload = StaticDataPayload(
        columns = Vector(StaticColumnPayload("id", "integer"), StaticColumnPayload("score", "double")),
        rows    = Vector(Vector[JsValue](JsNumber(1), JsNumber(3.5)))
      )
      val result = await(service.refresh(src.id, Some(refreshPayload), user))
      result.isRight shouldBe true
      val schema = await(StoredColumns.of(dataSourceRepo, src.id)(system.dispatcher))
      schema.find(_.name == "score").map(_.`type`) shouldBe Some("float")
    }

    "reject an entirely unrecognized column type on refresh with a 400 naming every valid type (HEL-906 cycle 5)" in {
      cleanDb()
      val createReq = StaticDataSourceRequest(
        name = "RefreshBadType", `type` = "static",
        columns = Vector(StaticColumnPayload("id", "integer")),
        rows = Vector(Vector(JsNumber(1)))
      )
      val src = await(service.createStatic(createReq, user)) match {
        case Right(s) => s
        case Left(e)  => fail(s"createStatic failed: $e")
      }
      val refreshPayload = StaticDataPayload(
        columns = Vector(StaticColumnPayload("id", "banana")),
        rows    = Vector(Vector[JsValue](JsNumber(1)))
      )
      val result = await(service.refresh(src.id, Some(refreshPayload), user))
      result match {
        case Left(ServiceError.BadRequest(msg)) =>
          msg should include("banana")
          msg should include("integer")
        case other => fail(s"Expected BadRequest, got: $other")
      }
      // The pre-refresh schema is untouched.
      val schema = await(StoredColumns.of(dataSourceRepo, src.id)(system.dispatcher))
      schema.map(_.name) shouldBe Vector("id")
    }

    // HEL-1076 tasks.md 3.3/3.5: applyStaticRefresh routes through the same DatasetRowValidator --
    // a rejected refresh writes nothing (old rows/schema survive untouched).
    "reject a refresh with a wrong-typed value, leaving the old rows/schema untouched" in {
      cleanDb()
      val createReq = StaticDataSourceRequest(
        name = "RefreshWrongType", `type` = "static",
        columns = Vector(StaticColumnPayload("age", "integer")),
        rows = Vector(Vector(JsNumber(30)))
      )
      val src = await(service.createStatic(createReq, user)) match {
        case Right(s) => s
        case Left(e)  => fail(s"createStatic failed: $e")
      }
      val refreshPayload = StaticDataPayload(
        columns = Vector(StaticColumnPayload("age", "integer")),
        rows    = Vector(Vector[JsValue](JsString("12")))
      )
      val result = await(service.refresh(src.id, Some(refreshPayload), user))
      result match {
        case Left(ServiceError.BadRequest(msg)) => msg shouldBe "row 0: field 'age' — expected integer, got string"
        case other => fail(s"Expected BadRequest, got: $other")
      }
      val readBack = await(dataSourceRepo.readDatasetRows(src.id)).get
      readBack.fields("rows") shouldBe JsArray(JsArray(Vector(JsNumber(30))))
    }
  }


  "DataSourceService.createTextUpload" should {

    "create a DataSource + DataType for a valid .txt upload" in {
      cleanDb()
      val bytes = "hello world".getBytes(StandardCharsets.UTF_8)
      val result = await(service.createTextUpload("Notes", bytes, "notes.txt", user))

      result.isRight shouldBe true
      val src = result.toOption.get
      src.kind shouldBe "text"
      val schema = await(StoredColumns.of(dataSourceRepo, src.id)(system.dispatcher))
      schema.map(_.name) should contain allOf ("content", "filename", "sizeBytes")
      schema.find(_.name == "content").map(_.`type`) shouldBe Some("string-body")
    }

    "create a DataSource for a valid .md upload" in {
      cleanDb()
      val bytes  = "# Title".getBytes(StandardCharsets.UTF_8)
      val result = await(service.createTextUpload("Readme", bytes, "README.md", user))
      result.isRight shouldBe true
      result.toOption.get.kind shouldBe "text"
    }

    "reject an unsupported extension with BadRequest" in {
      cleanDb()
      val bytes  = "col\n1".getBytes(StandardCharsets.UTF_8)
      val result = await(service.createTextUpload("Bad Ext", bytes, "data.csv", user))
      result match {
        case Left(ServiceError.BadRequest(msg)) => msg should include("Unsupported file extension")
        case other                              => fail(s"Expected BadRequest, got: $other")
      }
    }

    "reject an oversized upload with PayloadTooLarge" in {
      cleanDb()
      val bytes  = Array.fill[Byte](10485761)(0x41.toByte)
      val result = await(service.createTextUpload("Too Big", bytes, "big.txt", user))
      result match {
        case Left(ServiceError.PayloadTooLarge(msg)) => msg should include("maximum allowed size")
        case other                                   => fail(s"Expected PayloadTooLarge, got: $other")
      }
    }

    "reject non-UTF-8 content with BadRequest" in {
      cleanDb()
      val bytes  = Array[Byte](0xff.toByte, 0xfe.toByte, 0x00.toByte)
      val result = await(service.createTextUpload("Bad Encoding", bytes, "notes.txt", user))
      result match {
        case Left(ServiceError.BadRequest(msg)) => msg should include("UTF-8")
        case other                              => fail(s"Expected BadRequest, got: $other")
      }
    }
  }

  "DataSourceService.createTextUrl" should {

    "fetch the URL and create a DataSource + DataType with sourceUrl set" in {
      cleanDb()
      val url    = urlFor("notes.txt")
      val result = await(service.createTextUrl("URL Notes", url, user))
      result.isRight shouldBe true
      result.toOption.get match {
        case t: TextSource => t.config.sourceUrl shouldBe Some(url)
        case other         => fail(s"expected TextSource, got: $other")
      }
      val schema = await(StoredColumns.of(dataSourceRepo, result.toOption.get.id)(system.dispatcher))
      schema.map(_.name) should contain allOf ("content", "filename", "sizeBytes")
    }

    "return BadGateway when the URL cannot be fetched" in {
      cleanDb()
      val result = await(service.createTextUrl("Missing", urlFor("missing.txt"), user))
      result match {
        case Left(ServiceError.BadGateway(_)) => succeed
        case other                            => fail(s"Expected BadGateway, got: $other")
      }
    }

    "return PayloadTooLarge when the fetched content exceeds the max size" in {
      cleanDb()
      val result = await(service.createTextUrl("Huge", urlFor("huge.txt"), user))
      result match {
        case Left(ServiceError.PayloadTooLarge(_)) => succeed
        case other                                 => fail(s"Expected PayloadTooLarge, got: $other")
      }
    }

    // HEL-215 cycle-2 SSRF fix. Even though this spec's `testIsBlocked`
    // permits the "localhost" hostname (to unblock its own test server),
    // these literal blocked addresses/schemes bypass that special-case
    // entirely (they're not the string "localhost") and fall through to the
    // real `ContentSourceSupport.isBlockedAddress` — proving the guard is
    // still live end-to-end through the service for any attacker-supplied
    // host, not just disabled wholesale by the test override.
    "reject a loopback URL (127.0.0.1) before issuing any request" in {
      cleanDb()
      val result = await(service.createTextUrl("SSRF loopback", "http://127.0.0.1:1/x", user))
      result match {
        case Left(ServiceError.BadGateway(msg)) => msg should include("disallowed address")
        case other                              => fail(s"Expected BadGateway (blocked), got: $other")
      }
    }

    "reject the GCP metadata address (169.254.169.254)" in {
      cleanDb()
      val result = await(service.createTextUrl("SSRF metadata", "http://169.254.169.254/computeMetadata/v1/", user))
      result match {
        case Left(ServiceError.BadGateway(msg)) => msg should include("disallowed address")
        case other                              => fail(s"Expected BadGateway (blocked), got: $other")
      }
    }

    "reject a non-http(s) scheme before resolving the host" in {
      cleanDb()
      val result = await(service.createTextUrl("SSRF scheme", "file:///etc/passwd", user))
      result match {
        case Left(ServiceError.BadGateway(msg)) => msg should include("scheme")
        case other                              => fail(s"Expected BadGateway (blocked), got: $other")
      }
    }
  }

  "DataSourceService.refresh (Text)" should {

    "re-read the stored file for an upload-created text source" in {
      cleanDb()
      val bytes = "v1".getBytes(StandardCharsets.UTF_8)
      val src   = await(service.createTextUpload("Refreshable", bytes, "notes.txt", user)).toOption.get

      val result = await(service.refresh(src.id, None, user))
      result.isRight shouldBe true
      val schema = await(StoredColumns.of(dataSourceRepo, src.id)(system.dispatcher))
    }

    "re-fetch the URL for a URL-created text source and overwrite the stored file" in {
      cleanDb()
      val src = await(service.createTextUrl("URL Refreshable", urlFor("notes.txt"), user)).toOption.get
        .asInstanceOf[TextSource]

      val result = await(service.refresh(src.id, None, user))
      result.isRight shouldBe true
      val storedBytes = await(fileSystem.read(src.config.path))
      new String(storedBytes, StandardCharsets.UTF_8) shouldBe "Hello from URL"
    }
  }

  "DataSourceService.delete (Text)" should {

    "remove the data source record and the stored file" in {
      cleanDb()
      val bytes = "to-delete".getBytes(StandardCharsets.UTF_8)
      val src   = await(service.createTextUpload("Deletable", bytes, "notes.txt", user)).toOption.get
        .asInstanceOf[TextSource]

      val result = await(service.delete(src.id, user))
      result.isRight shouldBe true
      await(fileSystem.exists(src.config.path)) shouldBe false
    }
  }

  "DataSourceService.update (Text)" should {

    "rename a text source without throwing (regression: DataSourceService.update's closed match)" in {
      cleanDb()
      val bytes = "content".getBytes(StandardCharsets.UTF_8)
      val src   = await(service.createTextUpload("Original Name", bytes, "notes.txt", user)).toOption.get

      val result = await(service.update(src.id, UpdateDataSourceRequest(Some("Renamed")), user))
      result.isRight shouldBe true
      result.toOption.get.name shouldBe "Renamed"
    }
  }
}
