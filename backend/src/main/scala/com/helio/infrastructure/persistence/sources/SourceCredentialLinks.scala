package com.helio.infrastructure.persistence.sources

import com.helio.api.protocols.sources.{BigQueryConfigCodec, GcsConfigCodec, S3ConfigCodec, SnowflakeConfigCodec}
import com.helio.domain.model.DataSourceKind

import java.util.UUID
import scala.util.Try

/** HEL-527, generalised by HEL-564 D5: the kinds whose service-account key is a `connector_credentials` row linked from the source's stored config,
 *  and how to find that row. One map serves the same-transaction delete (`DataSourceWriteOps.delete`) and the tagged workspace teardown, so a kind
 *  added here is cleaned up on both paths and a call site never hard-codes one kind. Insertion names the row `<kind>:<sourceId>`. */
object SourceCredentialLinks {

  private val credentialIdOf: Map[String, String => String] = Map(
    DataSourceKind.BigQuery -> (raw => BigQueryConfigCodec.decode(raw).credentialId.value),
    DataSourceKind.Gcs      -> (raw => GcsConfigCodec.decode(raw).credentialId.value),
    DataSourceKind.S3       -> (raw => S3ConfigCodec.decode(raw).credentialId.value),
    DataSourceKind.Snowflake -> (raw => SnowflakeConfigCodec.decode(raw).credentialId.value)
  )

  /** The credential row id of a stored source of `kind` with config `rawConfig`; `None` for a kind with no key row or an unreadable link. */
  def credentialUuid(kind: String, rawConfig: String): Option[UUID] =
    credentialIdOf.get(kind).flatMap(f => Try(UUID.fromString(f(rawConfig))).toOption)

  /** The name of the credential row stored with a source of `kind`. */
  def credentialName(kind: String, sourceId: String): String = s"$kind:$sourceId"
}
