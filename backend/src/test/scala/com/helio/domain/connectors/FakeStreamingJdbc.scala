package com.helio.domain.connectors

import java.lang.reflect.{InvocationHandler, InvocationTargetException, Method, Proxy}
import java.sql.{Connection, PreparedStatement, ResultSet, ResultSetMetaData, SQLException, Types}
import java.util.concurrent.{CountDownLatch, TimeUnit}
import java.util.concurrent.CopyOnWriteArrayList
import scala.jdk.CollectionConverters._

/** A cell of a number column: its bytes as they arrive (`cell`), and what the driver's `getString` makes of them (`text`, which
 *  differs for a cell in binary form). */
final case class FakeNumberCell(sqlType: Int, typeName: String, cell: String, text: String)

/** HEL-1963: a fake JDBC connection whose one statement streams `rows` rows of one string column, recording every driver call in order.
 *  `onNext(n)` runs before row `n` (1-based) is returned (a hook to stall, to cross a deadline, or to throw). The fake is what lets a spec
 *  assert call ORDER (abort before close), the number of rows pulled after a refusal, and the fetch sizes set, which a real server hides. */
final class FakeStreamingJdbc(
    rows: Int,
    valueLength: Int = 10,
    onNext: Int => Unit = _ => (),
    /** true: once the connection is aborted a further `next()` fails like a closed socket; false: rows the driver already buffered keep
     *  flowing (a pgjdbc fetch batch of 500 rows read before the abort). */
    failOnClosed: Boolean = true,
    /** Runs inside `abort`, after it is recorded (a hook that blocks models an abort that is slow to return). */
    onAbort: () => Unit = () => (),
    /** true: `ResultSet.close()` blocks until the connection is aborted, like Connector/J draining the rest of a streaming result. */
    closeBlocksUntilAbort: Boolean = false,
    /** Runs inside `ResultSet.close()`, after it is recorded (a hook that holds the reader between its finish and the end of the read). */
    onClose: () => Unit = () => (),
    /** The column labels of the result (one string column each). */
    labels: Vector[String] = Vector("t"),
    /** Set: every column is a number column of this kind. */
    number: Option[FakeNumberCell] = None
) {

  /** Released by `abort`, so a hook that mimics a blocked socket read can wait on it. */
  val abortLatch = new CountDownLatch(1)

  private val log = new CopyOnWriteArrayList[String]()
  /** The names of the threads that called `abort`, in order. */
  val abortThreads = new CopyOnWriteArrayList[String]()
  def events: List[String] = log.asScala.toList
  def rowsPulled: Int      = events.count(_ == "next:true")
  @volatile var closed     = false

  private def default(rt: Class[_]): AnyRef =
    if (rt == java.lang.Boolean.TYPE) java.lang.Boolean.FALSE
    else if (rt == java.lang.Integer.TYPE) Integer.valueOf(0)
    else if (rt == java.lang.Long.TYPE) java.lang.Long.valueOf(0L)
    else null

  private def proxyOf[T](cls: Class[T])(f: (Method, Array[AnyRef]) => AnyRef): T =
    Proxy.newProxyInstance(getClass.getClassLoader, Array(cls), new InvocationHandler {
      override def invoke(p: Any, m: Method, a: Array[AnyRef]): AnyRef =
        try f(m, if (a == null) Array.empty[AnyRef] else a)
        catch { case e: InvocationTargetException => throw e.getCause }
    }).asInstanceOf[T]

  private val meta: ResultSetMetaData = proxyOf(classOf[ResultSetMetaData]) { (m, a) =>
    m.getName match {
      case "getColumnCount" => Integer.valueOf(labels.size)
      case "getColumnLabel" => labels(a(0).asInstanceOf[Integer].intValue - 1)
      case "getColumnType"  => Integer.valueOf(number.fold(Types.VARCHAR)(_.sqlType))
      case "getColumnTypeName" => log.add("getColumnTypeName"); number.fold("VARCHAR")(_.typeName)
      case _               => default(m.getReturnType)
    }
  }

  private def resultSet(): ResultSet = {
    var n = 0
    proxyOf(classOf[ResultSet]) { (m, _) =>
      m.getName match {
        case "next" =>
          n += 1
          val more = n <= rows
          onNext(n) // also for the call that reports the end of the result (n = rows + 1)
          if (failOnClosed && closed) throw new SQLException("This connection has been closed.", "08003")
          log.add(s"next:$more")
          java.lang.Boolean.valueOf(more)
        case "getMetaData" => meta
        case "getString"   => number.fold("x" * valueLength)(_.text)
        case "getBytes"    => number.map(_.cell.getBytes("US-ASCII")).orNull
        case "getBigDecimal" => number.map(c => new java.math.BigDecimal(new java.math.BigInteger(c.text))).orNull
        case "getLong"     => log.add("getLong"); java.lang.Long.valueOf(0L)
        case "getDouble"   => log.add("getDouble"); java.lang.Double.valueOf(0d)
        case "wasNull"     => java.lang.Boolean.FALSE
        case "close" =>
          log.add("rs.close")
          if (closeBlocksUntilAbort) abortLatch.await(15, TimeUnit.SECONDS)
          onClose()
          null
        case _             => default(m.getReturnType)
      }
    }
  }

  private def statement(): PreparedStatement = proxyOf(classOf[PreparedStatement]) { (m, a) =>
    m.getName match {
      case "setFetchSize"    => log.add(s"setFetchSize:${a(0)}"); null
      case "setMaxRows"      => log.add(s"setMaxRows:${a(0)}"); null
      case "setQueryTimeout" => log.add(s"setQueryTimeout:${a(0)}"); null
      case "executeQuery"    => log.add("executeQuery"); resultSet()
      case "close"           => log.add("stmt.close"); null
      case _                 => default(m.getReturnType)
    }
  }

  val conn: Connection = proxyOf(classOf[Connection]) { (m, a) =>
    m.getName match {
      case "prepareStatement" => statement()
      case "abort" =>
        log.add("abort"); abortThreads.add(Thread.currentThread.getName); closed = true; abortLatch.countDown(); onAbort(); null
      case "close"            => log.add("conn.close"); closed = true; null
      case "isClosed"         => java.lang.Boolean.valueOf(closed)
      case "rollback"         => log.add("rollback"); null
      case _                  => default(m.getReturnType)
    }
  }
}
