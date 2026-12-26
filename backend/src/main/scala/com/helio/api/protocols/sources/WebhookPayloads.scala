package com.helio.api.protocols.sources

import com.helio.domain.model.WebhookSourceConfig
import com.helio.services.sources.WebhookPayloadReader
import com.helio.services.sources.signing.WebhookSignatureSchemes
import spray.json._

import scala.util.Try

/** HEL-604: the `webhook` source's config wire shape. It holds no secret: the ingest token and the signing secret are their own credentials,
 *  set by their own calls. */
final case class WebhookSourceConfigPayload(rootSelector: Option[String] = None, service: Option[String] = None)

final case class WebhookCreateSourceRequest(name: String, `type`: String, config: WebhookSourceConfigPayload)

/** The one response that carries a token value. */
final case class WebhookTokenCreatedResponse(token: String, createdAt: String)

final case class WebhookLastDeliveryResponse(receivedAt: String, rowCount: Int)

/** HEL-2271: what became of the last verified delivery of a signed source: `stored`, `setup_check` or `refused` (with the fixed reason the
 *  sender got). */
final case class WebhookLastResultResponse(result: String, at: String, reason: Option[String] = None)

/** The credential of either kind of source: `active` means it has one. `lastResult` and `lastLimitedAt` (the time of a recent delivery the
 *  per-source limit refused) are set for signed sources only. */
final case class WebhookTokenStatusResponse(
    active: Boolean,
    createdAt: Option[String] = None,
    lastUsedAt: Option[String] = None,
    lastDelivery: Option[WebhookLastDeliveryResponse] = None,
    lastResult: Option[WebhookLastResultResponse] = None,
    lastLimitedAt: Option[String] = None
)

/** HEL-2271: the answer of setting a signing secret. `secret` is present only when Helio made it (GitHub), and only here. */
final case class WebhookSigningSecretResponse(createdAt: String, secret: Option[String] = None)

/** The answer of an accepted delivery. */
final case class WebhookDeliveryResponse(rowCount: Int, receivedAt: String)

object WebhookSourceConfigPayload {

  val MaxRootSelectorChars = 200

  def fromDomain(c: WebhookSourceConfig): WebhookSourceConfigPayload = WebhookSourceConfigPayload(c.rootSelector, c.service)

  /** `rootSelector`, when given, is 1 to 200 characters of non-empty dot-separated segments; `service` a known signing service. */
  def toDomain(p: WebhookSourceConfigPayload): Either[String, WebhookSourceConfig] =
    p.rootSelector match {
      case Some(s) if s.isEmpty || s.length > MaxRootSelectorChars || s.split("\\.", -1).exists(_.isEmpty) || !WebhookPayloadReader.storableText(s) =>
        Left(s"rootSelector must be 1 to $MaxRootSelectorChars characters of non-empty names separated by dots")
      case _ if p.service.exists(WebhookSignatureSchemes.byId(_).isEmpty) =>
        Left(s"service must be one of: ${WebhookSignatureSchemes.all.map(_.id).mkString(", ")}")
      case other => Right(WebhookSourceConfig(other, p.service))
    }
}

/** The stored `data_sources.config` JSON of a `webhook` source. */
object WebhookConfigCodec {

  def encode(c: WebhookSourceConfig): String = {
    val fields = Vector("rootSelector" -> c.rootSelector, "service" -> c.service).collect { case (k, Some(v)) => k -> (JsString(v): JsValue) }
    JsObject(fields.toMap).compactPrint
  }

  /** Total: a malformed blob decodes to no selector and no service, never a failed list. */
  def decode(raw: String): WebhookSourceConfig = {
    val obj = Try(JsonParser(raw)).toOption.collect { case o: JsObject => o }.getOrElse(JsObject.empty)
    def text(field: String) = obj.fields.get(field).collect { case JsString(s) => s }
    WebhookSourceConfig(text("rootSelector"), text("service"))
  }
}
