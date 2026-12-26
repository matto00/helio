package com.helio.testsupport

import com.helio.domain.model._
import org.scalatest.Suite
import slick.jdbc.PostgresProfile.api._

import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

/** HEL-604: seeds webhook sources and reads the debounce row for the delivery-arming specs (design D7a). Times are simulated:
 *  every spec passes its own instants. */
trait WebhookAutoRunSupport extends AutoRunWakeFixture { this: Suite =>

  /** The start of a 60 s rate window, far from any real time a fixture stamps. */
  protected val t0: Instant = Instant.parse("2026-03-01T00:00:00Z")

  protected def at(seconds: Long): Instant = t0.plusSeconds(seconds)

  protected def seedWebhook(owner: UserId): DataSourceId = {
    val id = UUID.randomUUID().toString
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
             VALUES ($id, 'hook', 'webhook', '{}', ${owner.value}::uuid, now(), now())""",
      sqlu"""INSERT INTO webhook_payloads (id, data_source_id, seq, received_at, row_count, byte_count, rows, run_armed)
             VALUES (gen_random_uuid(), $id, 1, now(), 1, 9, '[{"a":1}]', true)"""
    )))
    DataSourceId(id)
  }

  /** `(fire_at, claimed, armed_by_delivery, not_before)` of the pipeline's debounce row. */
  protected final case class Row(fireAt: Instant, claimed: Boolean, armedByDelivery: Boolean, notBefore: Option[Instant])

  protected def row(pid: PipelineId): Option[Row] =
    await(db.run(sql"""SELECT fire_at, claimed_at IS NOT NULL, armed_by_delivery, not_before
                       FROM pipeline_auto_run_debounce WHERE pipeline_id = ${pid.value}"""
      .as[(Timestamp, Boolean, Boolean, Option[Timestamp])].headOption))
      .map { case (f, c, a, n) => Row(f.toInstant, c, a, n.map(_.toInstant)) }

  protected def fireAt(pid: PipelineId): Instant = row(pid).map(_.fireAt).getOrElse(throw new AssertionError("no debounce row"))

  protected def insertRun(pid: PipelineId, startedAt: Instant, trigger: String = "auto-run", open: Boolean = false): String = {
    val id     = UUID.randomUUID().toString
    val ts     = Timestamp.from(startedAt)
    val status = if (open) "queued" else "succeeded"
    val done   = if (open) None else Some(ts)
    await(db.run(sqlu"""INSERT INTO pipeline_runs (id, pipeline_id, status, started_at, completed_at, trigger_source)
                        VALUES ($id, ${pid.value}, $status, $ts, $done, $trigger)"""))
    id
  }

  protected def deleteRun(id: String): Unit = {
    await(db.run(sqlu"DELETE FROM pipeline_runs WHERE id = $id"))
    ()
  }
}
