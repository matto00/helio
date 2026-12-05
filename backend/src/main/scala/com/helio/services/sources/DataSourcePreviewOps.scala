package com.helio.services.sources

import com.helio.services.ServiceError
import com.helio.domain.engine.SchemaInferenceEngine
import com.helio.api.protocols.sources.{CsvPreviewResponse, InferredFieldResponse, InferredSchemaResponse, StaticColumnPayload}
import com.helio.domain.model._
import SourceConfigParsing._
import spray.json._

import scala.concurrent.Future

private[sources] trait DataSourcePreviewOps { self: DataSourceService =>

  def preview(sourceId: DataSourceId, limit: Int, user: AuthenticatedUser): Future[Either[ServiceError, CsvPreviewResponse]] = {
    val clampedLimit = math.max(1, math.min(500, limit))
    dataSourceRepo.findByIdOwned(sourceId, user).flatMap {
      case None =>
        Future.successful(Left(ServiceError.NotFound("Data source not found")))
      case Some(s: DatasetSource) =>
        previewStatic(s).map(Right(_))
      case Some(c: CsvSource) =>
        previewCsv(c, clampedLimit)
      case Some(_) =>
        Future.successful(Left(ServiceError.BadRequest("preview is only supported for csv and static sources")))
    }
  }

  // HEL-1074: swapped off `readRawConfig`/`config` onto `dataset_rows` (Decision 9) -- `config`
  // is cleared to `{}` for every migrated `dataset`-kind source.
  private def previewStatic(source: DatasetSource): Future[CsvPreviewResponse] =
    dataSourceRepo.readDatasetRows(source.id).map {
      case None => CsvPreviewResponse(Vector.empty, Vector.empty)
      case Some(obj) =>
        val headers = obj.fields.get("columns")
          .map(_.convertTo[Vector[StaticColumnPayload]].map(_.name))
          .getOrElse(Vector.empty)
        val rows = obj.fields.get("rows")
          .map(_.convertTo[Vector[Vector[JsValue]]].map(_.map {
            case JsString(s)  => s
            case JsNumber(n)  => n.toString
            case JsBoolean(b) => b.toString
            case JsNull       => ""
            case other        => other.compactPrint
          }))
          .getOrElse(Vector.empty)
        CsvPreviewResponse(headers, rows)
    }

  private def previewCsv(source: CsvSource, limit: Int): Future[Either[ServiceError, CsvPreviewResponse]] =
    if (source.config.path.isEmpty)
      Future.successful(Left(ServiceError.InternalError("Source config is missing path")))
    else
      fileSystem.read(source.config.path).map { bytes =>
        CsvLimits.violation(bytes) match {
          case Some(msg) => Left(ServiceError.PayloadTooLarge(msg)): Either[ServiceError, CsvPreviewResponse]
          case None =>
            val (headers, rows) = SchemaInferenceEngine.parseCsvRowsBytes(bytes, maxRows = limit)
            Right(CsvPreviewResponse(headers, rows))
        }
      }.recover {
        case _: java.nio.file.NoSuchFileException =>
          Left(ServiceError.NotFound("Data file not found; the source may need to be re-uploaded"))
        case _ =>
          Left(ServiceError.InternalError("Failed to read data file"))
      }

  /** Schema inference from a raw CSV byte array. The route layer is
   *  responsible for unmarshalling the multipart form. */
  def infer(bytes: Array[Byte]): Either[ServiceError, InferredSchemaResponse] =
    CsvLimits.violation(bytes) match {
      case Some(msg) => Left(ServiceError.PayloadTooLarge(msg))
      case None      => inferWithinLimits(bytes)
    }

  private def inferWithinLimits(bytes: Array[Byte]): Either[ServiceError, InferredSchemaResponse] =
    if (!DataSourceCsvSupport.isValidUtf8(bytes))
      Left(ServiceError.BadRequest("File must be UTF-8 encoded"))
    else {
      val schema = SchemaInferenceEngine.fromCsvBytes(bytes)
      val fields = schema.fields.map(f =>
        InferredFieldResponse(f.name, f.displayName, DataFieldType.asString(f.dataType), f.nullable)
      ).toVector
      Right(InferredSchemaResponse(fields))
    }
}
