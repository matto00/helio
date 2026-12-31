package com.helio.services.sources

import com.helio.services.ServiceError
import com.helio.domain.engine.SchemaField
import com.helio.api.http.RequestValidation
import com.helio.domain.model._
import com.helio.infrastructure.storage.FileSystem
import SourceConfigParsing._
import spray.json._

import java.time.Instant
import java.util.UUID
import scala.concurrent.Future

private[sources] trait DataSourceBinaryCreateOps { self: DataSourceService =>

  /** Upload path: `filename` is the original uploaded file's name (used only
   *  to determine + validate the extension; the stored `path`'s basename is
   *  what's reported as the `filename` field value at pipeline-run time). */
  def createPdfUpload(
      name: String,
      bytes: Array[Byte],
      filename: String,
      user: AuthenticatedUser,
      tag: Option[String] = None
  ): Future[Either[ServiceError, DataSource]] =
    ingestPdf(name, filename, bytes, sourceUrl = None, user, tag)

  /** URL path: fetches the URL's raw bytes via `ContentSourceSupport.fetchUrl`
   *  and stores them exactly like an upload (`config.sourceUrl` set so
   *  refresh re-fetches instead of re-reading). */
  def createPdfUrl(name: String, url: String, user: AuthenticatedUser, tag: Option[String] = None): Future[Either[ServiceError, DataSource]] =
    ContentSourceSupport.fetchUrl(url, resolveHost, isBlocked).flatMap {
      case Left(err) =>
        Future.successful(Left(ServiceError.BadGateway(err)))
      case Right(bytes) =>
        ingestPdf(name, ContentSourceSupport.filenameFromUrl(url), bytes, sourceUrl = Some(url), user, tag)
    }

  /** The PDF connector's inferred field list: the shared `{content,
   *  filename, sizeBytes}` triple from `ContentSourceSupport.metadataFields`
   *  (untouched signature — see design.md's rebase-surface rationale) plus
   *  the PDF-specific `pageNumber`/`pageCount`/`characterCount` fields
   *  appended at this connector layer. */
  private[sources] def pdfFields(filename: String, sizeBytes: Long): Vector[DataField] =
    ContentSourceSupport.metadataFields(DataFieldType.StringBodyType, filename, sizeBytes) ++ Vector(
      DataField("pageNumber", "Page Number", DataFieldType.asString(DataFieldType.IntegerType), nullable = false),
      DataField("pageCount", "Page Count", DataFieldType.asString(DataFieldType.IntegerType), nullable = false),
      DataField("characterCount", "Character Count", DataFieldType.asString(DataFieldType.IntegerType), nullable = false)
    )

  /** Shared ingestion path for both PDF-source creation modes: extension
   *  validation, size enforcement, `PdfTextSupport.validate` (rejects
   *  corrupt/encrypted PDFs at ingest without doing a full text walk),
   *  `FileSystem` write at `pdf/<sourceId>.pdf`, and `inferred_schema` upsert
   *  via [[pdfFields]]. */
  private def ingestPdf(
      name: String,
      filename: String,
      bytes: Array[Byte],
      sourceUrl: Option[String],
      user: AuthenticatedUser,
      tag: Option[String] = None
  ): Future[Either[ServiceError, DataSource]] =
    if (name.trim.isEmpty)
      Future.successful(Left(ServiceError.BadRequest("name is required")))
    else RequestValidation.validateTag(tag) match {
      case Left(msg) => Future.successful(Left(ServiceError.BadRequest(msg)))
      case Right(validTag) =>
      ContentSourceSupport.validateExtension(filename, ContentSourceSupport.PdfExtensions) match {
        case Left(msg) =>
          Future.successful(Left(ServiceError.BadRequest(msg)))
        case Right(ext) =>
          if (bytes.length.toLong > pdfMaxBytes)
            Future.successful(Left(ServiceError.PayloadTooLarge(s"File exceeds the maximum allowed size of $pdfMaxBytes bytes")))
          else
            PdfTextSupport.validate(bytes) match {
              case Left(msg) =>
                Future.successful(Left(ServiceError.BadRequest(msg)))
              case Right(_) =>
                val now      = Instant.now()
                val sourceId = DataSourceId(UUID.randomUUID().toString)
                val filePath = s"pdf/${sourceId.value}.$ext"
                val source = PdfSource(
                  id        = sourceId,
                  name      = name.trim,
                  ownerId   = user.id,
                  createdAt = now,
                  updatedAt = now,
                  config    = PdfSourceConfig(filePath, sourceUrl),
                  tag       = validTag
                )
                compensatingFileCreate(sourceId, filePath, user, "DataSourceService.createPdf") {
                  fileSystem.write(filePath, bytes).flatMap { _ =>
                  dataSourceRepo.insert(source, user).flatMap { ds =>
                    val fields = pdfFields(filename, bytes.length.toLong).map(f => SchemaField(f.name, f.dataType))
                    dataSourceRepo.upsertInferredSchema(ds, fields, now, user).map { write =>
                      audit("data_source.create", Some(ds.id.value), user)
                      Right(ColumnReadAnswer.created(write, ds))
                    }
                  }
                }
                }
            }
      }
    }

  /** Upload path: `filename` is the original uploaded file's name (used only
   *  to determine + validate the extension; the stored `path`'s basename is
   *  what's reported as the `filename` field value at pipeline-run time). */
  def createImageUpload(
      name: String,
      bytes: Array[Byte],
      filename: String,
      user: AuthenticatedUser,
      tag: Option[String] = None
  ): Future[Either[ServiceError, DataSource]] =
    ingestImage(name, filename, bytes, sourceUrl = None, user, tag)

  /** URL path: fetches the URL's raw bytes via `ContentSourceSupport.fetchUrl`
   *  and stores them exactly like an upload (`config.sourceUrl` set so
   *  refresh re-fetches instead of re-reading). */
  def createImageUrl(name: String, url: String, user: AuthenticatedUser, tag: Option[String] = None): Future[Either[ServiceError, DataSource]] =
    ContentSourceSupport.fetchUrl(url, resolveHost, isBlocked).flatMap {
      case Left(err) =>
        Future.successful(Left(ServiceError.BadGateway(err)))
      case Right(bytes) =>
        ingestImage(name, ContentSourceSupport.filenameFromUrl(url), bytes, sourceUrl = Some(url), user, tag)
    }

  /** Shared ingestion path for both image-source creation modes: extension
   *  validation, size enforcement, dimensions/MIME derivation via
   *  `ImageSourceSupport.dimensionsAndMime`, `FileSystem` write at
   *  `image/<sourceId>.<ext>`, and `inferred_schema` upsert via
   *  `ContentSourceSupport.metadataFields(BinaryRefType, ...)` plus
   *  `width`/`height`/`mimeType` appended locally (image-specific, not part
   *  of the generic content contract). */
  private def ingestImage(
      name: String,
      filename: String,
      bytes: Array[Byte],
      sourceUrl: Option[String],
      user: AuthenticatedUser,
      tag: Option[String] = None
  ): Future[Either[ServiceError, DataSource]] =
    if (name.trim.isEmpty)
      Future.successful(Left(ServiceError.BadRequest("name is required")))
    else RequestValidation.validateTag(tag) match {
      case Left(msg) => Future.successful(Left(ServiceError.BadRequest(msg)))
      case Right(validTag) =>
      ContentSourceSupport.validateExtension(filename, ContentSourceSupport.ImageExtensions) match {
        case Left(msg) =>
          Future.successful(Left(ServiceError.BadRequest(msg)))
        case Right(ext) =>
          if (bytes.length.toLong > imageMaxBytes)
            Future.successful(Left(ServiceError.PayloadTooLarge(s"File exceeds the maximum allowed size of $imageMaxBytes bytes")))
          else
            ImageSourceSupport.dimensionsAndMime(bytes, filename) match {
              case Left(msg) =>
                Future.successful(Left(ServiceError.BadRequest(msg)))
              case Right((width, height, mimeType)) =>
                val now      = Instant.now()
                val sourceId = DataSourceId(UUID.randomUUID().toString)
                val filePath = s"image/${sourceId.value}.$ext"
                val source = ImageSource(
                  id        = sourceId,
                  name      = name.trim,
                  ownerId   = user.id,
                  createdAt = now,
                  updatedAt = now,
                  config    = ImageSourceConfig(filePath, sourceUrl),
                  tag       = validTag
                )
                compensatingFileCreate(sourceId, filePath, user, "DataSourceService.createImage") {
                  fileSystem.write(filePath, bytes).flatMap { _ =>
                  dataSourceRepo.insert(source, user).flatMap { ds =>
                    val fields = (ContentSourceSupport.metadataFields(DataFieldType.BinaryRefType, filename, bytes.length.toLong) ++
                      Vector(
                        DataField("width", "Width", DataFieldType.asString(DataFieldType.IntegerType), nullable = false),
                        DataField("height", "Height", DataFieldType.asString(DataFieldType.IntegerType), nullable = false),
                        DataField("mimeType", "MIME Type", DataFieldType.asString(DataFieldType.StringType), nullable = false)
                      )).map(f => SchemaField(f.name, f.dataType))
                    dataSourceRepo.upsertInferredSchema(ds, fields, now, user).map { write =>
                      audit("data_source.create", Some(ds.id.value), user)
                      Right(ColumnReadAnswer.created(write, ds))
                    }
                  }
                }
                }
            }
      }
    }
}
