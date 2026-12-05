package com.helio.domain.engine

import com.helio.domain.connectors.{ConnectorResolveContext, SqlConnectorDriver}
import com.helio.domain.connectors.PagingCheck
import com.helio.domain.model.{PagingObservation, PagingSink, CsvSource, DataSource, DatasetSource, ImageSource, PdfSource, RestSource, SqlSource, TextSource}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import PipelineRowJson.{Row, parseStaticRows}
import spray.json.JsObject
import java.time.Instant
import scala.concurrent.Future

private[engine] trait EngineSourceLoadOps { this: InProcessPipelineEngine =>

  /** Load the initial rows for a pipeline's source data source, discarding the read stats.
   *  Kept with an unchanged signature (design D5) — ~20 test call sites and one internal
   *  re-entry rely on it. */
  def loadRows(ds: DataSource, dataSourceRepo: DataSourceRepository): Future[Seq[Row]] =
    loadRowsWithStats(ds, dataSourceRepo).map(_._1)

  /** Load the initial rows for a pipeline's source data source, plus whether the read was
   *  truncated by `SourceReadLimits.rowCap` and the true total when known (HEL-861, design D5). Static /
   *  CSV / text / PDF / image are uncapped and always report `SourceReadStats(false, None)`. */
  def loadRowsWithStats(ds: DataSource, dataSourceRepo: DataSourceRepository, pagingSink: PagingSink = PagingSink.discard): Future[(Seq[Row], SourceReadStats)] = ds match {
    case s: DatasetSource =>
      // HEL-1074: swapped off `readRawConfig`/`config` onto `dataset_rows` (Decision 9) --
      // `config` is cleared to `{}` for every migrated `dataset`-kind source.
      dataSourceRepo.readDatasetRows(s.id).map {
        case None      => (Seq.empty, SourceReadStats(truncated = false, availableRowCount = None))
        case Some(obj) => (parseStaticRows(obj), SourceReadStats(truncated = false, availableRowCount = None))
      }
    case c: CsvSource =>
      c.config.sourceUrl match {
        case Some(url) =>
          // HEL-862 design.md Decision 4: the load-bearing branch for AC3 — a
          // scheduled run never calls DataSourceService.refreshCsv, so this
          // engine-level re-fetch is the only thing that keeps a scheduled
          // run from serving the original snapshot forever.
          urlFetch("csv", url).flatMap {
            case Left(err) =>
              Future.failed(
                new IllegalArgumentException(
                  "CSV data source '" + c.name + "' (id=" + c.id.value + "): " + err
                )
              )
            case Right(bytes) =>
              csvRowsWithinLimits(c, bytes)
          }
        case None =>
          if (c.config.path.isEmpty)
            Future.failed(
              new IllegalArgumentException(
                "CSV data source '" + c.name + "' (id=" + c.id.value +
                  ") is missing required config key 'path'"
              )
            )
          else fileSystem.read(c.config.path).flatMap(bytes => csvRowsWithinLimits(c, bytes))
      }
    case t: TextSource =>
      t.config.sourceUrl match {
        case Some(url) =>
          // HEL-881 design.md Decision 1/2: mirrors the CSV branch above — a
          // scheduled/manual/preview run never calls
          // DataSourceService.refreshText, so this engine-level re-fetch is
          // the only thing that keeps a run from serving the snapshot
          // captured at creation time forever.
          urlFetch("text", url).flatMap {
            case Left(err) =>
              Future.failed(
                new IllegalArgumentException(
                  "Text data source '" + t.name + "' (id=" + t.id.value + "): " + err
                )
              )
            case Right(bytes) =>
              Future.successful((loadTextRowFromBytes(t.config.path, bytes), SourceReadStats(truncated = false, availableRowCount = None)))
          }
        case None =>
          if (t.config.path.isEmpty)
            Future.failed(
              new IllegalArgumentException(
                "Text data source '" + t.name + "' (id=" + t.id.value +
                  ") is missing required config key 'path'"
              )
            )
          else fileSystem.read(t.config.path).map(bytes => (loadTextRowFromBytes(t.config.path, bytes), SourceReadStats(truncated = false, availableRowCount = None)))
      }
    case p: PdfSource =>
      p.config.sourceUrl match {
        case Some(url) =>
          // HEL-881 design.md Decision 1/2: same shared seam as text/CSV.
          urlFetch("pdf", url).flatMap {
            case Left(err) =>
              Future.failed(
                new IllegalArgumentException(
                  "PDF data source '" + p.name + "' (id=" + p.id.value + "): " + err
                )
              )
            case Right(bytes) =>
              loadPdfRowsFromBytes(p, bytes).map(rows => (rows, SourceReadStats(truncated = false, availableRowCount = None)))
          }
        case None =>
          if (p.config.path.isEmpty)
            Future.failed(
              new IllegalArgumentException(
                "PDF data source '" + p.name + "' (id=" + p.id.value +
                  ") is missing required config key 'path'"
              )
            )
          else fileSystem.read(p.config.path).flatMap(loadPdfRowsFromBytes(p, _)).map(rows => (rows, SourceReadStats(truncated = false, availableRowCount = None)))
      }
    case i: ImageSource =>
      i.config.sourceUrl match {
        case Some(url) =>
          // HEL-881 design.md Decision 4: unlike text/pdf, an image row
          // references its bytes by `storageKey` (= `config.path`) rather
          // than carrying them inline — an in-memory-only re-fetch would
          // refresh width/height/mimeType while the rendered image stayed
          // old, a metadata/content mismatch in the same silent-wrong-answer
          // class as the bug under repair. So the fetched bytes are written
          // back to `config.path` (atomically, via `LocalFileSystem.write`)
          // BEFORE the row is built, matching what `refreshImage` already
          // does on a manual refresh.
          urlFetch("image", url).flatMap {
            case Left(err) =>
              Future.failed(
                new IllegalArgumentException(
                  "Image data source '" + i.name + "' (id=" + i.id.value + "): " + err
                )
              )
            case Right(bytes) =>
              fileSystem.write(i.config.path, bytes).flatMap { _ =>
                loadImageRowFromBytes(i.config.path, bytes) match {
                  case Right(row) => Future.successful((row, SourceReadStats(truncated = false, availableRowCount = None)))
                  case Left(msg)  => Future.failed(new IllegalArgumentException(msg))
                }
              }
          }
        case None =>
          if (i.config.path.isEmpty)
            Future.failed(
              new IllegalArgumentException(
                "Image data source '" + i.name + "' (id=" + i.id.value +
                  ") is missing required config key 'path'"
              )
            )
          else
            fileSystem.read(i.config.path).flatMap { bytes =>
              loadImageRowFromBytes(i.config.path, bytes) match {
                case Right(row) => Future.successful((row, SourceReadStats(truncated = false, availableRowCount = None)))
                case Left(msg)  => Future.failed(new IllegalArgumentException(msg))
              }
            }
      }
    case r: RestSource =>
      if (connector == null)
        Future.failed(
          new IllegalArgumentException(
            "REST data source '" + r.name + "' (id=" + r.id.value +
              ") cannot be executed: no RestApiConnectorDriver was configured for this pipeline engine"
          )
        )
      else
        withRowCap(r) { cap => connector.fetch(r.config, cap, ConnectorResolveContext.Internal).flatMap {
          case Left(err)      => Future.failed(if (SourceReadLimits.isLimitError(err)) new SourceReadLimitException(SourceReadLimits.forSource(r.name, err), busy = SourceReadLimits.isBusyError(err)) else new IllegalArgumentException(err))
          case Right(outcome) =>
            // HEL-1901: a conclusive read is observed (set or clear); an inconclusive one records nothing.
            outcome.pagingCheck.foreach {
              case PagingCheck.Clean         => pagingSink.record(PagingObservation(r.id, r.name, None, Instant.now()))
              case PagingCheck.Stopped(stop) => pagingSink.record(PagingObservation(r.id, r.name, Some(stop), Instant.now()))
              case PagingCheck.Inconclusive  => ()
            }
            Future.successful {
              // HEL-1015 design D1/D6: classify over the FULL `outcome.rows` batch once, then
              // pass that same set to every row -- classifying over a subset would let this
              // consumer disagree with `SchemaInferenceEngine`, which infers over the same batch.
              val mapPaths = JsonFlattener.detectMapPaths(outcome.rows.collect { case o: JsObject => o })
              (outcome.rows.map(PipelineRowJson.jsRowToRow(_, mapPaths)), SourceReadStats(outcome.truncated, outcome.availableRowCount, outcome.pagesFetched, outcome.pagingCheck, cap))
            }
        } }
    case s: SqlSource =>
      withRowCap(s) { cap => SqlConnectorDriver.fetchPooled(s, cap, sqlResolveHost, sqlIsBlocked).flatMap {
        case Left(err)      => Future.failed(new IllegalArgumentException(err))
        case Right(outcome) =>
          Future.successful {
            val mapPaths = JsonFlattener.detectMapPaths(outcome.rows.collect { case o: JsObject => o })
            (outcome.rows.map(PipelineRowJson.jsRowToRow(_, mapPaths)), SourceReadStats(outcome.truncated, outcome.availableRowCount, rowCap = cap))
          }
      } }
    case other =>
      Future.failed(
        new IllegalArgumentException(
          "Unsupported source type for in-process pipeline engine: " +
            other.kind + ". Only static, csv, text, pdf, image, rest_api, and sql are supported."
        )
      )
  }
}
