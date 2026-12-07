package com.helio.testsupport

import java.lang.reflect.{InvocationHandler, InvocationTargetException, Method, Proxy}
import java.sql.{Connection, PreparedStatement, Statement}
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import javax.sql.DataSource
import scala.jdk.CollectionConverters._

/** HEL-2003: a thread-safe record of every counted statement (pool + SQL text), shared by the pools of one spec. */
final class StatementLog {
  private val entries = new ConcurrentLinkedQueue[Observed]()
  def add(o: Observed): Unit        = entries.add(o)
  def clear(): Unit                 = entries.clear()
  def snapshot(): Vector[Observed]  = entries.asScala.toVector
}

/** HEL-1273 (C8): a `DataSource` -> `Connection` -> `Statement` proxy chain that counts every JDBC
 *  `execute*` call (the same pattern as L1's `OutputHistoryCostMeasurementSpec`). Wrap the OUTERMOST
 *  datasource a Slick `Database` is built on -- for a Hikari app pool that is the Hikari datasource
 *  itself, so the pool's own `connectionInitSql` (`SET ROLE ...`) runs on the raw connection and is
 *  never counted. Several pools can share one counter.
 *
 *  HEL-2003: the recording overload `wrap(ds, counter, log, pool)` also appends an [[Observed]] (pool name +
 *  SQL text, taken from `prepareStatement(sql, ...)` or the `execute*(sql)` argument) per counted execute, so a
 *  spec can name every statement. The two-argument `wrap` is unchanged (count only).
 *
 *  Known gap: `prepareCall` is NOT proxied, so a CallableStatement (stored-procedure call) is neither counted
 *  nor recorded. Slick's plain/typed queries use `prepareStatement`, and nothing on the history routes calls
 *  `prepareCall`; a route that starts to would be invisible here. */
object CountingDataSource {

  def wrap(target: DataSource, counter: AtomicInteger): DataSource = proxy(target, classOf[DataSource], counter, None, "", "")

  def wrap(target: DataSource, counter: AtomicInteger, log: StatementLog, pool: String): DataSource =
    proxy(target, classOf[DataSource], counter, Some(log), pool, "")

  private def proxy[T](target: T, iface: Class[T], counter: AtomicInteger, log: Option[StatementLog], pool: String, sql: String): T =
    Proxy.newProxyInstance(iface.getClassLoader, Array[Class[_]](iface), new InvocationHandler {
      override def invoke(p: Any, m: Method, args: Array[AnyRef]): AnyRef = {
        val isExecute = m.getName.startsWith("execute")
        if (isExecute) {
          counter.incrementAndGet()
          // A prepared statement carries the SQL it was prepared with; a plain Statement gets it as the argument.
          val text = Option(args).flatMap(_.headOption).collect { case s: String => s }.getOrElse(sql)
          log.foreach(_.add(Observed(pool, text)))
        }
        val result =
          try m.invoke(target, Option(args).getOrElse(Array.empty): _*)
          catch { case e: InvocationTargetException => throw e.getCause }
        val preparedSql = Option(args).flatMap(_.headOption).collect { case s: String => s }.getOrElse("")
        result match {
          case ps: PreparedStatement if m.getName == "prepareStatement" =>
            proxy[PreparedStatement](ps, classOf[PreparedStatement], counter, log, pool, preparedSql)
          case st: Statement if m.getName == "createStatement" => proxy[Statement](st, classOf[Statement], counter, log, pool, "")
          case c: Connection if m.getName == "getConnection"   => proxy[Connection](c, classOf[Connection], counter, log, pool, "")
          case other                                           => other
        }
      }
    }).asInstanceOf[T]
}
