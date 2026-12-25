package com.helio.api.protocols.sources

import com.helio.domain.connectors.ObjectRefreshMode
import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.{ConnectorCredentialId, GcsSourceConfig}
import com.helio.services.auth.{HasSecrets, SecretField}
import spray.json._

import scala.util.Try

/** HEL-564: the `gcs` source's config wire shape, for create requests and for every response.
 *
 *  `serviceAccountKey` is WRITE-ONLY: the service-account JSON key file's content, read on create and never returned. A response carries
 *  `clientEmail` and `hasServiceAccountKey` instead; `credentialId` (the link to the encrypted `connector_credentials` row) is never on the wire.
 *  `rowCap` is the raw JSON value, range-checked on write exactly like a SQL source's. */
final case class GcsSourceConfigPayload(
    bucket: String,
    objectKey: String,
    format: Option[String] = None,
    rowCap: Option[JsValue] = None,
    serviceAccountKey: Option[String] = None,
    clientEmail: Option[String] = None,
    hasServiceAccountKey: Option[Boolean] = None,
    objectMatch: Option[String] = None,
    refreshMode: Option[String] = None
)

final case class GcsCreateSourceRequest(name: String, `type`: String, config: GcsSourceConfigPayload)
/** The `POST /api/sources/infer` and `/test` body for a `gcs` source that does not exist yet: the key rides in the config, once. */
final case class GcsInferRequest(`type`: String, config: GcsSourceConfigPayload)

object GcsSourceConfigPayload {

  /** The domain config of a create, once the key is stored: the row cap range-checked, the key's identity and credential link attached. */
  def toDomainChecked(p: GcsSourceConfigPayload, credentialId: ConnectorCredentialId, clientEmail: String): Either[String, GcsSourceConfig] =
    SourceReadLimits.validatedRowCap(p.rowCap).map { cap =>
      GcsSourceConfig(p.bucket.trim, p.objectKey, p.format.map(_.trim).filter(_.nonEmpty), cap, credentialId, clientEmail, p.objectMatch,
        ObjectRefreshMode.stored(p.refreshMode))
    }

  /** The shape checks that need no key, on a placeholder-linked config. */
  def draftConfig(p: GcsSourceConfigPayload): Either[String, GcsSourceConfig] =
    toDomainChecked(p, ConnectorCredentialId(""), "")

  /** Response shape: never the key, always who it belongs to and that one is stored. */
  def fromDomain(c: GcsSourceConfig): GcsSourceConfigPayload =
    GcsSourceConfigPayload(
      bucket = c.bucket,
      objectKey = c.objectKey,
      format = c.format,
      rowCap = c.rowCap.map(n => JsNumber(n)),
      serviceAccountKey = None,
      clientEmail = Some(c.clientEmail),
      hasServiceAccountKey = Some(true),
      objectMatch = c.objectMatch,
      refreshMode = c.refreshMode
    )

  /** Declares the key as the secret field: a response projection built through `SecretRedaction.redact` can never carry it, even if a future
   *  code path filled it by mistake. */
  implicit val hasSecrets: HasSecrets[GcsSourceConfigPayload] = HasSecrets(
    Set(
      SecretField[GcsSourceConfigPayload](
        name = "serviceAccountKey",
        get = p => p.serviceAccountKey.filter(_.nonEmpty),
        set = (p, v) => p.copy(serviceAccountKey = Some(v))
      )
    )
  )
}

/** HEL-564: the stored `data_sources.config` JSON of a `gcs` source: the read config, the link to its encrypted key and the key's email. */
object GcsConfigCodec {

  def encode(c: GcsSourceConfig): String =
    JsObject(
      Map[String, JsValue](
        "bucket" -> JsString(c.bucket), "objectKey" -> JsString(c.objectKey),
        "credentialId" -> JsString(c.credentialId.value), "clientEmail" -> JsString(c.clientEmail)
      ) ++ c.format.map("format" -> JsString(_)) ++ c.rowCap.map("rowCap" -> JsNumber(_)) ++ c.objectMatch.map("objectMatch" -> JsString(_)) ++
        c.refreshMode.map("refreshMode" -> JsString(_))
    ).compactPrint

  /** Total: a malformed blob decodes to an empty config that fails every read with a validation message, never a failed list. */
  def decode(raw: String): GcsSourceConfig = {
    val obj = Try(JsonParser(raw)).toOption.collect { case o: JsObject => o }.getOrElse(JsObject.empty)
    def s(k: String): Option[String] = obj.fields.get(k).collect { case JsString(v) => v }
    GcsSourceConfig(
      bucket = s("bucket").getOrElse(""),
      objectKey = s("objectKey").getOrElse(""),
      format = s("format"),
      rowCap = obj.fields.get("rowCap").collect { case JsNumber(n) if n.isValidInt => n.toInt },
      credentialId = ConnectorCredentialId(s("credentialId").getOrElse("")),
      clientEmail = s("clientEmail").getOrElse(""),
      // A stored value that is not a string is kept as an unknown one: every read then fails validation, never reads one object.
      objectMatch = obj.fields.get("objectMatch").map { case JsString(v) => v; case _ => "" },
      refreshMode = ObjectRefreshMode.stored(obj.fields.get("refreshMode").map { case JsString(v) => v; case _ => "" })
    )
  }
}
