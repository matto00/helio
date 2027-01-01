package com.helio.infrastructure.persistence.alerts

import com.helio.domain.model.AlertEvent
import slick.jdbc.PostgresProfile.api._

import scala.concurrent.ExecutionContext

/** HEL-517 D3: the one write that puts a newly fired alert in the inbox. It runs inside the transaction that stores the
 *  event, so the two exist together or not at all. A conflict is an ended snooze: the entry starts over as unread.
 *  `clock_timestamp()` is taken after the rule lock, so delivery times follow the order entries appear in. */
private[alerts] object AlertInboxEntries {

  def recordAction(event: AlertEvent)(implicit ec: ExecutionContext): DBIO[Unit] =
    sqlu"""INSERT INTO alert_inbox_entries (alert_event_id, owner_id, delivered_at)
           VALUES (${event.id.value}, ${event.ownerId.value}::uuid, clock_timestamp())
           ON CONFLICT (alert_event_id) DO UPDATE
           SET delivered_at = EXCLUDED.delivered_at, read_at = NULL, dismissed_at = NULL, announced_at = NULL"""
      .map(_ => ())
}
