package com.helio.infrastructure.persistence.sources

import com.helio.domain.model._
import spray.json._

/** HEL-2330: which settings of a source shape the columns a read finds. A new kind or setting shapes them unless it is listed, so a
 *  forgotten entry refuses a late read too often, never too seldom. */
object ColumnSettings {

  /** `gcs` and `s3` list nothing: their columns come from exactly the rows up to `rowCap`. */
  def notShaping(source: DataSource): Set[String] = source match {
    case _: RestSource                          => Set("pagination", "rateLimit", "rowCap", "maxResponseBytes")
    case _: SqlSource                           => Set("rowCap", "tlsMode")
    case _: BigQuerySource | _: SnowflakeSource => Set("rowCap")
    case _                                      => Set.empty
  }

  def shapes(source: DataSource, key: String): Boolean = !notShaping(source)(key)

  /** Whether two config JSON texts of one source agree on every setting that shapes the columns. */
  def same(source: DataSource, readWith: String, current: String): Boolean = {
    def shaping(config: String): Map[String, JsValue] = StoredJson.parse(config).asJsObject.fields -- notShaping(source)
    shaping(readWith) == shaping(current)
  }
}
