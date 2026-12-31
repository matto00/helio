package com.helio.services.sources

import com.helio.api.protocols.sources.{BigQuerySourceConfigPayload, DataSourceProtocol, SnowflakeSourceConfigPayload}
import com.helio.domain.model._
import com.helio.services.ServiceError
import spray.json._

/** HEL-2321: the config edit of a `bigquery` or `snowflake` source, both billed per read. Only the query (or the table), Snowflake's database and
 *  schema, and the row cap can change: the project, the location, the dataset, the account, the user, the role, the warehouse and the key decide
 *  who pays and where the stored key signs in and what it may do, and an edit has no way to take a new key. */
object WarehouseSourceConfigEdit {

  private val Advice = "; create a new source"

  private val BigQueryFixed = Set("projectId", "location", "dataset", "serviceAccountKey", "clientEmail", "hasServiceAccountKey")

  /** A source that reads a query can't become one that reads a table, and the other way round: a query could read everything the key can. */
  private val BigQueryQueryKeys = ConfigMergePatch.EditKeys(Set("query", "rowCap"), BigQueryFixed + "table", Set("query"), Advice)
  private val BigQueryTableKeys = ConfigMergePatch.EditKeys(Set("table", "rowCap"), BigQueryFixed + "query", Set("table"), Advice)

  private[sources] val BigQueryEditable: Set[String]  = BigQueryQueryKeys.editable ++ BigQueryTableKeys.editable
  private[sources] val SnowflakeEditable: Set[String] = Set("query", "database", "schema", "rowCap")

  private val SnowflakeKeys = ConfigMergePatch.EditKeys(
    editable    = SnowflakeEditable,
    fixed       = Set("account", "user", "warehouse", "role", "privateKey", "authMethod", "hasPrivateKey", "keyFingerprint"),
    notNullable = Set("query"),
    fixedAdvice = Advice
  )

  /** `describe`: the columns have to be found again after the save. Only ever true for `bigquery`, whose description is free; an edit sends
   *  nothing to Snowflake. */
  final case class Planned(updated: DataSource, changed: Vector[String], describe: Boolean)

  private object Formats extends DataSourceProtocol
  private implicit val bigQueryFormat: RootJsonFormat[BigQuerySourceConfigPayload]   = Formats.bigQuerySourceConfigPayloadFormat
  private implicit val snowflakeFormat: RootJsonFormat[SnowflakeSourceConfigPayload] = Formats.snowflakeSourceConfigPayloadFormat

  /** A blank query or table is refused by its own name, not with create's "either a query, or a dataset and a table". */
  private def blank(patch: JsObject, key: String): Boolean = patch.fields.get(key).exists {
    case JsString(s) => s.trim.isEmpty
    case _           => false
  }

  def bigQuery(source: BigQuerySource, newName: String, patch: JsObject): Either[ServiceError, Planned] = {
    val stored  = source.config
    val inQuery = stored.query.exists(_.trim.nonEmpty)
    val keys    = if (inQuery) BigQueryQueryKeys else BigQueryTableKeys
    val target  = if (inQuery) "query" else "table"
    ObjectSourceConfigEdit[BigQuerySourceConfigPayload, BigQuerySourceConfig](patch, keys, stored, BigQuerySourceConfigPayload.fromDomain,
      p => if (blank(patch, target)) Left(s"$target is required") else SourceConfigValidation.bigQuery(p),
      _.copy(credentialId = stored.credentialId, clientEmail = stored.clientEmail)).map { case (config, changed) =>
      // Named, not changed: saving the same query again really looks again, after a busy or slow BigQuery.
      Planned(source.copy(name = newName, config = config), changed, describe = patch.fields.contains(target))
    }
  }

  def snowflake(source: SnowflakeSource, newName: String, patch: JsObject): Either[ServiceError, Planned] = {
    val stored = source.config
    ObjectSourceConfigEdit[SnowflakeSourceConfigPayload, SnowflakeSourceConfig](patch, SnowflakeKeys, stored, SnowflakeSourceConfigPayload.fromDomain,
      SourceConfigValidation.snowflake(_, Right(())).map(_._1),
      _.copy(credentialId = stored.credentialId, keyFingerprint = stored.keyFingerprint)).map { case (config, changed) =>
      Planned(source.copy(name = newName, config = config), changed, describe = false)
    }
  }
}
