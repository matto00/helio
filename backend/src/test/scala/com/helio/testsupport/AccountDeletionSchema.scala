package com.helio.testsupport

import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._
import spray.json._

import scala.concurrent.{ExecutionContext, Future}

/** HEL-562 D15: which tables hold user data, read from the migrated schema, and which rows of them are one account's. The
 *  coverage spec and the comparison of the staying user's rows share it, so a new table is forgotten by neither. */
object AccountDeletionSchema {

  /** Tables that refer to no user, directly or through another table. */
  val noUserData: Map[String, String] = Map(
    "flyway_schema_history"        -> "the migration log",
    "hel904_migration_counts"      -> "counts only",
    "hel913_migration_counts"      -> "counts only",
    "oauth_states"                 -> "sign-in states before any account is known",
    "product_active_users_daily"   -> "daily totals",
    "product_event_daily"          -> "daily totals",
    "product_event_property_daily" -> "daily totals",
    "product_rollup_state"         -> "a watermark",
    "product_ttfd_daily"           -> "daily totals",
    "account_deletions"            -> "the job itself: written by the request, goes with the user row"
  )

  /** Tables without a foreign-key path to `users` that hold user data. */
  val withoutForeignKey: Set[String] = Set(
    "node_snapshots", "login_attempts", "stored_object_deletions", "audit_events", "hel1387_dropped_output_config_keys",
    "hel1410_migrated_output_formats", "hel904_dropped_field_mapping_slots"
  )

  val allTablesQuery: String = "SELECT tablename FROM pg_tables WHERE schemaname = 'public'"

  val reachingUsersQuery: String =
    """WITH RECURSIVE reach(t) AS (
         SELECT 'users'::regclass::oid
         UNION SELECT c.conrelid FROM pg_constraint c JOIN reach r ON c.confrelid = r.t WHERE c.contype = 'f')
       SELECT relname::text FROM pg_class JOIN reach ON reach.t = pg_class.oid"""

  /** Every table that can hold a row of an account. */
  def userTables(reachingUsers: Set[String]): Set[String] = (reachingUsers ++ withoutForeignKey) - "account_deletions"

  private final case class Link(child: String, childColumns: Seq[String], parent: String, parentColumns: Seq[String])

  /** References by id that no foreign key declares. */
  private val softLinks: Seq[Link] = Seq(
    Link("resource_permissions", Seq("resource_id"), "dashboards", Seq("id")),
    Link("resource_permissions", Seq("resource_id"), "pipelines", Seq("id")),
    Link("node_snapshots", Seq("pipeline_id"), "pipelines", Seq("id")),
    Link("audit_events", Seq("actor_user_id"), "users", Seq("id")),
    Link("hel1387_dropped_output_config_keys", Seq("output_id"), "outputs", Seq("id")),
    Link("hel1410_migrated_output_formats", Seq("output_id"), "outputs", Seq("id")),
    Link("hel904_dropped_field_mapping_slots", Seq("panel_id"), "panels", Seq("id"))
  )

  /** Every row of `userId`'s account, keyed `table/id` (the primary key where a table has no `id`), as column -> value: the
   *  user row and, transitively, every row that refers to one already found. `also` adds the rows that refer to nothing. */
  def rowsOf(db: JdbcBackend.Database, userId: String, also: (String, Map[String, JsValue]) => Boolean)(implicit
      ec: ExecutionContext
  ): Future[Map[String, Map[String, String]]] = {
    def strings(query: String) = db.run(sql"#$query".as[String])
    val foreignKeys = db.run(
      sql"""SELECT c.conrelid::regclass::text, c.confrelid::regclass::text,
                   string_agg(a.attname, ',' ORDER BY k.n), string_agg(f.attname, ',' ORDER BY k.n)
            FROM pg_constraint c
            CROSS JOIN LATERAL unnest(c.conkey, c.confkey) WITH ORDINALITY AS k(child, parent, n)
            JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = k.child
            JOIN pg_attribute f ON f.attrelid = c.confrelid AND f.attnum = k.parent
            WHERE c.contype = 'f' GROUP BY c.oid, c.conrelid, c.confrelid""".as[(String, String, String, String)]
    )
    val primaryKeys = db.run(
      sql"""SELECT c.relname::text, a.attname::text FROM pg_index i
            JOIN pg_class c ON c.oid = i.indrelid JOIN pg_namespace n ON n.oid = c.relnamespace
            JOIN pg_attribute a ON a.attrelid = c.oid AND a.attnum = ANY(i.indkey)
            WHERE i.indisprimary AND n.nspname = 'public' ORDER BY 1, a.attnum""".as[(String, String)]
    )
    for {
      reaching <- strings(reachingUsersQuery)
      tables    = userTables(reaching.toSet).toVector.sorted
      rows     <- Future.traverse(tables)(table => strings(s"SELECT to_jsonb(t)::text FROM $table t").map(found =>
                    table -> found.map(_.parseJson.asJsObject.fields)))
      fks      <- foreignKeys
      pks      <- primaryKeys
    } yield {
      val all   = rows.toMap
      val links = softLinks ++ fks.map { case (child, parent, columns, referred) =>
        Link(child, columns.split(",").toSeq, parent, referred.split(",").toSeq)
      }
      val start = all.map { case (table, found) =>
        table -> found.filter(row => (table == "users" && row("id") == JsString(userId)) || also(table, row)).toSet
      }
      def grow(mine: Map[String, Set[Map[String, JsValue]]]): Map[String, Set[Map[String, JsValue]]] = {
        val next = links.foldLeft(mine) { (acc, link) =>
          val referred = acc.getOrElse(link.parent, Set.empty).map(row => link.parentColumns.map(row))
          val children = all.getOrElse(link.child, Vector.empty).filter(row => referred.contains(link.childColumns.map(row)))
          if (children.isEmpty) acc else acc.updated(link.child, acc.getOrElse(link.child, Set.empty) ++ children)
        }
        if (next == mine) mine else grow(next)
      }
      val keyColumns = pks.groupMap(_._1)(_._2)
      grow(start).flatMap { case (table, found) =>
        found.map { row =>
          val columns = if (row.contains("id")) Seq("id") else keyColumns.getOrElse(table, row.keys.toSeq.sorted)
          val key     = columns.map(row(_) match { case JsString(s) => s; case other => other.compactPrint }).mkString(":")
          s"$table/$key" -> row.map { case (column, value) => column -> value.compactPrint }
        }
      }
    }
  }
}
