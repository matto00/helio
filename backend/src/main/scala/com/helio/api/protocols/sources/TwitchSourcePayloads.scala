package com.helio.api.protocols.sources

import com.helio.domain.model.TwitchSourceConfig
import spray.json._

import scala.util.Try

/** HEL-2257: the `twitch` source's config wire shape. A create sends only `dataset`; `broadcasterId` and `channel` are filled by the server, and
 *  whatever a client sends for them is ignored. */
final case class TwitchSourceConfigPayload(
    dataset: Option[String] = None,
    broadcasterId: Option[String] = None,
    channel: Option[String] = None
)

final case class TwitchCreateSourceRequest(name: String, `type`: String, config: TwitchSourceConfigPayload)

object TwitchSourceConfigPayload {
  def fromDomain(c: TwitchSourceConfig): TwitchSourceConfigPayload =
    TwitchSourceConfigPayload(Some(c.dataset), Some(c.broadcasterId), Some(c.channel))
}

/** The stored `config` column of a `twitch` source. */
object TwitchConfigCodec {

  def encode(c: TwitchSourceConfig): String =
    JsObject("dataset" -> JsString(c.dataset), "broadcasterId" -> JsString(c.broadcasterId), "channel" -> JsString(c.channel)).compactPrint

  /** Total: a malformed blob decodes to an empty config that fails every read with a message, never a failed list. */
  def decode(raw: String): TwitchSourceConfig = {
    val obj = Try(JsonParser(raw)).toOption.collect { case o: JsObject => o }.getOrElse(JsObject.empty)
    def s(k: String): String = obj.fields.get(k).collect { case JsString(v) => v }.getOrElse("")
    TwitchSourceConfig(s("dataset"), s("broadcasterId"), s("channel"))
  }
}
