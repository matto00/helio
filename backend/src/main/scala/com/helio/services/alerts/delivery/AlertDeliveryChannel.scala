package com.helio.services.alerts.delivery

import com.helio.domain.model.{AlertEvent, AlertRule}

import java.time.Instant
import scala.concurrent.Future

/** Everything a channel needs about one firing. `(event.id, firedAt)` names the firing: the same event fires again when a
 *  snooze ends. */
final case class AlertNotification(event: AlertEvent, rule: AlertRule, firedAt: Instant)

/** A way to deliver an alert outside the database (email, push). The in-app inbox is not one: its entry is written with the
 *  event (`AlertInboxEntries`). */
trait AlertDeliveryChannel {
  def name: String
  def deliver(notification: AlertNotification): Future[Unit]
}
