package com.helio.domain.engine

import com.helio.domain.connectors.{ClaimBudget, JsonValueScan, RestRowEstimate, RowsHold, RowsUnit, SourceRowsPool, SqlReadCaps, WeightedReadPool}
import com.helio.domain.model.{BigQuerySource, GcsSource, S3Source, SnowflakeSource, CsvSource, DataSource, DatasetSource, PdfSource, RestSource, SqlSource, TextSource, WebhookSource}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.services.sources.{CsvLimits, WebhookPayloadReader}
import PipelineRowJson.{Row, parseStaticRows}
import org.apache.pekko.util.ByteString
import spray.json.{JsArray, JsObject, JsString, JsonParser, ParserInput}

import scala.concurrent.Future

/** HEL-1987 D2: the raw input of a CSV, text, PDF or dataset load, read BEFORE the unit's claim (so a waiting unit holds nothing). */
sealed trait PreRead
object PreRead {
  /** The bytes of a CSV, text or PDF source. */
  final case class Bytes(bytes: Array[Byte]) extends PreRead
  /** The `{columns, rows}` object of a dataset source (`None`: the source row is gone). */
  final case class DatasetRows(obj: Option[JsObject]) extends PreRead
  /** HEL-604: the stored deliveries of a webhook source, each the compact JSON array of its rows, oldest first. */
  final case class WebhookRows(deliveries: Vector[String]) extends PreRead
}

/** The pre-read / claim / parse split of the file and dataset kinds (design D2, D4, D12.3) and the claim of every kind's load. */
private[engine] trait EnginePreReadOps { this: InProcessPipelineEngine =>

  private def stats = SourceReadStats(truncated = false, availableRowCount = None)

  private def fetchBytes(label: String, urlKind: String, name: String, id: String, path: String, sourceUrl: Option[String]): Future[PreRead] =
    sourceUrl match {
      case Some(url) =>
        // HEL-862 / HEL-881: the engine-level re-fetch is the only thing that keeps a scheduled run from serving the original snapshot forever.
        urlFetch(urlKind, url).flatMap {
          case Left(err)    => Future.failed(new IllegalArgumentException(s"$label data source '$name' (id=$id): $err"))
          case Right(bytes) => Future.successful(PreRead.Bytes(bytes))
        }
      case None =>
        if (path.isEmpty) Future.failed(new IllegalArgumentException(s"$label data source '$name' (id=$id) is missing required config key 'path'"))
        else fileSystem.read(path).map(PreRead.Bytes(_))
    }

  /** The raw read of a CSV, text, PDF or dataset source; `None` for every other kind (REST and SQL claim inside their driver, an image is exempt). */
  def preRead(ds: DataSource, dataSourceRepo: DataSourceRepository): Future[Option[PreRead]] = ds match {
    case s: DatasetSource => dataSourceRepo.readDatasetRows(s.id).map(o => Some(PreRead.DatasetRows(o)))
    case w: WebhookSource => dataSourceRepo.readWebhookRows(w.id).map(t => Some(PreRead.WebhookRows(t)))
    case c: CsvSource     => fetchBytes("CSV", "csv", c.name, c.id.value, c.config.path, c.config.sourceUrl).map(Some(_))
    case t: TextSource    => fetchBytes("Text", "text", t.name, t.id.value, t.config.path, t.config.sourceUrl).map(Some(_))
    case p: PdfSource     => fetchBytes("PDF", "pdf", p.name, p.id.value, p.config.path, p.config.sourceUrl).map(Some(_))
    case _                => Future.successful(None)
  }

  /** The kept-rows claim of a pre-read source. CSV: the three-term estimator on `CsvLimits.scan` counts (a file over the CSV limits claims nothing:
   *  it is refused by its own limit message). Text: one row of three cells. PDF: one row of six cells until the pages are known (then trued up).
   *  Dataset: `restRowBytes` on its row arrays. */
  private[engine] def preReadClaim(ds: DataSource, pre: PreRead): Long = (ds, pre) match {
    case (_: CsvSource, PreRead.Bytes(b)) =>
      if (CsvLimits.violation(b).isDefined) 0L else { val s = CsvLimits.scan(b); SourceReadLimits.csvClaimBytes(s.rows, s.cells, b.length.toLong) }
    case (_: TextSource, PreRead.Bytes(b)) => SourceReadLimits.csvClaimBytes(1L, 3L, b.length.toLong)
    case (_: PdfSource, PreRead.Bytes(b))  => SourceReadLimits.csvClaimBytes(1L, 6L, b.length.toLong)
    case (_, PreRead.DatasetRows(Some(obj))) =>
      obj.fields.get("rows") match {
        case Some(JsArray(rows)) => RestRowEstimate.bytes(rows)
        case _                   => 0L
      }
    // HEL-604: from an allocation-free scan of the stored text, before it is parsed: the parsed tree plus the rows kept from it (the scan
    // counts no rows, so the value count stands in for them, which only over-states).
    case (_, PreRead.WebhookRows(deliveries)) =>
      deliveries.map { text =>
        val bytes = ByteString(text)
        val n     = JsonValueScan.scanWide(bytes, Long.MaxValue / 4)
        SourceReadLimits.estimateParseBytes(n.values, n.keys, bytes.length.toLong, n.width) +
          SourceReadLimits.restRowBytes(n.values, n.values, n.keys, bytes.length.toLong)
      }.sum
    case _ => 0L
  }

  /** The claim a root of any kind brings to its run's group claim: the pre-read estimate, or what its driver would claim for itself. */
  def rootClaim(ds: DataSource, pre: Option[PreRead]): Long = (ds, pre) match {
    case (_, Some(p)) => preReadClaim(ds, p)
    case (r: RestSource, _) => SourceReadLimits.rowCap(r).fold(_ => 0L, SourceReadLimits.restClaimBytes)
    case (s: SqlSource, _) =>
      SourceReadLimits.rowCap(s).fold(_ => 0L, cap => SourceReadLimits.sqlClaimBytes(cap + 1, SqlReadCaps.default.driverReserve(s.config.dialect)))
    // HEL-527: a BigQuery read keeps up to cap + 1 rows, claimed at the REST per-row rate, never past its own limit (the driver's `bigQueryClaimBytes`).
    case (b: BigQuerySource, _) => SourceReadLimits.rowCap(b).fold(_ => 0L, cap => SourceReadLimits.bigQueryClaimBytes(cap + 1))
    // HEL-564: a `gcs` read keeps up to cap + 1 rows, claimed at the same rate (the driver's `objectClaimBytes`).
    case (g: GcsSource, _) => SourceReadLimits.rowCap(g).fold(_ => 0L, cap => SourceReadLimits.objectClaimBytes(cap + 1))
    // HEL-568: an `s3` read claims exactly as a `gcs` one does.
    case (x: S3Source, _)  => SourceReadLimits.rowCap(x).fold(_ => 0L, cap => SourceReadLimits.objectClaimBytes(cap + 1))
    // HEL-542: a Snowflake read claims as a BigQuery one does (the driver's own claim).
    case (s: SnowflakeSource, _) => SourceReadLimits.rowCap(s).fold(_ => 0L, cap => SourceReadLimits.bigQueryClaimBytes(cap + 1))
    case _ => 0L
  }

  private def parsePre(ds: DataSource, pre: PreRead): Future[(Seq[Row], SourceReadStats)] = (ds, pre) match {
    case (_: DatasetSource, PreRead.DatasetRows(None))      => Future.successful((Seq.empty, stats))
    case (_: DatasetSource, PreRead.DatasetRows(Some(obj))) =>
      // HEL-2212 D5: declared columns that share a hash code are refused before any row map is built from them.
      val declared = obj.fields.get("columns").collect { case JsArray(cs) => cs.collect { case c: JsObject => c.fields.get("name") }.flatten }.getOrElse(Vector.empty)
      if (SourceReadLimits.tooManySameHash(declared.collect { case JsString(n) => n }))
        Future.failed(new SourceReadLimitException(SourceReadLimits.forSource(ds.name, SourceReadLimits.HeaderSameHashMessage)))
      else Future.successful((parseStaticRows(obj), stats))
    case (w: WebhookSource, PreRead.WebhookRows(deliveries)) =>
      // The stored text is read with the settings ingest checked it against (`WebhookPayloadReader.StoredParserSettings`), never the defaults.
      val rows = deliveries.flatMap(text => JsonParser(ParserInput(text), WebhookPayloadReader.StoredParserSettings) match {
        case JsArray(elements) => elements
        case _                 => Vector.empty
      })
      flattenedRows(w.name, rows).map(r => (r, stats))
    case (c: CsvSource, PreRead.Bytes(b))                   => csvRowsWithinLimits(c, b)
    case (t: TextSource, PreRead.Bytes(b))                  => Future.successful((loadTextRowFromBytes(t.config.path, b), stats))
    case (p: PdfSource, PreRead.Bytes(b))                   => loadPdfRowsFromBytes(p, b).map(rows => (rows, stats))
    case _ => Future.failed(new IllegalArgumentException("Unexpected pre-read input for source " + ds.name))
  }

  /** Claims (waiting only while the unit holds nothing), charges the estimate and parses. A refusal is a busy `SourceReadLimitException`. */
  private[engine] def loadPreRead(ds: DataSource, pre: PreRead, hold: RowsHold): Future[(Seq[Row], SourceReadStats)] = {
    val est = preReadClaim(ds, pre)
    RowsUnit.run(hold, est, pool = rowsPool) { acct =>
      if (!acct.charge(est)) Future.successful(Left(SourceReadLimits.SourceRowsBusyMessage))
      else parsePre(ds, pre).map {
        case (rows, st) =>
          // PDF: the page count and text are known only now; true up the claim to the pages' estimate (non-waiting, may refuse busy).
          val actual = ds match {
            case _: PdfSource => SourceReadLimits.csvClaimBytes(rows.size.toLong, rows.size * 6L, 0L) + 2L * rows.map(r => r.get("characterCount").collect { case n: Int => n.toLong }.getOrElse(0L)).sum
            case _            => 0L
          }
          if (actual > est && !acct.charge(actual - est)) Left(SourceReadLimits.SourceRowsBusyMessage) else Right((rows, st))
      }
    }.flatMap {
      case Right(v)  => Future.successful(v)
      case Left(msg) => Future.failed(new SourceReadLimitException(SourceReadLimits.forSource(ds.name, msg), busy = true))
    }
  }

  /** A run's rows unit: the group claim for every root's rows (D4). File/dataset roots are charged first so a capped group is deterministic. */
  def groupClaim(claims: Seq[Long]): Long = math.min(claims.sum, rowsPool.capacity)

  /** The pool a run's and a node's units claim from: the instance's shared pool; a spec overrides it with an injected one. */
  protected[engine] def rowsPool: WeightedReadPool = if (rowsPoolOverride != null) rowsPoolOverride else SourceRowsPool.shared

  def newRunHold(budget: ClaimBudget, group: Boolean = false): RowsHold = new RowsHold(rowsPool, budget, group)
}
