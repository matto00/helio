package com.helio.services.sources

import com.helio.api.protocols.sources.WebhookSourceConfigPayload
import com.helio.domain.model.{RowKey, WebhookSourceConfig, WebhookSyncMode}
import spray.json._

/** HEL-606 D11, HEL-609 D1: the parsed `config` of a webhook source's PATCH. Absent: left as stored. `rowKey = Some(None)` removes it. */
private[sources] final case class WebhookSettingsPatch(syncMode: Option[Option[String]], rowKey: Option[Option[RowKey]], skip: Option[Boolean]) {

  /** The patch laid over the stored config. A switch to `replace` removes both settings; naming one there is refused. */
  def applyTo(current: WebhookSourceConfig): Either[String, WebhookSourceConfig] = {
    val mode        = syncMode.getOrElse(current.syncMode)
    val incremental = mode.contains(WebhookSyncMode.Incremental)
    if (!incremental && (rowKey.isDefined || skip.isDefined)) Left(WebhookSourceConfigPayload.SettingsNeedIncrementalMessage)
    else
      Right(current.copy(
        syncMode = mode,
        rowKey = if (incremental) rowKey.getOrElse(current.rowKey) else None,
        skipRepeatedDeliveries = incremental && skip.getOrElse(current.skipRepeatedDeliveries)
      ))
  }
}

private[sources] object WebhookSettingsPatch {

  private val SyncMode = "syncMode"
  private val Key      = "rowKey"
  private val Skip     = "skipRepeatedDeliveries"

  val Keys: Set[String] = Set(SyncMode, Key, Skip)

  def parse(patch: JsObject): Either[String, WebhookSettingsPatch] = {
    def one[A](name: String)(read: JsValue => Either[String, A]): Either[String, Option[A]] =
      patch.fields.get(name).fold[Either[String, Option[A]]](Right(None))(read(_).map(Some(_)))
    for {
      mode <- one(SyncMode) {
                case JsString(s) => WebhookSyncMode.stored(Some(s))
                case _           => Left(WebhookSyncMode.InvalidMessage)
              }
      key <- one(Key) {
               case JsNull => Right(Option.empty[RowKey])
               case value  => RowKey.fromJson(value).map(Some(_))
             }
      skip <- one(Skip)(value => WebhookSourceConfigPayload.skipOf(Some(value)))
    } yield WebhookSettingsPatch(mode, key, skip)
  }
}
