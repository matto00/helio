package com.helio.api.protocols.sources

import com.helio.domain.connectors.ObjectRefreshMode
import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.{ConnectorCredentialId, S3SourceConfig}
import com.helio.services.auth.{HasSecrets, SecretField}
import spray.json._

import scala.util.Try

/** HEL-568: the `s3` source's config wire shape, for create requests and for every response.
 *
 *  `accessKeyId` and `secretAccessKey` are WRITE-ONLY: read on create (and infer and test) and never returned. A response carries `hasAccessKey: true`
 *  instead; `credentialId` (the link to the encrypted `connector_credentials` row) is never on the wire. `rowCap` is the raw JSON value, range-checked
 *  on write exactly like a SQL source's. */
final case class S3SourceConfigPayload(
    bucket: String,
    objectKey: String,
    region: String,
    endpoint: Option[String] = None,
    format: Option[String] = None,
    rowCap: Option[JsValue] = None,
    accessKeyId: Option[String] = None,
    secretAccessKey: Option[String] = None,
    hasAccessKey: Option[Boolean] = None,
    objectMatch: Option[String] = None,
    refreshMode: Option[String] = None
)

final case class S3CreateSourceRequest(name: String, `type`: String, config: S3SourceConfigPayload)
/** The `POST /api/sources/infer` and `/test` body for an `s3` source that does not exist yet: the keys ride in the config, once. */
final case class S3InferRequest(`type`: String, config: S3SourceConfigPayload)

object S3SourceConfigPayload {

  /** The domain config of a create, once the keys are stored: the row cap range-checked, the endpoint canonical, the credential link attached. */
  def toDomainChecked(p: S3SourceConfigPayload, credentialId: ConnectorCredentialId): Either[String, S3SourceConfig] =
    SourceReadLimits.validatedRowCap(p.rowCap).map { cap =>
      S3SourceConfig(
        bucket = p.bucket.trim,
        objectKey = p.objectKey,
        region = p.region.trim,
        endpoint = p.endpoint.map(_.trim).filter(_.nonEmpty),
        format = p.format.map(_.trim).filter(_.nonEmpty),
        rowCap = cap,
        credentialId = credentialId,
        objectMatch = p.objectMatch,
        refreshMode = ObjectRefreshMode.stored(p.refreshMode)
      )
    }

  /** The shape checks that need no keys, on a placeholder-linked config. */
  def draftConfig(p: S3SourceConfigPayload): Either[String, S3SourceConfig] = toDomainChecked(p, ConnectorCredentialId(""))

  /** Response shape: never a key, always that one is stored. */
  def fromDomain(c: S3SourceConfig): S3SourceConfigPayload =
    S3SourceConfigPayload(
      bucket = c.bucket,
      objectKey = c.objectKey,
      region = c.region,
      endpoint = c.endpoint,
      format = c.format,
      rowCap = c.rowCap.map(n => JsNumber(n)),
      accessKeyId = None,
      secretAccessKey = None,
      hasAccessKey = Some(true),
      objectMatch = c.objectMatch,
      refreshMode = c.refreshMode
    )

  /** Declares both keys as secret fields: a response projection built through `SecretRedaction.redact` can never carry either, even if a future
   *  code path filled one by mistake. */
  implicit val hasSecrets: HasSecrets[S3SourceConfigPayload] = HasSecrets(
    Set(
      SecretField[S3SourceConfigPayload](
        name = "accessKeyId",
        get = p => p.accessKeyId.filter(_.nonEmpty),
        set = (p, v) => p.copy(accessKeyId = Some(v))
      ),
      SecretField[S3SourceConfigPayload](
        name = "secretAccessKey",
        get = p => p.secretAccessKey.filter(_.nonEmpty),
        set = (p, v) => p.copy(secretAccessKey = Some(v))
      )
    )
  )
}

/** HEL-568: the stored `data_sources.config` JSON of an `s3` source: the read config and the link to its encrypted keys. */
object S3ConfigCodec {

  def encode(c: S3SourceConfig): String =
    JsObject(
      Map[String, JsValue](
        "bucket" -> JsString(c.bucket), "objectKey" -> JsString(c.objectKey), "region" -> JsString(c.region), "credentialId" -> JsString(c.credentialId.value)
      ) ++ c.endpoint.map("endpoint" -> JsString(_)) ++ c.format.map("format" -> JsString(_)) ++ c.rowCap.map("rowCap" -> JsNumber(_)) ++
        c.objectMatch.map("objectMatch" -> JsString(_)) ++ c.refreshMode.map("refreshMode" -> JsString(_))
    ).compactPrint

  /** Total: a malformed blob decodes to an empty config that fails every read with a validation message, never a failed list. */
  def decode(raw: String): S3SourceConfig = {
    val obj = Try(JsonParser(raw)).toOption.collect { case o: JsObject => o }.getOrElse(JsObject.empty)
    def s(k: String): Option[String] = obj.fields.get(k).collect { case JsString(v) => v }
    S3SourceConfig(
      bucket = s("bucket").getOrElse(""),
      objectKey = s("objectKey").getOrElse(""),
      region = s("region").getOrElse(""),
      endpoint = s("endpoint"),
      format = s("format"),
      rowCap = obj.fields.get("rowCap").collect { case JsNumber(n) if n.isValidInt => n.toInt },
      credentialId = ConnectorCredentialId(s("credentialId").getOrElse("")),
      // A stored value that is not a string is kept as an unknown one: every read then fails validation, never reads one object.
      objectMatch = obj.fields.get("objectMatch").map { case JsString(v) => v; case _ => "" },
      refreshMode = ObjectRefreshMode.stored(obj.fields.get("refreshMode").map { case JsString(v) => v; case _ => "" })
    )
  }
}
