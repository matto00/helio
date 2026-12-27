package com.helio.services.sources

import com.helio.domain.connectors.{DefaultReadPools, WeightedReadPool}
import com.helio.domain.model.{DataSourceId, UserId}
import com.helio.services.auth.MasterKeyProvider
import com.helio.services.sources.signing.UnverifiedBodyPool

import java.util.UUID
import scala.concurrent.duration._

/** HEL-604: what a delivery and a webhook preview run under. Production is [[WebhookIngestSettings.fromEnv]]; a spec injects its own pools,
 *  budget and hooks.
 *
 *  `afterDeliveryCommitted` is THE call point after a delivery's transaction has committed, with the source, its owner and the stored
 *  payload's id. It runs once per stored delivery, is not awaited, and a failure of it never changes the delivery's answer. The route
 *  wiring arms the auto-run there (design D7a) before calling what a spec injects. */
final case class WebhookIngestSettings(
    deliveriesPerMinute: Int = WebhookIngestSettings.DefaultDeliveriesPerMinute,
    readPools: DefaultReadPools = DefaultReadPools.shared,
    // `null` is the instance's shared rows pool.
    previewRowsPool: WeightedReadPool = null,
    // HEL-2271: `null` is the instance's shared pool of unverified bodies, and the environment's master keys.
    unverified: UnverifiedBodyPool = null,
    masterKeys: MasterKeyProvider = null,
    afterDeliveryCommitted: (DataSourceId, UserId, UUID) => Unit = (_, _, _) => (),
    // HEL-606: between a delivery's parse and its write; only a spec of the mid-delivery change injects one.
    beforeDeliveryWrite: DataSourceId => Unit = _ => (),
    // HEL-606: between a mode switch's pricing and its write; only a spec of a change in between injects one.
    beforeModeWrite: DataSourceId => Unit = _ => ()
)

object WebhookIngestSettings {
  val DefaultDeliveriesPerMinute: Int = 30
  val PerSourceWindowSeconds: Int     = 60
  /** One deadline for the slot, body and parse waits of a delivery. */
  val CapacityWait: FiniteDuration = 3.seconds
  val BodyReadDeadline: FiniteDuration = 10.seconds

  /** `WEBHOOK_INGEST_RATE_LIMIT_PER_MINUTE`: a whole number >= 1; anything else is the default with a warning. */
  def fromEnv(env: Map[String, String] = sys.env, warn: String => Unit = _ => ()): WebhookIngestSettings =
    env.get("WEBHOOK_INGEST_RATE_LIMIT_PER_MINUTE").map(_.trim).filter(_.nonEmpty) match {
      case None => WebhookIngestSettings()
      case Some(raw) =>
        raw.toIntOption.filter(_ >= 1) match {
          case Some(n) => WebhookIngestSettings(deliveriesPerMinute = n)
          case None =>
            warn(s"WEBHOOK_INGEST_RATE_LIMIT_PER_MINUTE='$raw' is not a whole number >= 1; using $DefaultDeliveriesPerMinute")
            WebhookIngestSettings()
        }
    }
}
