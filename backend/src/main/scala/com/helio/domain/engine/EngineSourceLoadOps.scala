package com.helio.domain.engine

import com.helio.domain.connectors.{ClaimBudget, ConnectorResolveContext, RowsHold, SqlConnectorDriver}
import com.helio.domain.connectors.PagingCheck
import com.helio.domain.model.{BigQuerySource, GcsSource, S3Source, PagingObservation, PagingSink, CsvSource, DataSource, DatasetSource, ImageSource, PdfSource, RestSource, SnowflakeSource, SqlSource, TextSource, TwitchSource, WebhookSource}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import PipelineRowJson.Row
import spray.json.{JsObject, JsValue}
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
   *  CSV / text / PDF / image are uncapped and always report `SourceReadStats(false, None)`.
   *
   *  HEL-1987 D4: `rowsHold` is the loader unit the rows are claimed in: a run's group (already claimed), a secondary's (claimed by this load), or
   *  `null` for a standalone load, which makes its own unit on the shared rows pool. `pre` is a CSV/text/PDF/dataset root's raw input already read
   *  by the run (the group claim needs it before any root starts). */
  def loadRowsWithStats(
      ds: DataSource,
      dataSourceRepo: DataSourceRepository,
      pagingSink: PagingSink = PagingSink.discard,
      rowsHold: RowsHold = null,
      pre: Option[PreRead] = None
  ): Future[(Seq[Row], SourceReadStats)] =
    // A standalone load (the sample, a preview) makes its own unit on this engine's rows pool (the injectable seam), closed when the load ends.
    if (rowsHold == null && !ds.isInstanceOf[ImageSource]) {
      val own = newRunHold(ClaimBudget.request())
      loadInUnit(ds, dataSourceRepo, pagingSink, own, pre).transform { r => own.close(); r }
    } else loadInUnit(ds, dataSourceRepo, pagingSink, rowsHold, pre)

  /** HEL-2205 D3: a connector batch to engine rows. HEL-1015 D1/D6: classify over the FULL batch once and pass that same set to every row, so this consumer
   *  agrees with `SchemaInferenceEngine`, which infers over the same batch. A batch whose nested names are over the limit fails the load as any read limit does. */
  private[engine] def flattenedRows(sourceName: String, rows: Vector[JsValue], wording: String => String = identity): Future[Vector[Row]] =
    JsonFlattener.detectMapPaths(rows.collect { case o: JsObject => o }) match {
      case Left(err)       => Future.failed(new SourceReadLimitException(SourceReadLimits.forSource(sourceName, wording(err))))
      case Right(mapPaths) => Future.successful(rows.map(PipelineRowJson.jsRowToRow(_, mapPaths)))
    }

  private def loadSql(s: SqlSource, rowsHold: RowsHold): Future[(Seq[Row], SourceReadStats)] =
    withRowCap(s) { cap => SqlConnectorDriver.fetchPooled(s, cap, sqlResolveHost, sqlIsBlocked, rowsHold = rowsHold, syncMarker = None).flatMap {
      case Left(err)      => Future.failed(new IllegalArgumentException(err))
      case Right(outcome) =>
        flattenedRows(s.name, outcome.rows).map(rows => (rows, SourceReadStats(outcome.truncated, outcome.availableRowCount, rowCap = cap)))
    } }

  private def loadInUnit(
      ds: DataSource,
      dataSourceRepo: DataSourceRepository,
      pagingSink: PagingSink,
      rowsHold: RowsHold,
      pre: Option[PreRead]
  ): Future[(Seq[Row], SourceReadStats)] = ds match {
    case _: DatasetSource | _: CsvSource | _: TextSource | _: PdfSource | _: WebhookSource =>
      // Pre-read while holding nothing, then claim, then parse (design D2).
      pre.fold(preRead(ds, dataSourceRepo))(p => Future.successful(Some(p))).flatMap {
        case Some(p) => loadPreRead(ds, p, rowsHold)
        case None    => Future.failed(new IllegalArgumentException("No input could be read for source " + ds.name))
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
        withRowCap(r) { cap => connector.fetchInUnit(r.config, cap, ConnectorResolveContext.Internal, rowsHold, syncMarker = None).flatMap {
          case Left(err)      => Future.failed(if (SourceReadLimits.isLimitError(err)) new SourceReadLimitException(SourceReadLimits.forSource(r.name, err), busy = SourceReadLimits.isBusyError(err)) else new IllegalArgumentException(err))
          case Right(outcome) =>
            // HEL-1901: a conclusive read is observed (set or clear); an inconclusive one records nothing.
            outcome.pagingCheck.foreach {
              case PagingCheck.Clean         => pagingSink.record(PagingObservation(r.id, r.name, None, Instant.now()))
              case PagingCheck.Stopped(stop) => pagingSink.record(PagingObservation(r.id, r.name, Some(stop), Instant.now()))
              case PagingCheck.Inconclusive  => ()
            }
            flattenedRows(r.name, outcome.rows).map(rows =>
              (rows, SourceReadStats(outcome.truncated, outcome.availableRowCount, outcome.pagesFetched, outcome.pagingCheck, cap))
            )
        } }
    case s: SqlSource if s.config.incremental =>
      pre.fold(preRead(s, dataSourceRepo))(p => Future.successful(Some(p))).flatMap {
        case Some(p) => loadPreRead(s, p, rowsHold)
        case None    => loadSql(s, rowsHold)
      }
    case s: SqlSource => loadSql(s, rowsHold)
    case b: BigQuerySource =>
      if (bigQuery == null)
        Future.failed(
          new IllegalArgumentException(
            "BigQuery data source '" + b.name + "' (id=" + b.id.value +
              ") cannot be executed: no BigQueryConnectorDriver was configured for this pipeline engine"
          )
        )
      else
        // The rows claim, then the read (`fetchInUnit` takes the claim in the run's unit), inside the source's row cap. The driver checks the
        // `bigquerySource` flag for the owner first: a refusal is a limit-style curated text, reported as is.
        withRowCap(b){ cap => bigQuery.fetchInUnit(b.config, cap, b.ownerId, rowsHold).flatMap {
          case Left(err) => Future.failed(if (SourceReadLimits.isLimitError(err)) new SourceReadLimitException(SourceReadLimits.forSource(b.name, err), busy = SourceReadLimits.isBusyError(err)) else new IllegalArgumentException(err))
          case Right(outcome) =>
            flattenedRows(b.name, outcome.rows, FileSourceMessages.ofQuery).map(rows => (rows, SourceReadStats(outcome.truncated, outcome.availableRowCount, rowCap = cap)))
        } }
    case g: GcsSource =>
      if (gcs == null)
        Future.failed(
          new IllegalArgumentException(
            "Google Cloud Storage data source '" + g.name + "' (id=" + g.id.value +
              ") cannot be executed: no GcsConnectorDriver was configured for this pipeline engine"
          )
        )
      else
        // The rows claim, then the read (`fetchInUnit` takes the claim in the run's unit), inside the source's row cap. The driver checks the
        // `gcsSource` flag for the owner first: a refusal is a limit-style curated text, reported as is.
        withRowCap(g) { cap => gcs.fetchInUnit(g.config, cap, g.ownerId, rowsHold).flatMap {
          case Left(err) => Future.failed(if (SourceReadLimits.isLimitError(err)) new SourceReadLimitException(SourceReadLimits.forSource(g.name, err), busy = SourceReadLimits.isBusyError(err)) else new IllegalArgumentException(err))
          case Right(outcome) =>
            flattenedRows(g.name, outcome.rows, FileSourceMessages.of).map(rows => (rows, SourceReadStats(outcome.truncated, outcome.availableRowCount, rowCap = cap, objectsRead = outcome.objectsRead)))
        } }
    case x: S3Source =>
      if (s3 == null)
        Future.failed(
          new IllegalArgumentException(
            "Amazon S3 data source '" + x.name + "' (id=" + x.id.value + ") cannot be executed: no S3ConnectorDriver was configured for this pipeline engine"
          )
        )
      else
        // As `gcs`: the rows claim, then the read inside the source's row cap, the driver checking the `s3Source` flag for the owner first.
        withRowCap(x) { cap => s3.fetchInUnit(x.config, cap, x.ownerId, rowsHold).flatMap {
          case Left(err) => Future.failed(if (SourceReadLimits.isLimitError(err)) new SourceReadLimitException(SourceReadLimits.forSource(x.name, err), busy = SourceReadLimits.isBusyError(err)) else new IllegalArgumentException(err))
          case Right(outcome) =>
            flattenedRows(x.name, outcome.rows, FileSourceMessages.of).map(rows => (rows, SourceReadStats(outcome.truncated, outcome.availableRowCount, rowCap = cap, objectsRead = outcome.objectsRead)))
        } }
    case tw: TwitchSource =>
      if (twitch == null)
        Future.failed(
          new IllegalArgumentException(
            "Twitch data source '" + tw.name + "' (id=" + tw.id.value + ") cannot be executed: no TwitchConnectorDriver was configured for this pipeline engine"
          )
        )
      else
        // At most 100 rows, so no rows claim. The driver checks the `twitchSource` flag for the owner first; its texts are reported as is.
        withRowCap(tw) { cap => twitch.fetchRows(tw.config, cap, tw.ownerId).flatMap {
          case Left(err) => Future.failed(if (SourceReadLimits.isLimitError(err)) new SourceReadLimitException(SourceReadLimits.forSource(tw.name, err), busy = SourceReadLimits.isBusyError(err)) else new IllegalArgumentException(err))
          case Right(outcome) =>
            flattenedRows(tw.name, outcome.rows).map(rows => (rows, SourceReadStats(outcome.truncated, outcome.availableRowCount, rowCap = cap)))
        } }
    case s: SnowflakeSource =>
      if (snowflake == null)
        Future.failed(
          new IllegalArgumentException(
            "Snowflake data source '" + s.name + "' (id=" + s.id.value + ") cannot be executed: no SnowflakeConnectorDriver was configured for this pipeline engine"
          )
        )
      else
        // As `bigquery`: the rows claim, then the read inside the source's row cap, the driver checking the `snowflakeSource` flag for the owner first.
        withRowCap(s) { cap => snowflake.fetchInUnit(s.config, cap, s.ownerId, rowsHold).flatMap {
          case Left(err) => Future.failed(if (SourceReadLimits.isLimitError(err)) new SourceReadLimitException(SourceReadLimits.forSource(s.name, err), busy = SourceReadLimits.isBusyError(err)) else new IllegalArgumentException(err))
          case Right(outcome) =>
            flattenedRows(s.name, outcome.rows, FileSourceMessages.ofQuery).map(rows => (rows, SourceReadStats(outcome.truncated, outcome.availableRowCount, rowCap = cap)))
        } }
    case other =>
      Future.failed(
        new IllegalArgumentException(
          "Unsupported source type for in-process pipeline engine: " +
            other.kind + ". Only static, csv, text, pdf, image, rest_api, sql, bigquery, gcs, s3, webhook, twitch, and snowflake are supported."
        )
      )
  }
}
