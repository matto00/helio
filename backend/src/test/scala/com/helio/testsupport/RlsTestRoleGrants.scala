package com.helio.testsupport

import java.sql.Connection

/** One place where an RLS test harness gives its non-superuser app-path role EXECUTE on database functions.
  *
  * Production's app role is the migrating role, so it can call every function V129/V137/V150 revoked from PUBLIC. A
  * harness runs app queries as a separate test role, so it has to be granted what the migrating role already holds.
  * `GRANT EXECUTE ON ALL FUNCTIONS` mirrors production and covers the next SECURITY DEFINER function with no harness
  * edit.
  *
  * Call [[grantAndProve]] with a superuser connection after Flyway and after the harness's table grants.
  */
object RlsTestRoleGrants {

  private val RolePattern = "^[a-z_][a-z0-9_]*$".r

  private def quotedRole(role: String): String = {
    require(RolePattern.matches(role), s"test role name '$role' is not a plain lowercase identifier")
    "\"" + role + "\""
  }

  /** Grants `role` EXECUTE on every function in schema public and checks the grant took. */
  def grantFunctionExecute(conn: Connection, role: String): Unit = {
    val quoted = quotedRole(role)
    val st     = conn.createStatement()
    try {
      st.execute(s"GRANT EXECUTE ON ALL FUNCTIONS IN SCHEMA public TO $quoted")
      val rs = st.executeQuery(
        s"""SELECT p.oid::regprocedure::text FROM pg_proc p
           |JOIN pg_namespace n ON n.oid = p.pronamespace
           |WHERE n.nspname = 'public' AND p.prokind = 'f'
           |  AND NOT has_function_privilege('$role', p.oid, 'EXECUTE')
           |ORDER BY 1 LIMIT 1""".stripMargin
      )
      try {
        if (rs.next()) throw new IllegalStateException(s"test role $role still cannot execute ${rs.getString(1)} after the grant")
      } finally rs.close()
    } finally st.close()
  }

  /** Calls V150's `helio_dashboard_write_access` as `role` on the given superuser connection. An unknown dashboard
    * answers `gone`; a missing EXECUTE grant is SQLSTATE 42501 and propagates.
    */
  def assertCanCallDashboardWriteAccess(conn: Connection, role: String): Unit = {
    val quoted  = quotedRole(role)
    val wasAuto = conn.getAutoCommit
    conn.setAutoCommit(false)
    try {
      val st = conn.createStatement()
      try {
        st.execute(s"SET LOCAL ROLE $quoted")
        val rs = st.executeQuery("SELECT helio_dashboard_write_access('hel1915-probe', gen_random_uuid())")
        try {
          require(rs.next(), "helio_dashboard_write_access returned no row")
          val answer = rs.getString(1)
          require(answer == "gone", s"helio_dashboard_write_access as $role answered '$answer', expected 'gone'")
        } finally rs.close()
      } finally st.close()
    } finally {
      conn.rollback()
      conn.setAutoCommit(wasAuto)
    }
  }

  /** The call every harness at V150 or later uses. */
  def grantAndProve(conn: Connection, role: String): Unit = {
    grantFunctionExecute(conn, role)
    assertCanCallDashboardWriteAccess(conn, role)
  }
}
