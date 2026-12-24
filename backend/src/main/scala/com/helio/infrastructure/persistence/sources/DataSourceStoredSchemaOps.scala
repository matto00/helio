package com.helio.infrastructure.persistence.sources

import com.helio.domain.engine.PipelineAnalyzeService.schemaFieldOf
import com.helio.domain.engine.SchemaField
import com.helio.domain.model.{AuthenticatedUser, DataSourceId, UserId}
import slick.jdbc.PostgresProfile.api._

import java.sql.{Connection, ResultSet}
import java.util.UUID
import scala.collection.immutable.VectorBuilder
import scala.concurrent.Future

/** HEL-2238, HEL-2239 D2: the reads of stored `inferred_schema` lists, none of which parses a whole column. A Sleeper-sized list parses to ~375-390 MiB
 *  (HEL-2215), above the 352 MiB rows pool, so (HEL-2239 D1) a row read takes no list at all, and a caller that does need lists streams them as a SQL
 *  projection of their entries, after one claim sized from [[storedSchemaSizes]]'s counts. Both reads are one statement for any number of ids, in the
 *  [[SchemaScope]] the caller names, which is exactly the scope of the row read it goes with. */
private[sources] trait DataSourceStoredSchemaOps { self: DataSourceRepository =>

  import DataSourceRepository._
  import DataSourceStoredSchemaOps.{StoredSchemaFetchSize, projectionSql, sizeSql}

  /** What each stored list holds, from SQL alone (nothing materialised): whether it is an array of objects with a string `name` and `type` (exactly when
   *  `schemaFieldJsonFormat` reads it; the check [[DataSourceReadOps.findByIdForRunInternal]] makes), and when it is, its entry count and the characters of
   *  all its names, counted in UTF-16 units (a code point outside the Basic Multilingual Plane is 2), the unit a JVM string costs and the unit
   *  [[readStoredSchemas]] compares in, so the claim never undercounts what is held and an unchanged list is never found grown. A source that is absent,
   *  or not visible in `scope`, is absent from the map. */
  def storedSchemaSizes(ids: Set[DataSourceId], scope: SchemaScope): Future[Map[DataSourceId, StoredSchemaSize]] =
    if (ids.isEmpty) Future.successful(Map.empty)
    else
      inScope(scope) { connection =>
        val stmt = connection.prepareStatement(sizeSql(ownerOf(scope).isDefined))
        try {
          stmt.setArray(1, connection.createArrayOf("text", ids.iterator.map(_.value: AnyRef).toArray))
          ownerOf(scope).foreach(owner => stmt.setObject(2, owner))
          val rs = stmt.executeQuery()
          try {
            val out = Map.newBuilder[DataSourceId, StoredSchemaSize]
            while (rs.next()) out += DataSourceId(rs.getString(1)) -> StoredSchemaSize(rs.getBoolean(2), rs.getInt(3), rs.getLong(4), rs.getString(5))
            out.result()
          } finally rs.close()
        } finally stmt.close()
      }

  /** [[readStoredSchemas]]'s projected read on a connection the caller holds, inside its own transaction (the sources list page). */
  private[sources] def storedListsOn(connection: Connection, owner: Option[UUID], limits: Map[DataSourceId, StoredSchemaSize]): StoredSchemaRead =
    if (limits.isEmpty) StoredSchemaRead.Lists(Map.empty)
    else {
      val stmt = connection.prepareStatement(projectionSql(owner.isDefined), ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY)
      try {
        stmt.setFetchSize(StoredSchemaFetchSize)
        stmt.setArray(1, connection.createArrayOf("text", limits.keys.iterator.map(_.value: AnyRef).toArray))
        owner.foreach(o => stmt.setObject(2, o))
        val rs = stmt.executeQuery()
        try collect(rs, limits)
        finally rs.close()
      } finally stmt.close()
    }

  /** The stored lists as the whole parse would build them, streamed: `jsonb_array_elements(inferred_schema) WITH ORDINALITY` projected to `name`, raw `type`
   *  and `nullable`, read through a forward-only statement with a bounded fetch size (the surrounding transaction turns the Postgres driver's cursor on) and
   *  folded straight into one builder per source, so neither the jsonb text, a spray AST nor a buffered result set is ever in memory. Each entry goes through
   *  [[schemaFieldOf]], the function `schemaFieldJsonFormat.read` uses. The caller has checked the shapes ([[storedSchemaSizes]]); `limits` are the counts
   *  it claimed for: a list that grew past either since (a concurrent refresh) stops the read at once with [[StoredSchemaRead.Grew]], holding nothing.
   *  A source that is absent or not visible in `scope` is absent from the result. */
  def readStoredSchemas(scope: SchemaScope, limits: Map[DataSourceId, StoredSchemaSize]): Future[StoredSchemaRead] =
    if (limits.isEmpty) Future.successful(StoredSchemaRead.Lists(Map.empty))
    else inScope(scope)(connection => storedListsOn(connection, ownerOf(scope), limits))

  private def collect(rs: ResultSet, limits: Map[DataSourceId, StoredSchemaSize]): StoredSchemaRead = {
    val lists     = Map.newBuilder[DataSourceId, Vector[SchemaField]]
    var current   = Option.empty[(DataSourceId, StoredSchemaSize)]
    var fields    = new VectorBuilder[SchemaField]
    var columns   = 0
    var nameChars = 0L
    var grew      = false
    def finish(): Unit = current.foreach { case (id, _) => lists += id -> fields.result() }
    while (!grew && rs.next()) { // ordered by source id, then element
      val id = DataSourceId(rs.getString(1))
      if (!current.exists(_._1 == id)) {
        finish()
        SchemaParseCounters.projectedReadHook(id.value, rs.getString(2))
        current = Some(id -> limits(id))
        fields = new VectorBuilder[SchemaField]
        columns = 0
        nameChars = 0L
      }
      val name = rs.getString(3)
      if (name != null) { // a list with no entries yields one row of nulls (the LEFT JOIN of the statement), never an entry
        columns += 1
        nameChars += name.length
        val limit = current.get._2
        if (columns > limit.columns || nameChars > limit.nameChars) grew = true
        else {
          val flag     = rs.getBoolean(5)
          val nullable = if (rs.wasNull()) None else Some(flag) // `wasNull` answers for the LAST column read, so it is asked before any other read
          fields += schemaFieldOf(name, rs.getString(4).intern(), nullable)
        }
      }
    }
    if (grew) StoredSchemaRead.Grew
    else {
      finish()
      StoredSchemaRead.Lists(lists.result())
    }
  }

  /** The whole-column read, explicit (D1): only for a stored list that does not map ([[StoredSchemaSize.shapeOk]] false), which then fails in the column
   *  mapper exactly as the whole-row read used to. `None`: absent or not visible in `scope`. */
  def readStoredSchemaColumn(id: DataSourceId, scope: SchemaScope): Future[Option[Vector[SchemaField]]] = {
    val byId  = table.filter(_.id === id.value)
    val query = ownerOf(scope).fold(byId)(owner => byId.filter(_.ownerId === owner)).map(_.inferredSchema).result.headOption
    scope match {
      case SchemaScope.Owned(user) => ctx.withUserContext(user.id.value)(query)
      // withSystemContext: the caller's access to the pipeline that names this source is already established (the row read it goes with).
      case _ => ctx.withSystemContext(query)
    }
  }

  private def ownerOf(scope: SchemaScope): Option[UUID] = scope match {
    case SchemaScope.Owned(user)      => Some(UUID.fromString(user.id.value))
    case SchemaScope.OwnedBy(ownerId) => Some(UUID.fromString(ownerId.value))
    case SchemaScope.Internal         => None
  }

  private def inScope[R](scope: SchemaScope)(read: Connection => R): Future[R] = {
    val action = SimpleDBIO[R](session => read(session.connection))
    scope match {
      case SchemaScope.Owned(user) => ctx.withUserContext(user.id.value)(action)
      // withSystemContext: `OwnedBy` keeps the owner's own view by its `owner_id` predicate; `Internal` goes with `findByIdInternal`, whose caller has
      // already established access to what names the source.
      case _ => ctx.withSystemContext(action)
    }
  }
}

private[sources] object DataSourceStoredSchemaOps {

  /** Rows per fetch of the projected read: bounds what the driver buffers (a few thousand short rows). */
  val StoredSchemaFetchSize: Int = 2000

  private def ownerPredicate(owned: Boolean): String = if (owned) " AND d.owner_id = ?" else ""

  /** A name's length in UTF-16 units. The surrogate regexp runs only for a name whose byte length differs from its length (one with a character outside
   *  ASCII): the same value, without a regexp per column. Not an interpolated string: the regexp's escapes are Postgres's. */
  val Utf16Length: String =
    """CASE WHEN octet_length(e.v->>'name') = length(e.v->>'name') THEN length(e.v->>'name')
      |     ELSE 2 * length(e.v->>'name') - length(regexp_replace(e.v->>'name', '[\U00010000-\U0010FFFF]', '', 'g')) END""".stripMargin

  /** One row per visible source, its list expanded ONCE: shape, entry count and name characters come from the same aggregate (both counts 0 for a bad
   *  shape). The array test is fenced with `OFFSET 0`, and an aggregate is never inlined, so nothing is evaluated once per use. */
  def sizeSql(owned: Boolean): String =
    """SELECT d.id, a.ok, CASE WHEN a.ok THEN a.entries ELSE 0 END, CASE WHEN a.ok THEN a.chars ELSE 0 END, d.updated_at::text
      |FROM data_sources d
      |CROSS JOIN LATERAL (SELECT jsonb_typeof(d.inferred_schema) = 'array' AS is_array OFFSET 0) AS t
      |CROSS JOIN LATERAL (
      |  SELECT t.is_array AND COALESCE(bool_and(jsonb_typeof(e.v) = 'object' AND jsonb_typeof(e.v->'name') IS NOT DISTINCT FROM 'string'
      |                                          AND jsonb_typeof(e.v->'type') IS NOT DISTINCT FROM 'string'), true) AS ok,
      |         count(e.v)::int AS entries,
      |         COALESCE(SUM(""".stripMargin + Utf16Length + """), 0)::bigint AS chars
      |  FROM jsonb_array_elements(CASE WHEN t.is_array THEN d.inferred_schema ELSE '[]'::jsonb END) AS e(v)) AS a
      |WHERE d.id = ANY(?)""".stripMargin + ownerPredicate(owned)

  /** One row per entry, ordered by source then array order; an empty list yields one row of nulls (the source exists), an absent or foreign source none. */
  def projectionSql(owned: Boolean): String =
    """SELECT d.id, d.owner_id::text, e.v->>'name', e.v->>'type', CASE WHEN jsonb_typeof(e.v->'nullable') = 'boolean' THEN (e.v->>'nullable')::boolean END
      |FROM data_sources d LEFT JOIN LATERAL jsonb_array_elements(d.inferred_schema) WITH ORDINALITY AS e(v, ord) ON true
      |WHERE d.id = ANY(?)""".stripMargin + ownerPredicate(owned) + "\nORDER BY d.id, e.ord"
}

/** Whose view a stored list is read in: the scopes of `findByIdOwned`, `findByIdOwnedByInternal` and `findByIdInternal`. */
sealed trait SchemaScope
object SchemaScope {
  /** The calling user's context plus the `owner_id` predicate. */
  final case class Owned(user: AuthenticatedUser) extends SchemaScope
  /** System context plus the `owner_id` predicate: the named owner's own view, without impersonating them. */
  final case class OwnedBy(ownerId: UserId) extends SchemaScope
  /** System context, no owner filter. */
  case object Internal extends SchemaScope
}

/** The counts [[DataSourceStoredSchemaOps.storedSchemaSizes]] returns; `columns` and `nameChars` are 0 when `shapeOk` is false. `version` is the row's
 *  `updated_at` as the database prints it, for a later statement that must see the same list (the drift comparison). */
final case class StoredSchemaSize(shapeOk: Boolean, columns: Int, nameChars: Long, version: String = "")

/** What [[DataSourceStoredSchemaOps.readStoredSchemas]] found: the lists, or that one grew past its precount. */
sealed trait StoredSchemaRead
object StoredSchemaRead {
  final case class Lists(lists: Map[DataSourceId, Vector[SchemaField]]) extends StoredSchemaRead
  case object Grew                                                      extends StoredSchemaRead
}
