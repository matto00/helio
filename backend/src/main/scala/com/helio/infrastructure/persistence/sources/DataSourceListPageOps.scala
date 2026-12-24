package com.helio.infrastructure.persistence.sources

import com.helio.domain.engine.PipelineAnalyzeService.schemaFieldOf
import com.helio.domain.engine.SchemaField
import com.helio.domain.model._
import slick.jdbc.PostgresProfile.api._

import java.sql.{Connection, PreparedStatement, ResultSet}
import java.time.Instant
import java.util.UUID
import scala.collection.immutable.VectorBuilder
import scala.collection.mutable
import scala.concurrent.Future

/** HEL-2239 D5: the reads behind the responses that carry source column lists straight from storage (the sources list and a rename's answer). One
 *  transaction reads the rows, counts every list and reads the lists the caller chooses to hold; the rest are read later, one batch at a time, each batch
 *  requiring the row version the counts were taken at. Everything here is the owner's own view (user context and `owner_id`). */
private[sources] trait DataSourceListPageOps { self: DataSourceRepository =>

  import DataSourceRepository._
  import DataSourceListPageOps._

  /** The rows `select` names, each with its list's counts, and the lists `upFront` picks from them. A list of more than `countNamesUpTo` columns is only
   *  measured by its length: its names are not counted and its entries not checked. `None`: a source changed or vanished between the statements, so the
   *  caller reads again. A list found badly shaped is left to [[DataSourceStoredSchemaOps.readStoredSchemaColumn]]. */
  def readSourceList(
      user: AuthenticatedUser,
      select: SourceListSelect,
      countNamesUpTo: Int,
      upFront: Vector[CountedSource] => Set[DataSourceId]
  ): Future[Option[SourceListRead]] = {
    val ownerUuid = UUID.fromString(user.id.value)
    val owned     = table.filter(_.ownerId === ownerUuid)
    val rows: DBIO[(Int, Seq[DataSourceRow])] = select match {
      case SourceListSelect.Paged(page, tag) =>
        val base = tag.fold(owned)(t => owned.filter(_.tag === t))
        // HEL-1022: sorted on the column the UI labels "Updated".
        base.length.result.zip(base.sortBy(_.updatedAt.desc).drop(page.offset).take(page.limit).result)
      case SourceListSelect.Single(id) => owned.filter(_.id === id.value).result.map(found => (found.size, found))
    }
    ctx.withUserContext(user.id.value)(rows.flatMap { case (total, found) =>
      SimpleDBIO[Option[SourceListRead]] { session =>
        val connection = session.connection
        val sources    = found.map(rowToDomain).toVector
        countedOn(connection, ownerUuid, sources, countNamesUpTo).flatMap { counted =>
          val chosen = upFront(counted)
          val limits = counted.collect { case c if chosen(c.source.id) => c.source.id -> c.size }.toMap
          storedListsOn(connection, Some(ownerUuid), limits) match {
            // Checked again after the lists were read: an unchanged version means the lists are the counted ones.
            case StoredSchemaRead.Lists(lists) if unchanged(connection, ownerUuid, counted.filter(c => chosen(c.source.id))) =>
              Some(SourceListRead(counted, lists, total))
            case _ => None
          }
        }
      }
    })
  }

  /** Several whole lists, in the order given, from ONE statement. `None`: a source is no longer at the version it was counted at (changed, grown or
   *  deleted), so what was read is not the list the response started with. */
  def readWholeLists(user: AuthenticatedUser, lists: Vector[CountedList]): Future[Option[Vector[Vector[SchemaField]]]] =
    streamed(user, WholeListsSql) { (connection, stmt, owner) =>
      stmt.setArray(1, connection.createArrayOf("text", lists.map(_.id.value: AnyRef).toArray))
      stmt.setArray(2, connection.createArrayOf("text", lists.map(_.version: AnyRef).toArray))
      stmt.setObject(3, owner)
    } { rs =>
      val built     = Array.fill(lists.size)(new VectorBuilder[SchemaField])
      val columns   = new Array[Int](lists.size)
      val nameChars = new Array[Long](lists.size)
      var grew      = false
      while (!grew && rs.next()) {
        val k    = rs.getInt(5) - 1
        val name = rs.getString(1)
        columns(k) += 1
        nameChars(k) += name.length
        if (columns(k) > lists(k).columns || nameChars(k) > lists(k).nameChars) grew = true
        else built(k) += entry(rs, name)
      }
      if (grew || lists.indices.exists(k => columns(k) != lists(k).columns)) None else Some(built.iterator.map(_.result()).toVector)
    }

  /** A segment of one wide list from ordinal `from` (0-based): at most `maxColumns` entries, ended early once `maxNameChars` name characters are passed
   *  (always at least one entry). `None`: the source is no longer at `version`, or an entry has no string `name` and `type`. */
  def readListRange(
      user: AuthenticatedUser,
      id: DataSourceId,
      version: String,
      from: Int,
      length: Int,
      maxColumns: Int,
      maxNameChars: Long
  ): Future[Option[Vector[SchemaField]]] = {
    val wanted = math.min(maxColumns, length - from)
    streamed(user, RangeSql) { (_, stmt, owner) =>
      stmt.setInt(1, from)
      stmt.setInt(2, from + wanted - 1)
      stmt.setString(3, id.value)
      stmt.setObject(4, owner)
      stmt.setString(5, version)
    } { rs =>
      val built  = new VectorBuilder[SchemaField]
      var count  = 0
      var chars  = 0L
      var badRow = false
      while (!badRow && chars < maxNameChars && rs.next()) {
        if (!rs.getBoolean(5)) badRow = true
        else {
          val name = rs.getString(1)
          count += 1
          chars += name.length
          built += entry(rs, name)
        }
      }
      // Fewer entries than asked for without the names filling the segment: not the list that was counted.
      if (badRow || (count < wanted && chars < maxNameChars)) None else Some(built.result())
    }
  }

  private def streamed[A](user: AuthenticatedUser, sql: String)(bind: (Connection, PreparedStatement, UUID) => Unit)(read: ResultSet => A): Future[A] = {
    val owner = UUID.fromString(user.id.value)
    ctx.withUserContext(user.id.value)(SimpleDBIO[A] { session =>
      val connection = session.connection
      val stmt       = connection.prepareStatement(sql, ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY)
      try {
        stmt.setFetchSize(DataSourceStoredSchemaOps.StoredSchemaFetchSize)
        bind(connection, stmt, owner)
        val rs = stmt.executeQuery()
        try read(rs)
        finally rs.close()
      } finally stmt.close()
    })
  }

  /** The entry of a row of (name, type, nullable). */
  private def entry(rs: ResultSet, name: String): SchemaField = {
    val flag     = rs.getBoolean(3)
    val nullable = if (rs.wasNull()) None else Some(flag)
    schemaFieldOf(name, rs.getString(2).intern(), nullable)
  }

  /** Every row's list counted. `None`: a row changed or vanished since it was read. */
  private def countedOn(connection: Connection, owner: UUID, sources: Vector[DataSource], countNamesUpTo: Int): Option[Vector[CountedSource]] =
    if (sources.isEmpty) Some(Vector.empty)
    else {
      val stmt   = connection.prepareStatement(CountSql)
      val counts = mutable.Map.empty[DataSourceId, (Instant, Boolean, String, Int, Long)]
      try {
        stmt.setInt(1, countNamesUpTo)
        stmt.setArray(2, connection.createArrayOf("text", sources.map(_.id.value: AnyRef).toArray))
        stmt.setObject(3, owner)
        val rs = stmt.executeQuery()
        try
          while (rs.next())
            counts(DataSourceId(rs.getString(1))) = (rs.getTimestamp(2).toInstant, rs.getBoolean(4), rs.getString(3), rs.getInt(5), rs.getLong(6))
        finally rs.close()
      } finally stmt.close()
      val matched = sources.flatMap { source =>
        counts.get(source.id).filter(_._1 == source.updatedAt).map { case (_, shapeOk, version, columns, nameChars) =>
          CountedSource(source, shapeOk, version, columns, nameChars)
        }
      }
      Some(matched).filter(_.size == sources.size)
    }

  private def unchanged(connection: Connection, owner: UUID, sources: Vector[CountedSource]): Boolean =
    sources.isEmpty || {
      val stmt = connection.prepareStatement(VersionSql)
      try {
        stmt.setArray(1, connection.createArrayOf("text", sources.map(_.source.id.value: AnyRef).toArray))
        stmt.setArray(2, connection.createArrayOf("text", sources.map(_.version: AnyRef).toArray))
        stmt.setObject(3, owner)
        val rs = stmt.executeQuery()
        try rs.next() && rs.getInt(1) == sources.size
        finally rs.close()
      } finally stmt.close()
    }
}

private[sources] object DataSourceListPageOps {

  /** One row per source: whether it is an array (with a string `name` and `type` in every entry, where the entries are looked at), its length, and the name
   *  characters in UTF-16 units. Only a list of at most `?` columns is expanded; `OFFSET 0` keeps the array test once per source. */
  val CountSql: String =
    """SELECT d.id, d.updated_at, d.updated_at::text,
      |       doc.len IS NOT NULL AND COALESCE(bool_and(jsonb_typeof(e.v) = 'object' AND jsonb_typeof(e.v->'name') IS NOT DISTINCT FROM 'string'
      |                                                 AND jsonb_typeof(e.v->'type') IS NOT DISTINCT FROM 'string') FILTER (WHERE e.v IS NOT NULL), true),
      |       COALESCE(doc.len, 0),
      |       COALESCE(SUM(""".stripMargin + DataSourceStoredSchemaOps.Utf16Length + """), 0)::bigint
      |FROM data_sources d
      |CROSS JOIN LATERAL (SELECT CASE WHEN jsonb_typeof(d.inferred_schema) = 'array' THEN jsonb_array_length(d.inferred_schema) END AS len OFFSET 0) AS doc
      |LEFT JOIN LATERAL jsonb_array_elements(CASE WHEN doc.len <= ? THEN d.inferred_schema ELSE '[]'::jsonb END) AS e(v) ON true
      |WHERE d.id = ANY(?) AND d.owner_id = ?
      |GROUP BY d.id, d.updated_at, doc.len""".stripMargin

  private val VersionSql: String =
    """SELECT count(*)::int FROM data_sources d
      |JOIN unnest(?::text[], ?::text[]) AS b(id, version) ON d.id = b.id AND d.updated_at::text = b.version
      |WHERE d.owner_id = ?""".stripMargin

  private val Entry: String =
    "e.v->>'name', e.v->>'type', CASE WHEN jsonb_typeof(e.v->'nullable') = 'boolean' THEN (e.v->>'nullable')::boolean END"

  /** Several whole lists in one statement, each required to be at its counted version, streamed in (list, ordinal) order. */
  private val WholeListsSql: String =
    "SELECT " + Entry + """, e.ord, b.k::int
      |FROM unnest(?::text[], ?::text[]) WITH ORDINALITY AS b(id, version, k)
      |JOIN data_sources d ON d.id = b.id AND d.updated_at::text = b.version AND d.owner_id = ?
      |CROSS JOIN LATERAL jsonb_array_elements(d.inferred_schema) WITH ORDINALITY AS e(v, ord)
      |ORDER BY b.k, e.ord""".stripMargin

  /** One range of ordinals of one list at its counted version, with each entry's shape (never checked before for a wide list). */
  private val RangeSql: String =
    "SELECT " + Entry + """, e.ord,
      |       jsonb_typeof(e.v) = 'object' AND jsonb_typeof(e.v->'name') IS NOT DISTINCT FROM 'string'
      |                                    AND jsonb_typeof(e.v->'type') IS NOT DISTINCT FROM 'string'
      |FROM data_sources d
      |CROSS JOIN LATERAL jsonb_array_elements(jsonb_path_query_array(d.inferred_schema, '$[$lo to $hi]', jsonb_build_object('lo', ?::int, 'hi', ?::int)))
      |     WITH ORDINALITY AS e(v, ord)
      |WHERE d.id = ? AND d.owner_id = ? AND d.updated_at::text = ?
      |ORDER BY e.ord""".stripMargin
}

/** Which rows a sources-list answer is built from. */
sealed trait SourceListSelect
object SourceListSelect {
  final case class Paged(page: Page, tag: Option[String]) extends SourceListSelect
  final case class Single(id: DataSourceId)               extends SourceListSelect
}

/** One whole stored list, by its counts and the row version they were taken at. */
final case class CountedList(id: DataSourceId, columns: Int, nameChars: Long, version: String)

/** A source row with what its stored list holds. `nameChars` is 0 for a list too long to have its names counted. */
final case class CountedSource(source: DataSource, shapeOk: Boolean, version: String, columns: Int, nameChars: Long) {
  def size: StoredSchemaSize = StoredSchemaSize(shapeOk, columns, nameChars, version)
  def list: CountedList      = CountedList(source.id, columns, nameChars, version)
}

final case class SourceListRead(sources: Vector[CountedSource], lists: Map[DataSourceId, Vector[SchemaField]], total: Int)
