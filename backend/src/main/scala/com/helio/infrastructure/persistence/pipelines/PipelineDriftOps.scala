package com.helio.infrastructure.persistence.pipelines

import com.helio.domain.model.{DataFieldType, DataSourceId, PipelineId, UserId}
import slick.jdbc.PostgresProfile.api._

import java.sql.ResultSet
import java.util.UUID
import scala.collection.immutable.VectorBuilder
import scala.concurrent.Future

/** HEL-2239 D4: the schema-drift comparison, made in the database. The stored baseline (`pipelines.last_source_schema`, a copy of the primary source's
 *  list) is never read into the backend: one statement compares it with the pipeline owner's view of that source and streams back only the columns
 *  that were added, removed or retyped. Same rules as `PipelineSchemaDrift.diff` (by name, the last entry of a name wins, canonical types); the caller
 *  sorts by name. A source the owner does not see is an empty current list. */
private[pipelines] trait PipelineDriftOps { self: PipelineRepository =>

  import PipelineDriftOps._

  /** What the baseline holds, from SQL alone. `None`: no baseline (or no such pipeline). */
  def lastSourceSchemaSizeInternal(id: PipelineId): Future[Option[BaselineSize]] =
    // withSystemContext: as `findLastSourceSchemaInternal` -- the caller has established access to the pipeline, and a grantee reads the owner's baseline.
    ctx.withSystemContext(SimpleDBIO[Option[BaselineSize]] { session =>
      val stmt = session.connection.prepareStatement(BaselineSizeSql)
      try {
        stmt.setString(1, id.value)
        val rs = stmt.executeQuery()
        try if (rs.next()) Some(BaselineSize(rs.getBoolean(1), rs.getLong(2), rs.getLong(3))) else None
        finally rs.close()
      } finally stmt.close()
    })

  /** The differences between the baseline of `id` and `sourceId` as `sourceOwner` sees it.
   *
   *  With `listVersion`, the caller already holds that version of the current list: an added or retyped column is answered by its position in it (no name
   *  is sent back), and a source that changed since ends the read with [[DriftRead.VersionChanged]]. With `None` every entry carries its name and type.
   *  `charge` is asked for the bytes of the entries as they arrive (in steps of about a MiB); `false` stops the read with [[DriftRead.Refused]]. */
  def diffLastSourceSchemaInternal(
      id: PipelineId,
      sourceId: DataSourceId,
      sourceOwner: UserId,
      listVersion: Option[String],
      charge: Long => Boolean
  ): Future[DriftRead] =
    // withSystemContext: the owner's own view is kept by the `owner_id` predicate, as `findByIdOwnedByInternal` does.
    ctx.withSystemContext(SimpleDBIO[DriftRead] { session =>
      val stmt = session.connection.prepareStatement(DiffSql, ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY)
      try {
        stmt.setFetchSize(FetchSize)
        stmt.setString(1, sourceId.value)
        stmt.setObject(2, UUID.fromString(sourceOwner.value))
        stmt.setString(3, id.value)
        stmt.setBoolean(4, listVersion.isEmpty)
        val rs = stmt.executeQuery()
        try collect(rs, listVersion, charge)
        finally rs.close()
      } finally stmt.close()
    })

  private def collect(rs: ResultSet, listVersion: Option[String], charge: Long => Boolean): DriftRead = {
    val entries                   = new VectorBuilder[DriftEntry]
    var pending                   = 0L
    var stopped: Option[DriftRead] = None
    while (stopped.isEmpty && rs.next()) {
      val ord      = rs.getInt(1)
      val position = if (rs.wasNull()) 0 else ord
      val name     = rs.getString(2)
      val current  = Option(rs.getString(3)).map(_.intern())
      val previous = Option(rs.getString(4)).map(_.intern())
      if (position > 0 && listVersion.exists(_ != rs.getString(5))) stopped = Some(DriftRead.VersionChanged)
      else {
        entries += DriftEntry(position, Option(name), current, previous)
        pending += Option(name).fold(PositionBytes)(n => NameBytes + 8L * n.length)
        if (pending >= ChargeStep) {
          if (!charge(pending)) stopped = Some(DriftRead.Refused)
          pending = 0L
        }
      }
    }
    stopped.getOrElse(if (pending > 0 && !charge(pending)) DriftRead.Refused else DriftRead.Entries(entries.result()))
  }
}

private[persistence] object PipelineDriftOps {

  private val FetchSize     = 2000
  private val PositionBytes = 48L
  private val NameBytes     = 117L
  private val ChargeStep    = 1L << 20

  private val CanonicalList: String = DataFieldType.CanonicalWireValues.map(v => s"'$v'").mkString(",")

  /** The canonical type of the raw stored type `raw` (an SQL text expression), exactly as `schemaFieldJsonFormat` reads it: legacy `number`/`double` to
   *  `float`, `long` to `integer`, `date` to `timestamp`; anything else outside `DataFieldType.CanonicalWireValues` to `string`. Shared by the drift
   *  comparison and the baseline copy ([[PipelineLastRunOps.copyLastSourceSchemaBaseline]]). */
  def canonicalTypeSql(raw: String): String = {
    val renamed = s"CASE $raw WHEN 'number' THEN 'float' WHEN 'double' THEN 'float' WHEN 'long' THEN 'integer' WHEN 'date' THEN 'timestamp' ELSE $raw END"
    s"CASE WHEN ($renamed) IN ($CanonicalList) THEN ($renamed) ELSE 'string' END"
  }

  /** One row for a pipeline with a baseline: whether it is an array of objects with a string `name` and `type`, its entries and their name characters. */
  private val BaselineSizeSql: String =
    """SELECT shape.ok,
      |       CASE WHEN shape.ok THEN jsonb_array_length(p.last_source_schema) ELSE 0 END,
      |       CASE WHEN shape.ok THEN (SELECT COALESCE(SUM(length(e.v->>'name')), 0) FROM jsonb_array_elements(p.last_source_schema) AS e(v)) ELSE 0 END
      |FROM pipelines p,
      |     LATERAL (SELECT CASE WHEN jsonb_typeof(p.last_source_schema) = 'array' THEN NOT EXISTS (
      |                SELECT 1 FROM jsonb_array_elements(p.last_source_schema) AS c(v)
      |                WHERE jsonb_typeof(v) <> 'object' OR jsonb_typeof(v->'name') IS DISTINCT FROM 'string' OR jsonb_typeof(v->'type') IS DISTINCT FROM 'string')
      |              ELSE false END AS ok) AS shape
      |WHERE p.id = ? AND p.last_source_schema IS NOT NULL""".stripMargin

  /** Parameters: source id, source owner, pipeline id, "send the names". Columns: position in the current list (null: removed), name, current type,
   *  previous type, the source's row version. Equal stored documents (the usual unchanged source) are not expanded at all. */
  private val DiffSql: String = {
    def side(document: String, from: String): String =
      s"""SELECT DISTINCT ON (name) name, type, ord FROM (
         |  SELECT (e.v->>'name') COLLATE "C" AS name, ${canonicalTypeSql("(e.v->>'type')")} AS type, e.ord
         |  FROM $from, jsonb_array_elements(CASE WHEN jsonb_typeof($document) = 'array' THEN $document ELSE '[]'::jsonb END) WITH ORDINALITY AS e(v, ord)
         |  WHERE NOT (SELECT eq FROM same)) AS entries
         |ORDER BY name, ord DESC""".stripMargin
    s"""WITH src AS (SELECT inferred_schema AS s, updated_at::text AS v FROM data_sources WHERE id = ? AND owner_id = ?),
       |base AS (SELECT last_source_schema AS b FROM pipelines WHERE id = ?),
       |same AS (SELECT COALESCE((SELECT src.s = base.b FROM src, base), false) AS eq),
       |cur AS (${side("src.s", "src")}),
       |old AS (${side("base.b", "base")})
       |SELECT cur.ord, CASE WHEN cur.ord IS NULL OR ? THEN name END, cur.type, old.type, (SELECT v FROM src)
       |FROM cur FULL OUTER JOIN old USING (name)
       |WHERE cur.type IS DISTINCT FROM old.type""".stripMargin
  }
}

/** The baseline's shape and counts ([[PipelineDriftOps.lastSourceSchemaSizeInternal]]); the counts are 0 when `shapeOk` is false. */
final case class BaselineSize(shapeOk: Boolean, columns: Long, nameChars: Long)

/** One differing column: `position` is its 1-based place in the current list (0: removed), `name` is sent for a removed column or when the caller holds no
 *  version of the current list; `current` is absent for a removed column, `previous` for an added one. */
final case class DriftEntry(position: Int, name: Option[String], current: Option[String], previous: Option[String])

sealed trait DriftRead
object DriftRead {
  final case class Entries(entries: Vector[DriftEntry]) extends DriftRead
  case object VersionChanged                            extends DriftRead
  case object Refused                                   extends DriftRead
}
