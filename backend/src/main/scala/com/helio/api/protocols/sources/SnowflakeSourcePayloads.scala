package com.helio.api.protocols.sources

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.{ConnectorCredentialId, SnowflakeSourceConfig, StoredJson}
import com.helio.services.auth.{HasSecrets, SecretField}
import spray.json._

import scala.util.Try

/** HEL-542: the `snowflake` source's config wire shape, for create requests and for every response.
 *
 *  `privateKey` is WRITE-ONLY: read on create (and infer and test) and never returned. A response carries `authMethod`, `hasPrivateKey` and the
 *  key's public `keyFingerprint` instead; `credentialId` (the link to the encrypted `connector_credentials` row) is never on the wire. Every field
 *  is optional here so that a missing one is refused by name, not by a decoder that quotes the request. */
final case class SnowflakeSourceConfigPayload(
    account: Option[String] = None,
    user: Option[String] = None,
    warehouse: Option[String] = None,
    role: Option[String] = None,
    database: Option[String] = None,
    schema: Option[String] = None,
    query: Option[String] = None,
    rowCap: Option[JsValue] = None,
    privateKey: Option[String] = None,
    authMethod: Option[String] = None,
    hasPrivateKey: Option[Boolean] = None,
    keyFingerprint: Option[String] = None
)

final case class SnowflakeCreateSourceRequest(name: String, `type`: String, config: SnowflakeSourceConfigPayload)
/** The `POST /api/sources/infer` and `/test` body for a `snowflake` source that does not exist yet: the key rides in the config, once. */
final case class SnowflakeInferRequest(`type`: String, config: SnowflakeSourceConfigPayload)

object SnowflakeSourceConfigPayload {

  val AuthMethod: String = "key_pair"

  private def required(value: Option[String], name: String): Either[String, String] =
    value.map(_.trim).filter(_.nonEmpty).toRight(s"$name is required")

  private def optional(value: Option[String]): Option[String] = value.map(_.trim).filter(_.nonEmpty)

  /** The config a payload describes, before its key is stored: every required field present (`Left` names the missing one), the row cap
   *  range-checked, no fingerprint or credential link yet. */
  def draftConfig(p: SnowflakeSourceConfigPayload): Either[String, SnowflakeSourceConfig] =
    for {
      account   <- required(p.account, "account")
      user      <- required(p.user, "user")
      warehouse <- required(p.warehouse, "warehouse")
      role      <- required(p.role, "role")
      query     <- p.query.filter(_.trim.nonEmpty).toRight("query is required")
      rowCap    <- SourceReadLimits.validatedRowCap(p.rowCap)
    } yield SnowflakeSourceConfig(
      account, user, warehouse, role, query, optional(p.database), optional(p.schema), rowCap, keyFingerprint = "", credentialId = ConnectorCredentialId("")
    )

  /** Response shape: never the key, always that one is stored. */
  def fromDomain(c: SnowflakeSourceConfig): SnowflakeSourceConfigPayload =
    SnowflakeSourceConfigPayload(
      account = Some(c.account),
      user = Some(c.user),
      warehouse = Some(c.warehouse),
      role = Some(c.role),
      database = c.database,
      schema = c.schema,
      query = Some(c.query),
      rowCap = c.rowCap.map(n => JsNumber(n)),
      privateKey = None,
      authMethod = Some(AuthMethod),
      hasPrivateKey = Some(true),
      keyFingerprint = Some(c.keyFingerprint)
    )

  /** Declares the key as a secret field: a response projection built through `SecretRedaction.redact` can never carry it, even if a future code
   *  path filled it by mistake. */
  implicit val hasSecrets: HasSecrets[SnowflakeSourceConfigPayload] = HasSecrets(
    Set(
      SecretField[SnowflakeSourceConfigPayload](
        name = "privateKey",
        get = p => p.privateKey.filter(_.nonEmpty),
        set = (p, v) => p.copy(privateKey = Some(v))
      )
    )
  )
}

/** HEL-542: the stored `data_sources.config` JSON of a `snowflake` source: the read config and the link to its encrypted key. */
object SnowflakeConfigCodec {

  def encode(c: SnowflakeSourceConfig): String =
    JsObject(
      Map[String, JsValue](
        "account" -> JsString(c.account), "user" -> JsString(c.user), "warehouse" -> JsString(c.warehouse), "role" -> JsString(c.role),
        "query" -> JsString(c.query), "authMethod" -> JsString(SnowflakeSourceConfigPayload.AuthMethod),
        "keyFingerprint" -> JsString(c.keyFingerprint), "hasPrivateKey" -> JsTrue, "credentialId" -> JsString(c.credentialId.value)
      ) ++ c.database.map("database" -> JsString(_)) ++ c.schema.map("schema" -> JsString(_)) ++ c.rowCap.map("rowCap" -> JsNumber(_))
    ).compactPrint

  /** Total: a malformed blob decodes to an empty config that fails every read with a validation message, never a failed list. */
  def decode(raw: String): SnowflakeSourceConfig = {
    val obj = Try(StoredJson.parse(raw)).toOption.collect { case o: JsObject => o }.getOrElse(JsObject.empty)
    def s(k: String): Option[String] = obj.fields.get(k).collect { case JsString(v) => v }
    SnowflakeSourceConfig(
      account = s("account").getOrElse(""),
      user = s("user").getOrElse(""),
      warehouse = s("warehouse").getOrElse(""),
      role = s("role").getOrElse(""),
      query = s("query").getOrElse(""),
      database = s("database"),
      schema = s("schema"),
      rowCap = obj.fields.get("rowCap").collect { case JsNumber(n) if n.isValidInt => n.toInt },
      keyFingerprint = s("keyFingerprint").getOrElse(""),
      credentialId = ConnectorCredentialId(s("credentialId").getOrElse(""))
    )
  }
}
