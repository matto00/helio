package com.helio.services.sources

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.services.ServiceError
import com.helio.services.sources.{ContentSourceSupport, DataSourceService, PdfTextSupport}
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.server.Directives._
import com.helio.api.protocols.sources.UpdateDataSourceRequest
import com.helio.domain.model._
import com.helio.testsupport.{PdfFixtures, StoredColumns}
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

/** HEL-1975: the PDF and image source tests of [[DataSourceServiceSpec]]; same subjects, shared setup in [[DataSourceServiceSupport]]. */
class DataSourceServicePdfAndImageSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with BeforeAndAfterAll with TempDirectorySupport with DataSourceServiceSupport {


  "DataSourceService.createPdfUpload" should {

    "create a DataSource + DataType for a valid .pdf upload" in {
      cleanDb()
      val bytes  = PdfFixtures.multiPagePdf(Seq("Page one", "Page two"))
      val result = await(service.createPdfUpload("Report", bytes, "report.pdf", user))

      result.isRight shouldBe true
      val src = result.toOption.get
      src.kind shouldBe "pdf"
      val schema = await(StoredColumns.of(dataSourceRepo, src.id)(system.dispatcher))
      schema.map(_.name) should contain allOf
        ("content", "filename", "sizeBytes", "pageNumber", "pageCount", "characterCount")
      schema.find(_.name == "content").map(_.`type`) shouldBe Some("string-body")
    }

    "reject an unsupported extension with BadRequest" in {
      cleanDb()
      val bytes  = PdfFixtures.multiPagePdf(Seq("content"))
      val result = await(service.createPdfUpload("Bad Ext", bytes, "data.txt", user))
      result match {
        case Left(ServiceError.BadRequest(msg)) => msg should include("Unsupported file extension")
        case other                              => fail(s"Expected BadRequest, got: $other")
      }
    }

    "reject an oversized upload with PayloadTooLarge" in {
      cleanDb()
      val bytes  = Array.fill[Byte](20971521)(0x41.toByte)
      val result = await(service.createPdfUpload("Too Big", bytes, "big.pdf", user))
      result match {
        case Left(ServiceError.PayloadTooLarge(msg)) => msg should include("maximum allowed size")
        case other                                   => fail(s"Expected PayloadTooLarge, got: $other")
      }
    }

    "reject a corrupt PDF with BadRequest" in {
      cleanDb()
      val result = await(service.createPdfUpload("Corrupt", PdfFixtures.corruptBytes, "bad.pdf", user))
      result match {
        case Left(ServiceError.BadRequest(msg)) => msg should include("not a valid PDF")
        case other                              => fail(s"Expected BadRequest, got: $other")
      }
    }

    "reject a password-protected PDF with BadRequest" in {
      cleanDb()
      val bytes  = PdfFixtures.encryptedPdf()
      val result = await(service.createPdfUpload("Encrypted", bytes, "secret.pdf", user))
      result match {
        case Left(ServiceError.BadRequest(msg)) => msg should include("password-protected")
        case other                              => fail(s"Expected BadRequest, got: $other")
      }
    }
  }

  "DataSourceService.createPdfUrl" should {

    "fetch the URL and create a DataSource + DataType with sourceUrl set" in {
      cleanDb()
      val url    = urlFor("report.pdf")
      val result = await(service.createPdfUrl("URL Report", url, user))
      result.isRight shouldBe true
      result.toOption.get match {
        case p: PdfSource => p.config.sourceUrl shouldBe Some(url)
        case other        => fail(s"expected PdfSource, got: $other")
      }
      val schema = await(StoredColumns.of(dataSourceRepo, result.toOption.get.id)(system.dispatcher))
      schema.map(_.name) should contain allOf
        ("content", "filename", "sizeBytes", "pageNumber", "pageCount", "characterCount")
    }

    "return BadGateway when the URL cannot be fetched" in {
      cleanDb()
      val result = await(service.createPdfUrl("Missing", urlFor("missing.pdf"), user))
      result match {
        case Left(ServiceError.BadGateway(_)) => succeed
        case other                            => fail(s"Expected BadGateway, got: $other")
      }
    }

    "return PayloadTooLarge when the fetched content exceeds the max size" in {
      cleanDb()
      val result = await(service.createPdfUrl("Huge", urlFor("huge.pdf"), user))
      result match {
        case Left(ServiceError.PayloadTooLarge(_)) => succeed
        case other                                 => fail(s"Expected PayloadTooLarge, got: $other")
      }
    }

    "reject a loopback URL (127.0.0.1) before issuing any request" in {
      cleanDb()
      val result = await(service.createPdfUrl("SSRF loopback", "http://127.0.0.1:1/x", user))
      result match {
        case Left(ServiceError.BadGateway(msg)) => msg should include("disallowed address")
        case other                              => fail(s"Expected BadGateway (blocked), got: $other")
      }
    }
  }

  "DataSourceService.refresh (Pdf)" should {

    "re-read the stored file for an upload-created pdf source" in {
      cleanDb()
      val bytes = PdfFixtures.multiPagePdf(Seq("v1"))
      val src   = await(service.createPdfUpload("Refreshable", bytes, "report.pdf", user)).toOption.get

      val result = await(service.refresh(src.id, None, user))
      result.isRight shouldBe true
      val schema = await(StoredColumns.of(dataSourceRepo, src.id)(system.dispatcher))
    }

    "re-fetch the URL for a URL-created pdf source and overwrite the stored file" in {
      cleanDb()
      val src = await(service.createPdfUrl("URL Refreshable", urlFor("report.pdf"), user)).toOption.get
        .asInstanceOf[PdfSource]

      val result = await(service.refresh(src.id, None, user))
      result.isRight shouldBe true
      val storedBytes = await(fileSystem.read(src.config.path))
      PdfTextSupport.validate(storedBytes).isRight shouldBe true
    }
  }

  "DataSourceService.delete (Pdf)" should {

    "remove the data source record and the stored file" in {
      cleanDb()
      val bytes = PdfFixtures.multiPagePdf(Seq("to-delete"))
      val src   = await(service.createPdfUpload("Deletable", bytes, "report.pdf", user)).toOption.get
        .asInstanceOf[PdfSource]

      val result = await(service.delete(src.id, user))
      result.isRight shouldBe true
      await(fileSystem.exists(src.config.path)) shouldBe false
    }
  }

  "DataSourceService.update (Pdf)" should {

    "rename a pdf source without throwing (regression: DataSourceService.update's closed match)" in {
      cleanDb()
      val bytes = PdfFixtures.multiPagePdf(Seq("content"))
      val src   = await(service.createPdfUpload("Original Name", bytes, "report.pdf", user)).toOption.get

      val result = await(service.update(src.id, UpdateDataSourceRequest(Some("Renamed")), user))
      result.isRight shouldBe true
      result.toOption.get.name shouldBe "Renamed"
    }
  }


  "DataSourceService.createImageUpload" should {

    "create a DataSource + DataType for a valid PNG upload" in {
      cleanDb()
      val bytes  = validPngBytes(4, 3)
      val result = await(service.createImageUpload("Photo", bytes, "photo.png", user))

      result.isRight shouldBe true
      val src = result.toOption.get
      src.kind shouldBe "image"
      val schema = await(StoredColumns.of(dataSourceRepo, src.id)(system.dispatcher))
      schema.map(_.name) should contain allOf ("content", "filename", "sizeBytes", "width", "height", "mimeType")
      schema.find(_.name == "content").map(_.`type`) shouldBe Some("binary-ref")
      schema.find(_.name == "width").map(_.`type`)   shouldBe Some("integer")
      schema.find(_.name == "mimeType").map(_.`type`) shouldBe Some("string")
    }

    "create a DataSource for a valid JPEG upload" in {
      cleanDb()
      val out = new java.io.ByteArrayOutputStream()
      ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "jpg", out)
      val result = await(service.createImageUpload("Photo JPEG", out.toByteArray, "photo.jpg", user))
      result.isRight shouldBe true
      result.toOption.get.kind shouldBe "image"
    }

    "reject an unsupported extension with BadRequest" in {
      cleanDb()
      val bytes  = validPngBytes()
      val result = await(service.createImageUpload("Bad Ext", bytes, "data.tiff", user))
      result match {
        case Left(ServiceError.BadRequest(msg)) => msg should include("Unsupported file extension")
        case other                              => fail(s"Expected BadRequest, got: $other")
      }
    }

    "reject an oversized upload with PayloadTooLarge" in {
      cleanDb()
      val bytes  = Array.fill[Byte](20971521)(0x41.toByte)
      val result = await(service.createImageUpload("Too Big", bytes, "big.png", user))
      result match {
        case Left(ServiceError.PayloadTooLarge(msg)) => msg should include("maximum allowed size")
        case other                                   => fail(s"Expected PayloadTooLarge, got: $other")
      }
    }

    "reject unreadable/corrupt image bytes with BadRequest" in {
      cleanDb()
      val bytes  = Array[Byte](0x00, 0x01, 0x02, 0x03)
      val result = await(service.createImageUpload("Corrupt", bytes, "corrupt.png", user))
      result match {
        case Left(ServiceError.BadRequest(msg)) => msg should include("Unable to read image dimensions")
        case other                              => fail(s"Expected BadRequest, got: $other")
      }
    }

    "reject a truncated-but-header-valid PNG with BadRequest (ImageIO.read throws rather than returning null)" in {
      cleanDb()
      val bytes  = validPngBytes(16, 16).dropRight(30)
      val result = await(service.createImageUpload("Truncated", bytes, "truncated.png", user))
      result match {
        case Left(ServiceError.BadRequest(msg)) => msg should include("Unable to read image dimensions")
        case other                              => fail(s"Expected BadRequest, got: $other")
      }
    }
  }

  "DataSourceService.createImageUrl" should {

    "fetch the URL and create a DataSource + DataType with sourceUrl set" in {
      cleanDb()
      val url    = urlFor("photo.png")
      val result = await(service.createImageUrl("URL Photo", url, user))
      result.isRight shouldBe true
      result.toOption.get match {
        case i: ImageSource => i.config.sourceUrl shouldBe Some(url)
        case other          => fail(s"expected ImageSource, got: $other")
      }
      val schema = await(StoredColumns.of(dataSourceRepo, result.toOption.get.id)(system.dispatcher))
      schema.map(_.name) should contain allOf ("content", "filename", "sizeBytes", "width", "height", "mimeType")
    }

    "return BadGateway when the URL cannot be fetched" in {
      cleanDb()
      val result = await(service.createImageUrl("Missing", urlFor("missing.png"), user))
      result match {
        case Left(ServiceError.BadGateway(_)) => succeed
        case other                            => fail(s"Expected BadGateway, got: $other")
      }
    }

    "return PayloadTooLarge when the fetched content exceeds the max size" in {
      cleanDb()
      val result = await(service.createImageUrl("Huge", urlFor("huge.png"), user))
      result match {
        case Left(ServiceError.PayloadTooLarge(_)) => succeed
        case other                                 => fail(s"Expected PayloadTooLarge, got: $other")
      }
    }

    // HEL-216 reuse mandate (task 8.1): image URL ingestion goes through the
    // same guarded `ContentSourceSupport.fetchUrl`/`validateUrl` as text —
    // these SSRF cases prove the guard applies unchanged.
    "reject a loopback URL (127.0.0.1) before issuing any request" in {
      cleanDb()
      val result = await(service.createImageUrl("SSRF loopback", "http://127.0.0.1:1/x", user))
      result match {
        case Left(ServiceError.BadGateway(msg)) => msg should include("disallowed address")
        case other                              => fail(s"Expected BadGateway (blocked), got: $other")
      }
    }

    "reject the GCP metadata address (169.254.169.254)" in {
      cleanDb()
      val result = await(service.createImageUrl("SSRF metadata", "http://169.254.169.254/computeMetadata/v1/", user))
      result match {
        case Left(ServiceError.BadGateway(msg)) => msg should include("disallowed address")
        case other                              => fail(s"Expected BadGateway (blocked), got: $other")
      }
    }

    "reject a non-http(s) scheme before resolving the host" in {
      cleanDb()
      val result = await(service.createImageUrl("SSRF scheme", "file:///etc/passwd", user))
      result match {
        case Left(ServiceError.BadGateway(msg)) => msg should include("scheme")
        case other                              => fail(s"Expected BadGateway (blocked), got: $other")
      }
    }
  }

  "DataSourceService.refresh (Image)" should {

    "re-read the stored file for an upload-created image source" in {
      cleanDb()
      val bytes = validPngBytes()
      val src   = await(service.createImageUpload("Refreshable", bytes, "photo.png", user)).toOption.get

      val result = await(service.refresh(src.id, None, user))
      result.isRight shouldBe true
      val schema = await(StoredColumns.of(dataSourceRepo, src.id)(system.dispatcher))
    }

    "re-fetch the URL for a URL-created image source and overwrite the stored file" in {
      cleanDb()
      val src = await(service.createImageUrl("URL Refreshable", urlFor("photo.png"), user)).toOption.get
        .asInstanceOf[ImageSource]

      val result = await(service.refresh(src.id, None, user))
      result.isRight shouldBe true
      val storedBytes = await(fileSystem.read(src.config.path))
      storedBytes shouldBe validPngBytes()
    }
  }

  "DataSourceService.delete (Image)" should {

    "remove the data source record and the stored file" in {
      cleanDb()
      val bytes = validPngBytes()
      val src   = await(service.createImageUpload("Deletable", bytes, "photo.png", user)).toOption.get
        .asInstanceOf[ImageSource]

      val result = await(service.delete(src.id, user))
      result.isRight shouldBe true
      await(fileSystem.exists(src.config.path)) shouldBe false
    }
  }

  "DataSourceService.update (Image)" should {

    "rename an image source without throwing (regression: DataSourceService.update's closed match)" in {
      cleanDb()
      val bytes = validPngBytes()
      val src   = await(service.createImageUpload("Original Name", bytes, "photo.png", user)).toOption.get

      val result = await(service.update(src.id, UpdateDataSourceRequest(Some("Renamed")), user))
      result.isRight shouldBe true
      result.toOption.get.name shouldBe "Renamed"
    }
  }
}
