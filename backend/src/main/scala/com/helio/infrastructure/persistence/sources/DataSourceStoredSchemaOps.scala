package com.helio.infrastructure.persistence.sources

import com.helio.domain.engine.PipelineAnalyzeService.schemaFieldOf
import com.helio.domain.engine.SchemaField
import com.helio.domain.model.{AuthenticatedUser, DataSource, DataSourceId}
import slick.jdbc.PostgresProfile.api._

import java.sql.ResultSet
import java.util.UUID
import scala.collection.immutable.VectorBuilder
import scala.concurrent.Future

/** HEL-2238: the reads of a stored `inferred_schema` that create and apply need, none of which parses the whole column. A Sleeper-sized list parses to
 *  ~375-390 MiB (HEL-2215), above the 352 MiB rows pool, so (D1) an ownership-only read takes no list at all, and (D2) a read that does need the list
 *  streams it as a SQL projection of its entries, after one claim sized from [[storedSchemaSizeOwned]]'s counts. Every read here runs in the user's
 *  context with the explicit `owner_id` predicate, as [[DataSourceReadOps.findByIdOwned]] does. */
private[sources] trait DataSourceStoredSchemaOps { self: DataSourceRepository =>

  import DataSourceRepository._
  import DataSourceStoredSchemaOps.{StoredSchemaFetchSize, StoredSchemaProjectionSql}

  /** D1: [[DataSourceReadOps.findByIdOwned]] without the stored column list: the `DataSource` carries an empty vector. For a caller that needs the
   *  source's existence, ownership, id, name or kind, and never its columns. A stored list that does not parse no longer fails this read; only a non-app
   *  write can leave one. */
  def findByIdOwnedWithoutSchema(id: DataSourceId, user: AuthenticatedUser): Future[Option[DataSource]] = {
    val ownerUuid = UUID.fromString(user.id.value)
    ctx.withUserContext(user.id.value)(
      withoutSchema(table.filter(r => r.id === id.value && r.ownerId === ownerUuid)).result.headOption
    ).map(_.map(domainWithSchema(_, Vector.empty)))
  }

  /** D2: what a stored list holds, from SQL alone (nothing materialised): whether it is an array of objects with a string `name` and `type` (exactly when
   *  `schemaFieldJsonFormat` reads it; the check [[DataSourceReadOps.findByIdForRunInternal]] makes), and when it is, its entry count and the characters of
   *  all its names, counted in UTF-16 units (a code point outside the Basic Multilingual Plane is 2: `2 * length(name)` less the length with those removed), the unit
   *  a JVM string costs and the unit [[readStoredSchemaProjectedOwned]] compares in, so the claim never undercounts what is held and an unchanged list is never
   *  found grown. `None`: the source is absent or not the caller's. The shape check is evaluated first (`jsonb_array_length` raises on a non-array). */
  def storedSchemaSizeOwned(id: DataSourceId, user: AuthenticatedUser): Future[Option[StoredSchemaSize]] = {
    val action = sql"""SELECT shape.ok,
                              CASE WHEN shape.ok THEN jsonb_array_length(d.inferred_schema) ELSE 0 END,
                              CASE WHEN shape.ok THEN (SELECT COALESCE(SUM(2 * length(e.v->>'name') - length(regexp_replace(e.v->>'name', '[\U00010000-\U0010FFFF]', '', 'g'))), 0) FROM jsonb_array_elements(d.inferred_schema) AS e(v)) ELSE 0 END
                       FROM data_sources d,
                            LATERAL (SELECT CASE WHEN jsonb_typeof(d.inferred_schema) = 'array' THEN NOT EXISTS (
                                       SELECT 1 FROM jsonb_array_elements(d.inferred_schema) AS c(v)
                                       WHERE jsonb_typeof(v) <> 'object' OR jsonb_typeof(v->'name') IS DISTINCT FROM 'string' OR jsonb_typeof(v->'type') IS DISTINCT FROM 'string')
                                     ELSE false END AS ok) AS shape
                       WHERE d.id = ${id.value} AND d.owner_id = ${user.id.value}::uuid""".as[(Boolean, Int, Long)].headOption
    ctx.withUserContext(user.id.value)(action).map(_.map { case (ok, columns, chars) => StoredSchemaSize(ok, columns, chars) })
  }

  /** D2: the stored list as the whole parse would build it, streamed: `jsonb_array_elements(inferred_schema) WITH ORDINALITY` projected to `name`, raw `type`
   *  and `nullable`, read through a forward-only statement with a bounded fetch size (the surrounding transaction turns the Postgres driver's cursor on) and
   *  folded straight into a builder, so neither the jsonb text, a spray AST nor a buffered result set is ever in memory. Each entry goes through
   *  [[schemaFieldOf]], the function `schemaFieldJsonFormat.read` uses. The caller has checked the shape ([[storedSchemaSizeOwned]]); `maxColumns` and
   *  `maxNameChars` are the counts it claimed for: a list that grew past either since (a concurrent refresh) stops the read at once with
   *  [[StoredSchemaRead.Grew]], holding nothing. `None` when the source is absent or not the caller's. */
  def readStoredSchemaProjectedOwned(id: DataSourceId, user: AuthenticatedUser, maxColumns: Int, maxNameChars: Long): Future[Option[StoredSchemaRead]] = {
    SchemaParseCounters.projectedReadHook(id.value, user.id.value)
    val ownerUuid = UUID.fromString(user.id.value)
    val read = SimpleDBIO[Option[StoredSchemaRead]] { session =>
      val stmt = session.connection.prepareStatement(StoredSchemaProjectionSql, ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY)
      try {
        stmt.setFetchSize(StoredSchemaFetchSize)
        stmt.setString(1, id.value)
        stmt.setObject(2, ownerUuid)
        val rs = stmt.executeQuery()
        try {
          val out        = new VectorBuilder[SchemaField]
          var columns    = 0
          var nameChars  = 0L
          var found      = false
          var grew       = false
          while (!grew && rs.next()) {
            found = true
            val name = rs.getString(1)
            if (name != null) { // a list with no entries yields one all-null row (the LEFT JOIN of the statement), never an entry
              columns += 1
              nameChars += name.length
              if (columns > maxColumns || nameChars > maxNameChars) grew = true
              else {
                val flag     = rs.getBoolean(3)
                val nullable = if (rs.wasNull()) None else Some(flag) // `wasNull` answers for the LAST column read, so it is asked before any other read
                out += schemaFieldOf(name, rs.getString(2).intern(), nullable)
              }
            }
          }
          if (grew) Some(StoredSchemaRead.Grew) else if (found) Some(StoredSchemaRead.Fields(out.result())) else None
        } finally rs.close()
      } finally stmt.close()
    }
    ctx.withUserContext(user.id.value)(read)
  }
}

private[sources] object DataSourceStoredSchemaOps {

  /** Rows per fetch of the projected read: bounds what the driver buffers (a few thousand short rows). */
  val StoredSchemaFetchSize: Int = 2000

  /** One row per entry in array order; an empty list yields one row of nulls (the source exists), an absent or foreign source none. */
  val StoredSchemaProjectionSql: String =
    """SELECT e.v->>'name', e.v->>'type', CASE WHEN jsonb_typeof(e.v->'nullable') = 'boolean' THEN (e.v->>'nullable')::boolean END
      |FROM data_sources d LEFT JOIN LATERAL jsonb_array_elements(d.inferred_schema) WITH ORDINALITY AS e(v, ord) ON true
      |WHERE d.id = ? AND d.owner_id = ?
      |ORDER BY e.ord""".stripMargin
}

/** The counts [[DataSourceStoredSchemaOps.storedSchemaSizeOwned]] returns; `columns` and `nameChars` are 0 when `shapeOk` is false. */
final case class StoredSchemaSize(shapeOk: Boolean, columns: Int, nameChars: Long)

/** What [[DataSourceStoredSchemaOps.readStoredSchemaProjectedOwned]] found: the entries, or that the list grew past its precount. */
sealed trait StoredSchemaRead
object StoredSchemaRead {
  final case class Fields(fields: Vector[SchemaField]) extends StoredSchemaRead
  case object Grew                                      extends StoredSchemaRead
}
