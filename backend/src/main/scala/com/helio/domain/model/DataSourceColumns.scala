package com.helio.domain.model

import com.helio.domain.engine.SchemaField

/** HEL-2239 D1: a source read from storage carries NO column list (`inferredSchema` is empty); a caller that uses the columns reads them separately and
 *  attaches them here. A source that a request has just written carries the written list already. */
object DataSourceColumns {

  def attach(ds: DataSource, columns: Vector[SchemaField]): DataSource = ds match {
    case s: CsvSource      => s.copy(inferredSchema = columns)
    case s: RestSource     => s.copy(inferredSchema = columns)
    case s: SqlSource      => s.copy(inferredSchema = columns)
    case s: BigQuerySource => s.copy(inferredSchema = columns)
    case s: GcsSource      => s.copy(inferredSchema = columns)
    case s: S3Source       => s.copy(inferredSchema = columns)
    case s: WebhookSource  => s.copy(inferredSchema = columns)
    case s: TwitchSource   => s.copy(inferredSchema = columns)
    case s: SnowflakeSource => s.copy(inferredSchema = columns)
    case s: DatasetSource  => s.copy(inferredSchema = columns)
    case s: TextSource     => s.copy(inferredSchema = columns)
    case s: PdfSource      => s.copy(inferredSchema = columns)
    case s: ImageSource    => s.copy(inferredSchema = columns)
  }
}
