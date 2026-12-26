package com.helio.api.protocols.sources

import com.helio.domain.model.{WebhookSourceConfig, WebhookSyncMode}
import com.helio.services.sources.WebhookPayloadReader
import spray.json._

import scala.util.Try

/** HEL-604: the `webhook` source's config wire shape. It holds no secret: the ingest token is its own credential, minted by its own call. */
final case class WebhookSourceConfigPayload(rootSelector: Option[String] = None, syncMode: Option[String] = None)

final case class WebhookCreateSourceRequest(name: String, `type`: String, config: WebhookSourceConfigPayload)

/** The one response that carries a token value. */
final case class WebhookTokenCreatedResponse(token: String, createdAt: String)

final case class WebhookLastDeliveryResponse(receivedAt: String, rowCount: Int)

/** HEL-606: what the source holds now. `droppedRows` counts the rows the cap has dropped since the last replacing delivery. */
final case class WebhookStoredRowsResponse(rowCount: Long, byteCount: Long, droppedRows: Long, lastDroppedAt: Option[String] = None)

final case class WebhookTokenStatusResponse(
    active: Boolean,
    createdAt: Option[String] = None,
    lastUsedAt: Option[String] = None,
    lastDelivery: Option[WebhookLastDeliveryResponse] = None,
    stored: WebhookStoredRowsResponse
)

/** The answer of an accepted delivery. */
final case class WebhookDeliveryResponse(rowCount: Int, receivedAt: String)

object WebhookSourceConfigPayload {

  val MaxRootSelectorChars = 200

  def fromDomain(c: WebhookSourceConfig): WebhookSourceConfigPayload = WebhookSourceConfigPayload(c.rootSelector, c.syncMode)

  /** `rootSelector`, when given, is 1 to 200 characters of non-empty dot-separated segments; `syncMode` as [[WebhookSyncMode.stored]]. */
  def toDomain(p: WebhookSourceConfigPayload): Either[String, WebhookSourceConfig] =
    p.rootSelector match {
      case Some(s) if s.isEmpty || s.length > MaxRootSelectorChars || s.split("\\.", -1).exists(_.isEmpty) || !WebhookPayloadReader.storableText(s) =>
        Left(s"rootSelector must be 1 to $MaxRootSelectorChars characters of non-empty names separated by dots")
      case other => WebhookSyncMode.stored(p.syncMode).map(WebhookSourceConfig(other, _))
    }
}

/** The stored `data_sources.config` JSON of a `webhook` source. */
object WebhookConfigCodec {

  def encode(c: WebhookSourceConfig): String =
    JsObject((c.rootSelector.map("rootSelector" -> _) ++ c.syncMode.map("syncMode" -> _)).map { case (k, v) => k -> (JsString(v): JsValue) }.toMap).compactPrint

  /** Total: a malformed blob decodes to no selector and `replace`, never a failed list. */
  def decode(raw: String): WebhookSourceConfig = {
    val obj = Try(JsonParser(raw)).toOption.collect { case o: JsObject => o }.getOrElse(JsObject.empty)
    WebhookSourceConfig(
      obj.fields.get("rootSelector").collect { case JsString(s) => s },
      obj.fields.get("syncMode").collect { case JsString(WebhookSyncMode.Incremental) => WebhookSyncMode.Incremental }
    )
  }
}
