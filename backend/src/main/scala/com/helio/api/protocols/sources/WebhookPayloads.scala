package com.helio.api.protocols.sources

import com.helio.domain.model.{RowKey, StorableJson, StoredJson, WebhookSourceConfig, WebhookSyncMode}
import com.helio.services.sources.signing.WebhookSignatureSchemes
import spray.json._

import scala.util.Try

/** HEL-604: the `webhook` source's config wire shape. It holds no secret: the ingest token and the signing secret are their own credentials,
 *  set by their own calls. */
final case class WebhookSourceConfigPayload(rootSelector: Option[String] = None, syncMode: Option[String] = None, service: Option[String] = None,
                                            rowKey: Option[JsValue] = None, skipRepeatedDeliveries: Option[JsValue] = None)

final case class WebhookCreateSourceRequest(name: String, `type`: String, config: WebhookSourceConfigPayload)

/** The one response that carries a token value. */
final case class WebhookTokenCreatedResponse(token: String, createdAt: String)

final case class WebhookLastDeliveryResponse(receivedAt: String, rowCount: Int)

/** HEL-606: what the source holds now. `droppedRows` counts the rows the cap has dropped since the last replacing delivery. */
final case class WebhookStoredRowsResponse(rowCount: Long, byteCount: Long, droppedRows: Long, lastDroppedAt: Option[String] = None)

/** HEL-2271: what became of the last verified delivery of a signed source: `stored`, `setup_check` or `refused` (with the fixed reason the
 *  sender got). */
final case class WebhookLastResultResponse(result: String, at: String, reason: Option[String] = None)

/** HEL-609 D11: sent while a source has a row key or skips repeated deliveries, and afterwards while a delivery that added nothing is on
 *  record. `repeatsKnownSince` says from when delivery ids are remembered. `keyColumnsWithoutValue` (HEL-2320) lists the key columns that
 *  have never had a value; absent when there is none. */
final case class WebhookDedupeResponse(leftOutRows: Long, replacedRows: Long, rowsWithoutKey: Long, repeatedDeliveries: Long,
                                       deliveriesWithoutId: Long, repeatsKnownSince: Option[String] = None, lastUnchangedAt: Option[String] = None,
                                       keyColumnsWithoutValue: Option[Vector[String]] = None)

/** The credential of either kind of source: `active` means it has one. `lastResult` and `lastLimitedAt` (the time of a recent delivery the
 *  per-source limit refused) are set for signed sources only. */
final case class WebhookTokenStatusResponse(
    active: Boolean,
    createdAt: Option[String] = None,
    lastUsedAt: Option[String] = None,
    lastDelivery: Option[WebhookLastDeliveryResponse] = None,
    stored: WebhookStoredRowsResponse,
    lastResult: Option[WebhookLastResultResponse] = None,
    lastLimitedAt: Option[String] = None,
    dedupe: Option[WebhookDedupeResponse] = None
)

/** HEL-2271: the answer of setting a signing secret. `secret` is present only when Helio made it (GitHub), and only here. */
final case class WebhookSigningSecretResponse(createdAt: String, secret: Option[String] = None)

/** The answer of an accepted delivery. */
final case class WebhookDeliveryResponse(rowCount: Int, receivedAt: String)

object WebhookSourceConfigPayload {

  val MaxRootSelectorChars = 200

  val SettingsNeedIncrementalMessage = "rowKey and skipRepeatedDeliveries need syncMode \"incremental\""
  val SkipMessage                    = "skipRepeatedDeliveries must be true or false"

  def fromDomain(c: WebhookSourceConfig): WebhookSourceConfigPayload =
    WebhookSourceConfigPayload(c.rootSelector, c.syncMode, c.service, c.rowKey.map(RowKey.toJson), Option.when(c.skipRepeatedDeliveries)(JsTrue))

  def skipOf(value: Option[JsValue]): Either[String, Boolean] = value match {
    case None               => Right(false)
    case Some(JsBoolean(b)) => Right(b)
    case Some(_)            => Left(SkipMessage)
  }

  /** The settings on the mode: `rowKey` as [[RowKey.fromJson]]; either setting needs `incremental`. */
  private def withSettings(config: WebhookSourceConfig, p: WebhookSourceConfigPayload): Either[String, WebhookSourceConfig] =
    for {
      key  <- p.rowKey.filter(_ != JsNull).fold[Either[String, Option[RowKey]]](Right(None))(RowKey.fromJson(_).map(Some(_)))
      skip <- skipOf(p.skipRepeatedDeliveries)
      _    <- Either.cond(config.incremental || (key.isEmpty && !skip), (), SettingsNeedIncrementalMessage)
    } yield config.copy(rowKey = key, skipRepeatedDeliveries = skip)

  /** `rootSelector`, when given, is 1 to 200 characters of non-empty dot-separated segments; `syncMode` as [[WebhookSyncMode.stored]];
   *  `service` a known signing service. */
  def toDomain(p: WebhookSourceConfigPayload): Either[String, WebhookSourceConfig] =
    p.rootSelector match {
      case Some(s) if s.isEmpty || s.length > MaxRootSelectorChars || s.split("\\.", -1).exists(_.isEmpty) || !StorableJson.storableText(s) =>
        Left(s"rootSelector must be 1 to $MaxRootSelectorChars characters of non-empty names separated by dots")
      case _ if p.service.exists(WebhookSignatureSchemes.byId(_).isEmpty) =>
        Left(s"service must be one of: ${WebhookSignatureSchemes.all.map(_.id).mkString(", ")}")
      case other => WebhookSyncMode.stored(p.syncMode).flatMap(mode => withSettings(WebhookSourceConfig(other, mode, p.service), p))
    }
}

/** The stored `data_sources.config` JSON of a `webhook` source. */
object WebhookConfigCodec {

  def encode(c: WebhookSourceConfig): String = {
    val strings = Vector("rootSelector" -> c.rootSelector, "syncMode" -> c.syncMode, "service" -> c.service)
      .collect { case (k, Some(v)) => k -> (JsString(v): JsValue) }
    val settings = c.rowKey.map(k => "rowKey" -> (RowKey.toJson(k): JsValue)) ++
      Option.when(c.skipRepeatedDeliveries)("skipRepeatedDeliveries" -> (JsTrue: JsValue))
    JsObject((strings ++ settings).toMap).compactPrint
  }

  /** Total: a malformed blob decodes to no selector, `replace` and no service, never a failed list. The settings are read only with
   *  `incremental`. */
  def decode(raw: String): WebhookSourceConfig = {
    val obj = Try(StoredJson.parse(raw)).toOption.collect { case o: JsObject => o }.getOrElse(JsObject.empty)
    def text(field: String) = obj.fields.get(field).collect { case JsString(s) => s }
    val mode        = text("syncMode").filter(_ == WebhookSyncMode.Incremental)
    val incremental = mode.isDefined
    WebhookSourceConfig(
      text("rootSelector"),
      mode,
      text("service"),
      obj.fields.get("rowKey").filter(_ => incremental).flatMap(RowKey.fromJson(_).toOption),
      incremental && obj.fields.get("skipRepeatedDeliveries").contains(JsTrue)
    )
  }
}
