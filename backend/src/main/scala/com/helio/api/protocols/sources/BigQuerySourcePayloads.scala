package com.helio.api.protocols.sources

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.{BigQuerySourceConfig, ConnectorCredentialId}
import com.helio.services.auth.{HasSecrets, SecretField}
import spray.json._

import scala.util.Try

/** HEL-527: the BigQuery source's config wire shape, for create requests and for every response.
 *
 *  `serviceAccountKey` is WRITE-ONLY: the service-account JSON key file's content, read on create and never returned. A response carries
 *  `clientEmail` and `hasServiceAccountKey` instead; `credentialId` (the link to the encrypted `connector_credentials` row) is never on the
 *  wire. `rowCap` is the raw JSON value, range-checked on write exactly like a SQL source's. */
final case class BigQuerySourceConfigPayload(
    projectId: String,
    dataset: Option[String] = None,
    table: Option[String] = None,
    query: Option[String] = None,
    location: Option[String] = None,
    rowCap: Option[JsValue] = None,
    serviceAccountKey: Option[String] = None,
    clientEmail: Option[String] = None,
    hasServiceAccountKey: Option[Boolean] = None
)

final case class BigQueryCreateSourceRequest(name: String, `type`: String, config: BigQuerySourceConfigPayload)
/** The `POST /api/sources/infer` and `/test` body for a BigQuery source that does not exist yet: the key rides in the config, once. */
final case class BigQueryInferRequest(`type`: String, config: BigQuerySourceConfigPayload)

object BigQuerySourceConfigPayload {

  /** The domain config of a create, once the key is stored: the row cap range-checked, the key's identity and credential link attached. */
  def toDomainChecked(p: BigQuerySourceConfigPayload, credentialId: ConnectorCredentialId, clientEmail: String): Either[String, BigQuerySourceConfig] =
    SourceReadLimits.validatedRowCap(p.rowCap).map { cap =>
      BigQuerySourceConfig(p.projectId, p.dataset.filter(_.nonEmpty), p.table.filter(_.nonEmpty), p.query.filter(_.trim.nonEmpty), p.location.filter(_.nonEmpty), cap, credentialId, clientEmail)
    }

  /** The shape checks that need no key: row cap and the read-mode / identifier / read-only rules, on a placeholder-linked config. */
  def draftConfig(p: BigQuerySourceConfigPayload): Either[String, BigQuerySourceConfig] =
    toDomainChecked(p, ConnectorCredentialId(""), "")

  /** Response shape: never the key, always who it belongs to and that one is stored. */
  def fromDomain(c: BigQuerySourceConfig): BigQuerySourceConfigPayload =
    BigQuerySourceConfigPayload(
      projectId = c.projectId,
      dataset = c.dataset,
      table = c.table,
      query = c.query,
      location = c.location,
      rowCap = c.rowCap.map(n => JsNumber(n)),
      serviceAccountKey = None,
      clientEmail = Some(c.clientEmail),
      hasServiceAccountKey = Some(true)
    )

  /** Declares the key as the secret field: a response projection built through `SecretRedaction.redact` can never carry it, even if a
   *  future code path filled it by mistake. */
  implicit val hasSecrets: HasSecrets[BigQuerySourceConfigPayload] = HasSecrets(
    Set(
      SecretField[BigQuerySourceConfigPayload](
        name = "serviceAccountKey",
        get = p => p.serviceAccountKey.filter(_.nonEmpty),
        set = (p, v) => p.copy(serviceAccountKey = Some(v))
      )
    )
  )
}

/** HEL-527: the stored `data_sources.config` JSON of a BigQuery source: the read config, the link to its encrypted key and the key's email. */
object BigQueryConfigCodec {

  def encode(c: BigQuerySourceConfig): String =
    JsObject(
      Map[String, JsValue]("projectId" -> JsString(c.projectId), "credentialId" -> JsString(c.credentialId.value), "clientEmail" -> JsString(c.clientEmail)) ++
        c.dataset.map("dataset" -> JsString(_)) ++ c.table.map("table" -> JsString(_)) ++ c.query.map("query" -> JsString(_)) ++
        c.location.map("location" -> JsString(_)) ++ c.rowCap.map("rowCap" -> JsNumber(_))
    ).compactPrint

  /** Total: a malformed blob decodes to an empty config that fails every read with a validation message, never a failed list. */
  def decode(raw: String): BigQuerySourceConfig = {
    val obj = Try(JsonParser(raw)).toOption.collect { case o: JsObject => o }.getOrElse(JsObject.empty)
    def s(k: String): Option[String] = obj.fields.get(k).collect { case JsString(v) => v }
    BigQuerySourceConfig(
      projectId = s("projectId").getOrElse(""),
      dataset = s("dataset"),
      table = s("table"),
      query = s("query"),
      location = s("location"),
      rowCap = obj.fields.get("rowCap").collect { case JsNumber(n) if n.isValidInt => n.toInt },
      credentialId = ConnectorCredentialId(s("credentialId").getOrElse("")),
      clientEmail = s("clientEmail").getOrElse("")
    )
  }
}
