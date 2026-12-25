package com.helio.domain.connectors

import com.helio.domain.model.SqlSourceConfig
import org.postgresql.core.{BaseConnection, CachedQuery, Query, QueryExecutor}

import java.lang.reflect.{InvocationHandler, InvocationTargetException, Method, Proxy}
import java.net.InetAddress
import java.sql.{Connection, PreparedStatement, ResultSet, ResultSetMetaData, SQLException, Statement, Types}
import java.util.concurrent.CountDownLatch
import scala.collection.mutable.ArrayBuffer
import scala.util.Try

/** HEL-534: a fake pgjdbc-shaped server for the pool specs (no network). It models the rules the pool depends on, verified
 *  live against pgjdbc 42.7.13 by the design-gate skeptic (evidence/ + .concertino/scratch/HEL-534/sd3):
 *  `rollback()` throws SQLSTATE 25P01 when autocommit is on; `setReadOnly` mid-transaction is refused; `DISCARD ALL` is
 *  refused inside a transaction block and clears session advisory locks, prepared statements and session GUCs; a GUC set by
 *  `set_config(..., false)` inside a transaction is reverted by that transaction's rollback; `setseed` survives `DISCARD ALL`. */
object FakePgJdbc {

  def default0(rt: Class[_]): AnyRef =
    if (rt == java.lang.Boolean.TYPE) java.lang.Boolean.FALSE
    else if (rt == java.lang.Integer.TYPE) Integer.valueOf(0)
    else if (rt == java.lang.Long.TYPE) java.lang.Long.valueOf(0L)
    else null

  def proxyOf[T](cls: Class[T])(f: (Method, Array[AnyRef]) => AnyRef): T =
    Proxy.newProxyInstance(getClass.getClassLoader, Array(cls), new InvocationHandler {
      override def invoke(p: Any, m: Method, a: Array[AnyRef]): AnyRef =
        try f(m, if (a == null) Array.empty[AnyRef] else a)
        catch { case e: InvocationTargetException => throw e.getCause }
    }).asInstanceOf[T]

  val SearchPathDefault = "public"

  /** One backend. Plain mutable fields are the server-side state a spec inspects or seeds. */
  final class Session(val pid: Int, gate: Option[CountDownLatch]) {
    val calls                       = ArrayBuffer.empty[String]
    @volatile var closed            = false
    var autoCommit                  = true
    var readOnly                    = false
    var inTxn                       = false
    var advisoryLock                = false
    var seedSet                     = false
    var searchPath                  = SearchPathDefault
    var pendingSearchPath: Option[String] = None
    var failDiscard                 = false
    var onQuery: () => Unit         = () => ()
    var failQueryWith: Option[SQLException] = None
    // HEL-2256: driver calls that fail with a driver error, each once; `raised` records the ones that did.
    @volatile var raiseAt: Set[String] = Set.empty
    @volatile var raised: List[String] = Nil

    private def step(name: String): Unit =
      if (raiseAt.contains(name)) {
        raiseAt -= name
        raised ::= name
        throw new NoClassDefFoundError("fake driver")
      }

    def effectiveSearchPath: String = pendingSearchPath.getOrElse(searchPath)

    private def sql(): Unit =
      if (closed) throw new SQLException("This connection has been closed.", "08003")

    private def exec(text: String): Option[String] = {
      sql()
      calls += s"sql:$text"
      val upper = text.trim.toUpperCase
      step(if (upper == "DISCARD ALL") "discard" else "query")
      if (upper == "DISCARD ALL") {
        if (inTxn) throw new SQLException("DISCARD ALL cannot run inside a transaction block", "25001")
        if (failDiscard) throw new SQLException("connection reset by peer", "08006")
        advisoryLock = false; searchPath = SearchPathDefault; pendingSearchPath = None
        None
      } else {
        if (!autoCommit) inTxn = true
        onQuery()
        failQueryWith.foreach { e => failQueryWith = None; throw e }
        if (upper.startsWith("SHOW")) Some("on")
        else if (text.contains("pg_backend_pid")) Some(pid.toString)
        else if (text.contains("set_config")) {
          if (autoCommit) searchPath = "other" else pendingSearchPath = Some("other")
          Some("other")
        } else if (text.contains("current_setting")) Some(effectiveSearchPath)
        else if (text.contains("pg_advisory_lock")) { advisoryLock = true; Some("") }
        else if (text.contains("lock_held")) Some(advisoryLock.toString)
        else if (text.contains("setseed")) { seedSet = true; Some("") }
        else if (text.contains("do_write")) {
          if (readOnly && !autoCommit) throw new SQLException("cannot execute INSERT in a read-only transaction", "25006")
          Some("written")
        } else if (text.contains("slow")) { gate.foreach(_.await()); Some("slow") }
        else Some("1")
      }
    }

    private def resultSet(label: String, value: String): ResultSet = {
      var onRow = false
      proxyOf(classOf[ResultSet]) { (m, a) =>
        m.getName match {
          case "next"           => step("rows"); val had = !onRow; onRow = true; java.lang.Boolean.valueOf(had)
          case "close"          => step("resultClose"); null
          case "getString"      => value
          case "wasNull"        => java.lang.Boolean.FALSE
          case "getMetaData"    =>
            proxyOf(classOf[ResultSetMetaData]) { (mm, _) =>
              mm.getName match {
                case "getColumnCount" => Integer.valueOf(1)
                case "getColumnLabel" => label
                case "getColumnType"  => Integer.valueOf(Types.VARCHAR)
                case _                => default0(mm.getReturnType)
              }
            }
          case _ => default0(m.getReturnType)
        }
      }
    }

    private def statement(sqlText: Option[String]): Statement =
      proxyOf(classOf[PreparedStatement]) { (m, a) =>
        m.getName match {
          case "executeQuery" =>
            val text = sqlText.getOrElse(a(0).toString)
            resultSet("v", exec(text).getOrElse(""))
          case "execute"      => exec(sqlText.getOrElse(a(0).toString)); java.lang.Boolean.FALSE
          case "close"        => step(if (sqlText.isDefined) "statementClose" else "resetClose"); null
          case _              => default0(m.getReturnType)
        }
      }

    private val queryProxy: Query = proxyOf(classOf[Query]) { (m, _) => default0(m.getReturnType) }
    private val executorProxy: QueryExecutor = proxyOf(classOf[QueryExecutor]) { (m, _) =>
      if (m.getName == "createQuery") new CachedQuery("k", queryProxy, false) else default0(m.getReturnType)
    }
    private val baseProxy: BaseConnection = proxyOf(classOf[BaseConnection]) { (m, _) =>
      m.getName match {
        case "getQueryExecutor"           => executorProxy
        case "getStandardConformingStrings" => java.lang.Boolean.TRUE
        case _                            => default0(m.getReturnType)
      }
    }

    val conn: Connection = proxyOf(classOf[Connection]) { (m, a) =>
      m.getName match {
        case "setAutoCommit" =>
          sql(); calls += s"setAutoCommit:${a(0)}"
          val on = a(0).asInstanceOf[java.lang.Boolean].booleanValue
          if (on && inTxn) { inTxn = false; searchPath = pendingSearchPath.getOrElse(searchPath); pendingSearchPath = None }
          autoCommit = on; null
        case "getAutoCommit" => sql(); java.lang.Boolean.valueOf(autoCommit)
        case "setReadOnly" =>
          sql(); calls += s"setReadOnly:${a(0)}"
          if (inTxn) throw new SQLException("Cannot change transaction read-only property in the middle of a transaction.", "25001")
          readOnly = a(0).asInstanceOf[java.lang.Boolean].booleanValue; null
        case "rollback" =>
          sql(); calls += "rollback"; step("rollback")
          if (autoCommit) throw new SQLException("Cannot rollback when autoCommit is enabled.", "25P01")
          inTxn = false; pendingSearchPath = None; null
        case "isClosed"        => step("isClosed"); java.lang.Boolean.valueOf(closed)
        case "close"           => calls += "close"; step("close"); closed = true; advisoryLock = false; null
        case "abort"           => calls += "abort"; step("abort"); closed = true; advisoryLock = false; null
        case "nativeSQL"       => a(0)
        case "unwrap"          => step("unwrap"); baseProxy
        case "createStatement" => sql(); statement(None)
        case "prepareStatement" => sql(); statement(Some(a(0).toString))
        case _                 => default0(m.getReturnType)
      }
    }
  }

  /** The fake server: hands out sessions. `opener` is what a [[SqlPoolRegistry]] uses for a physical connect. */
  final class Server(gate: Option[CountDownLatch] = None) {
    private val all = ArrayBuffer.empty[Session]
    private var next = 1000
    @volatile var configure: Session => Unit = _ => ()
    def sessions: List[Session] = all.synchronized(all.toList)
    def openCount: Int          = sessions.size
    def liveSessions: List[Session] = sessions.filterNot(_.closed)
    def seed(): Session = {
      val s = all.synchronized { next += 1; new Session(next, gate) }
      all.synchronized(all += s)
      configure(s)
      s
    }
    val opener: (SqlSourceConfig, String => Try[Array[InetAddress]], (String, InetAddress) => Boolean) => Connection =
      (_, _, _) => seed().conn
  }
}
