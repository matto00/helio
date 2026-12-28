package com.helio.testkit

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres

import java.sql.Connection
import scala.collection.immutable.ListMap

/** HEL-2301: what a migrated database consists of, by NAME (never by OID), one section per kind, so a copy
 *  of the prepared cluster can be compared with a database migrated from empty. */
object CatalogDump {

  private val UserSchemas = "n.nspname NOT LIKE 'pg\\_%' AND n.nspname <> 'information_schema'"
  private val Relations   = s"pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace WHERE $UserSchemas"

  /** Settings that name the instance itself. */
  private val InstanceSettings =
    Seq("port", "data_directory", "config_file", "hba_file", "ident_file", "external_pid_file", "log_directory", "unix_socket_directories")

  /** Each query returns one row per object; every selected column is part of the comparison. */
  private val queries: ListMap[String, String] = ListMap(
    "roles" ->
      """SELECT rolname, rolsuper, rolinherit, rolcreaterole, rolcreatedb, rolcanlogin, rolreplication, rolbypassrls,
        |       rolconnlimit, rolvaliduntil, rolpassword IS NULL FROM pg_authid ORDER BY 1""".stripMargin,
    "memberships" ->
      """SELECT r.rolname, m.rolname, a.admin_option FROM pg_auth_members a
        |JOIN pg_roles r ON r.oid = a.roleid JOIN pg_roles m ON m.oid = a.member ORDER BY 1, 2""".stripMargin,
    "role-and-database-settings" ->
      """SELECT coalesce(r.rolname, '-'), coalesce(d.datname, '-'), s.setconfig FROM pg_db_role_setting s
        |LEFT JOIN pg_roles r ON r.oid = s.setrole LEFT JOIN pg_database d ON d.oid = s.setdatabase ORDER BY 1, 2""".stripMargin,
    "databases" ->
      """SELECT datname, pg_get_userbyid(datdba), pg_encoding_to_char(encoding), datcollate, datctype, datacl,
        |       datistemplate, datallowconn, datconnlimit FROM pg_database ORDER BY 1""".stripMargin,
    "schemas" -> s"SELECT n.nspname, pg_get_userbyid(n.nspowner), n.nspacl FROM pg_namespace n WHERE $UserSchemas ORDER BY 1",
    "relations" ->
      s"""SELECT n.nspname, c.relname, c.relkind, pg_get_userbyid(c.relowner), c.relacl, c.relrowsecurity, c.relforcerowsecurity,
         |       c.reloptions, c.relpersistence, c.relreplident FROM $Relations ORDER BY 1, 2""".stripMargin,
    "columns" ->
      s"""SELECT n.nspname, c.relname, a.attnum, a.attname, format_type(a.atttypid, a.atttypmod), a.attnotnull,
         |       pg_get_expr(d.adbin, d.adrelid), a.attacl, a.attidentity, a.attgenerated, co.collname
         |FROM pg_attribute a JOIN pg_class c ON c.oid = a.attrelid JOIN pg_namespace n ON n.oid = c.relnamespace
         |LEFT JOIN pg_attrdef d ON d.adrelid = a.attrelid AND d.adnum = a.attnum
         |LEFT JOIN pg_collation co ON co.oid = a.attcollation
         |WHERE $UserSchemas AND a.attnum > 0 AND NOT a.attisdropped ORDER BY 1, 2, 3""".stripMargin,
    "constraints" ->
      s"""SELECT n.nspname, coalesce(c.relname, t.typname), k.conname, k.convalidated, pg_get_constraintdef(k.oid)
         |FROM pg_constraint k JOIN pg_namespace n ON n.oid = k.connamespace
         |LEFT JOIN pg_class c ON c.oid = k.conrelid LEFT JOIN pg_type t ON t.oid = k.contypid
         |WHERE $UserSchemas ORDER BY 1, 2, 3""".stripMargin,
    "indexes" ->
      s"""SELECT n.nspname, c.relname, i.indisvalid, i.indisready, pg_get_indexdef(i.indexrelid)
         |FROM pg_index i JOIN pg_class c ON c.oid = i.indexrelid JOIN pg_namespace n ON n.oid = c.relnamespace
         |WHERE $UserSchemas ORDER BY 1, 2""".stripMargin,
    "policies" ->
      "SELECT schemaname, tablename, policyname, permissive, roles, cmd, qual, with_check FROM pg_policies ORDER BY 1, 2, 3",
    "functions" ->
      s"""SELECT n.nspname, p.proname, pg_get_function_identity_arguments(p.oid), pg_get_userbyid(p.proowner), p.prosecdef,
         |       p.proconfig, p.proacl, CASE WHEN p.prokind IN ('f', 'p') THEN pg_get_functiondef(p.oid) END
         |FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace WHERE $UserSchemas ORDER BY 1, 2, 3""".stripMargin,
    "triggers" ->
      s"""SELECT n.nspname, c.relname, t.tgname, t.tgenabled, pg_get_triggerdef(t.oid) FROM pg_trigger t
         |JOIN pg_class c ON c.oid = t.tgrelid JOIN pg_namespace n ON n.oid = c.relnamespace
         |WHERE NOT t.tgisinternal AND $UserSchemas ORDER BY 1, 2, 3""".stripMargin,
    "views" -> s"SELECT n.nspname, c.relname, pg_get_viewdef(c.oid) FROM $Relations AND c.relkind IN ('v', 'm') ORDER BY 1, 2",
    "types" ->
      s"""SELECT n.nspname, t.typname, t.typtype, pg_get_userbyid(t.typowner), t.typacl,
         |       (SELECT array_agg(e.enumlabel ORDER BY e.enumsortorder) FROM pg_enum e WHERE e.enumtypid = t.oid)
         |FROM pg_type t JOIN pg_namespace n ON n.oid = t.typnamespace WHERE $UserSchemas ORDER BY 1, 2""".stripMargin,
    "extensions" ->
      """SELECT e.extname, e.extversion, n.nspname FROM pg_extension e
        |JOIN pg_namespace n ON n.oid = e.extnamespace ORDER BY 1""".stripMargin,
    "default-acls" ->
      """SELECT pg_get_userbyid(a.defaclrole), coalesce(n.nspname, '-'), a.defaclobjtype, a.defaclacl FROM pg_default_acl a
        |LEFT JOIN pg_namespace n ON n.oid = a.defaclnamespace ORDER BY 1, 2, 3""".stripMargin,
    "sequences" ->
      s"""SELECT n.nspname, c.relname, pg_get_userbyid(c.relowner), format_type(s.seqtypid, NULL), s.seqstart, s.seqincrement,
         |       s.seqmax, s.seqmin, s.seqcache, s.seqcycle,
         |       (SELECT o.relname || '.' || a.attname FROM pg_depend d JOIN pg_class o ON o.oid = d.refobjid
         |        JOIN pg_attribute a ON a.attrelid = d.refobjid AND a.attnum = d.refobjsubid
         |        WHERE d.objid = c.oid AND d.classid = 'pg_class'::regclass AND d.deptype IN ('a', 'i'))
         |FROM pg_sequence s JOIN pg_class c ON c.oid = s.seqrelid JOIN pg_namespace n ON n.oid = c.relnamespace
         |WHERE $UserSchemas ORDER BY 1, 2""".stripMargin,
    "comments" ->
      """SELECT pg_describe_object(classoid, objoid, objsubid), description FROM pg_description
        |WHERE objoid >= 16384 ORDER BY 1""".stripMargin,
    "server-settings" ->
      s"""SELECT name, setting, source FROM pg_settings
         |WHERE name NOT IN (${InstanceSettings.map(n => s"'$n'").mkString(", ")}) ORDER BY 1""".stripMargin,
    "history" ->
      """SELECT installed_rank, version, description, type, script, checksum, installed_by, success
        |FROM flyway_schema_history ORDER BY installed_rank""".stripMargin
  )

  private def lines(connection: Connection, sql: String): Vector[String] = {
    val statement = connection.createStatement()
    try {
      val rs      = statement.executeQuery(sql)
      val columns = rs.getMetaData.getColumnCount
      Iterator.continually(rs).takeWhile(_.next()).map(r => (1 to columns).map(i => String.valueOf(r.getString(i))).mkString(" | ")).toVector
    } finally statement.close()
  }

  /** `schema.name` of every relation of the given kinds, quoted for use in SQL. */
  private def relationNames(connection: Connection, kinds: String): Vector[String] =
    lines(connection, s"SELECT quote_ident(n.nspname) || '.' || quote_ident(c.relname) FROM $Relations AND c.relkind IN ($kinds) ORDER BY 1")

  private def sequenceValues(connection: Connection): Vector[String] =
    relationNames(connection, "'S'").flatMap(s => lines(connection, s"SELECT last_value, is_called FROM $s").map(v => s"$s | $v"))

  /** Columns a migration fills with a value it makes up while running. */
  private val GeneratedColumns = Map("public.product_events" -> "id")

  /** A row count per table, then each row. A time written while the migrations ran differs between two
   *  databases by nature, so a timestamp from the last day reads as `run-time`; a fixed one is compared. */
  private def tableRows(connection: Connection): Vector[String] =
    relationNames(connection, "'r', 'p'").filterNot(_ == "public.flyway_schema_history").flatMap { table =>
      val rows = lines(
        connection,
        s"""SELECT coalesce((SELECT jsonb_object_agg(e.key, CASE
           |         WHEN e.key = '${GeneratedColumns.getOrElse(table, "")}' THEN '"generated"'::jsonb
           |         WHEN e.value #>> '{}' ~ '^\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d' AND (e.value #>> '{}')::timestamptz > now() - interval '1 day'
           |         THEN '"run-time"'::jsonb ELSE e.value END) FROM jsonb_each(to_jsonb(t)) e), '{}'::jsonb)::text
           |FROM $table t ORDER BY 1""".stripMargin
      )
      s"$table has ${rows.size} row(s)" +: rows.map(row => s"$table $row")
    }

  /** Section name to sorted rows, over the superuser connection to database `postgres`. */
  def apply(pg: EmbeddedPostgres): ListMap[String, Vector[String]] = {
    val connection = pg.getPostgresDatabase.getConnection
    try
      queries.map { case (name, sql) => name -> lines(connection, sql) } +
        ("sequence-values" -> sequenceValues(connection)) + ("rows" -> tableRows(connection))
    finally connection.close()
  }

  /** One message per section that differs, with the first rows only on one side. */
  def differences(expected: ListMap[String, Vector[String]], actual: ListMap[String, Vector[String]]): Map[String, String] =
    expected.keys.toVector.flatMap { section =>
      val (a, b) = (expected(section), actual(section))
      if (a == b) None
      else Some(section -> s"$section: only expected ${a.diff(b).take(5).mkString("; ")} / only actual ${b.diff(a).take(5).mkString("; ")}")
    }.toMap
}
