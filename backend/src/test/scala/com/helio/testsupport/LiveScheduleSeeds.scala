package com.helio.testsupport

import com.helio.domain.model._
import slick.jdbc.PostgresProfile.api._

import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}
import slick.jdbc.JdbcBackend

/** Raw seeds of the HEL-2258 live-schedule specs. */
final class LiveScheduleSeeds(db: JdbcBackend.Database)(implicit ec: ExecutionContext) {

  private def await[T](f: Future[T]): T = Await.result(f, 20.seconds)

  private def run(action: DBIO[Int]): Unit = { await(db.run(action)); () }

  def owner(tier: String): AuthenticatedUser = {
    val id = UUID.randomUUID().toString
    run(sqlu"""INSERT INTO users (id, email, created_at, tier) VALUES ($id::uuid, ${s"$id@test.local"}, now(), $tier)""")
    AuthenticatedUser(UserId(id))
  }

  /** A dataset source holding `rows` rows of one string column. */
  def dataset(owner: AuthenticatedUser, rows: Int): String = {
    val id = UUID.randomUUID().toString
    run(sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
               VALUES ($id, 'ds', 'dataset', '{"columns":[{"name":"name","type":"string"}]}', ${owner.id.value}::uuid, now(), now())""")
    setRows(id, rows)
    id
  }

  def setRows(sourceId: String, rows: Int): Unit = {
    run(sqlu"DELETE FROM dataset_rows WHERE data_source_id = $sourceId")
    run(sqlu"""INSERT INTO dataset_rows (id, data_source_id, seq, data, created_at, updated_at)
               SELECT gen_random_uuid(), $sourceId, i, '["x"]'::jsonb, now(), now() FROM generate_series(1, $rows) AS i""")
  }

  /** `rows` rows of random text, about `bytesPerRow` each. Random on purpose: repeated text is stored compressed and
   *  would take a small part of its length (D17 counts the bytes as stored). */
  def setWideRows(sourceId: String, rows: Int, bytesPerRow: Int): Unit = {
    // The columns a run reads are `dataset_schema`; without it the rows would be saved empty.
    run(sqlu"""UPDATE data_sources SET dataset_schema = '[{"name":"name","type":"string"}]'::jsonb WHERE id = $sourceId""")
    run(sqlu"DELETE FROM dataset_rows WHERE data_source_id = $sourceId")
    run(sqlu"""INSERT INTO dataset_rows (id, data_source_id, seq, data, created_at, updated_at)
               SELECT gen_random_uuid(), $sourceId, i, jsonb_build_array((SELECT string_agg(md5(random()::text), '')
                 FROM generate_series(1, ${bytesPerRow / 32}) WHERE i > 0)), now(), now()
               FROM generate_series(1, $rows) AS i""")
  }

  /** Saved rows `from` to `to` of the pipeline's root, written directly, each holding `length` characters of random text. */
  def savedRows(pipelineId: PipelineId, from: Int, to: Int, length: Int): Unit =
    run(sqlu"""INSERT INTO node_snapshots (pipeline_id, root_id, row_index, data)
               SELECT r.pipeline_id, r.id, i, jsonb_build_object('v', left((SELECT string_agg(md5(random()::text), '')
                 FROM generate_series(1, ${length / 32 + 1}) WHERE i >= 0), $length))
               FROM pipeline_roots r, generate_series($from, $to) AS i WHERE r.pipeline_id = ${pipelineId.value}""")

  def dropSavedRow(pipelineId: PipelineId, index: Int): Unit =
    run(sqlu"DELETE FROM node_snapshots WHERE pipeline_id = ${pipelineId.value} AND row_index = $index")

  /** The bytes the pipeline's saved rows take, as stored. */
  def savedBytes(pipelineId: PipelineId): Long =
    await(db.run(sql"SELECT coalesce(sum(pg_column_size(data)), 0) FROM node_snapshots WHERE pipeline_id = ${pipelineId.value}".as[Long].head))

  /** A source of `kind` with an empty config. */
  def source(owner: AuthenticatedUser, kind: String): String = {
    val id = UUID.randomUUID().toString
    run(sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
               VALUES ($id, ${s"$kind source"}, $kind, '{}', ${owner.id.value}::uuid, now(), now())""")
    id
  }

  /** A pipeline over `sourceId` with one root, and no steps. */
  def pipeline(owner: AuthenticatedUser, sourceId: String): PipelineId = {
    val pid = UUID.randomUUID().toString
    run(sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pid, 'pipe', ${owner.id.value}::uuid, now(), now())""")
    run(sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES (${UUID.randomUUID().toString}, $pid, $sourceId, 0)""")
    PipelineId(pid)
  }

  /** A 5 s schedule nobody has watched, written without any check. */
  def unwatchedLiveSchedule(pipelineId: String): Unit =
    run(sqlu"""INSERT INTO pipeline_schedules (id, pipeline_id, kind, expression, enabled, timezone)
               VALUES (${UUID.randomUUID().toString}, $pipelineId, 'interval', '5s', true, 'UTC')""")

  def watchedAt(pipelineId: String): Option[Instant] =
    await(db.run(sql"SELECT last_watched_at FROM pipeline_schedules WHERE pipeline_id = $pipelineId".as[Option[Timestamp]].head))
      .map(_.toInstant)

  def setMaxRows(pipelineId: PipelineId, rows: Long): Unit =
    run(sqlu"UPDATE pipelines SET last_run_max_rows = $rows WHERE id = ${pipelineId.value}")

  def maxRows(pipelineId: PipelineId): Option[Long] =
    await(db.run(sql"SELECT last_run_max_rows FROM pipelines WHERE id = ${pipelineId.value}".as[Option[Long]].head))
}
