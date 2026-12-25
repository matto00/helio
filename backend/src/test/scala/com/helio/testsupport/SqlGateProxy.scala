package com.helio.testsupport

import java.io.IOException
import java.net.{InetAddress, InetSocketAddress, ServerSocket, Socket}
import java.nio.charset.StandardCharsets.ISO_8859_1
import java.util.concurrent.{CopyOnWriteArrayList, CountDownLatch, TimeUnit}
import scala.concurrent.duration.FiniteDuration
import scala.jdk.CollectionConverters._
import scala.util.matching.Regex

/** HEL-2264: a loopback TCP proxy in front of a test database, which can stop being useful at a chosen point: a silent connection
 *  forwards nothing in either direction from then on but still notices the client's close. */
final class SqlGateProxy(targetPort: Int, target: InetAddress = SqlStallServer.Loopback) extends AutoCloseable {

  private final class Line(val client: Socket) {
    @volatile var silent = false
    @volatile var upstream: Option[Socket] = None
    val gone = new CountDownLatch(1)
  }

  private val server = new ServerSocket()
  // Small, so that a client writing to a proxy that stopped reading blocks early. Set before bind, so accepted sockets inherit it.
  server.setReceiveBufferSize(4096)
  server.bind(new InetSocketAddress(SqlStallServer.Loopback, 0))

  val port: Int = server.getLocalPort

  private val lines  = new CopyOnWriteArrayList[Line]()
  private val closed = new CountDownLatch(1)

  @volatile private var marker: Option[Regex]   = None
  @volatile private var newSilent                = false
  @volatile private var markerSilencesLater      = false
  @volatile private var delay: Long              = 0L
  @volatile private var readBudget: Option[Long] = None
  private var seen                               = 0L

  def accepted: Int = lines.size

  /** A connection goes silent for good when the client's bytes match `pattern`; those bytes are not forwarded. With `andLater`,
   *  every connection made after that is silent too. */
  def silenceOn(pattern: String, andLater: Boolean = false): Unit = { markerSilencesLater = andLater; marker = Some(pattern.r) }

  def silenceOpen(): Unit = lines.asScala.foreach(_.silent = true)

  def silenceNew(): Unit = newSilent = true

  /** The server's first bytes of each later connection are held back for `by`. */
  def delayServer(by: FiniteDuration): Unit = delay = by.toMillis

  /** Once `bytes` more have arrived from clients, nothing further is read from them. */
  def stopReadingAfter(bytes: Long): Unit = readBudget = Some(bytes)

  /** True once the client closed its `n`th connection (from 0), waiting at most `within`. */
  def clientClosed(n: Int, within: FiniteDuration): Boolean = {
    val end = System.nanoTime() + within.toNanos
    while (lines.size <= n && System.nanoTime() < end) Thread.sleep(10)
    lines.size > n && lines.get(n).gone.await(math.max(0L, end - System.nanoTime()), TimeUnit.NANOSECONDS)
  }

  daemon("sql-gate-accept") {
    try while (!server.isClosed) {
      val line = new Line(server.accept())
      line.silent = newSilent
      if (!line.silent) line.upstream = Some(new Socket(target, targetPort))
      lines.add(line)
      daemon("sql-gate-up")(fromClient(line))
      line.upstream.foreach(u => daemon("sql-gate-down")(fromServer(line, u)))
    } catch { case _: IOException => () }
  }

  private def fromClient(line: Line): Unit = {
    val buffer = new Array[Byte](8192)
    try {
      val in = line.client.getInputStream
      var n  = in.read(buffer)
      while (n >= 0) {
        if (marker.exists(_.findFirstIn(new String(buffer, 0, n, ISO_8859_1)).isDefined)) {
          line.silent = true
          if (markerSilencesLater) newSilent = true
        }
        if (!line.silent) line.upstream.foreach { u => u.getOutputStream.write(buffer, 0, n); u.getOutputStream.flush() }
        if (overBudget(n)) closed.await()
        n = in.read(buffer)
      }
    } catch { case _: IOException => () }
    if (closed.getCount > 0) line.gone.countDown()
    line.upstream.foreach(quietly)
  }

  private def overBudget(n: Int): Boolean = readBudget.exists { budget =>
    synchronized { seen += n; seen > budget }
  }

  private def fromServer(line: Line, upstream: Socket): Unit = {
    val buffer = new Array[Byte](8192)
    try {
      val in    = upstream.getInputStream
      val out   = line.client.getOutputStream
      var first = true
      var n     = in.read(buffer)
      while (n >= 0) {
        if (first && delay > 0) Thread.sleep(delay)
        first = false
        if (!line.silent) { out.write(buffer, 0, n); out.flush() }
        n = in.read(buffer)
      }
    } catch { case _: IOException => () }
    if (!line.silent) quietly(line.client)
  }

  private def quietly(socket: Socket): Unit =
    try socket.close()
    catch { case _: IOException => () }

  private def daemon(name: String)(body: => Unit): Unit = {
    val t = new Thread(() => body, name)
    t.setDaemon(true)
    t.start()
  }

  override def close(): Unit = {
    closed.countDown()
    server.close()
    lines.asScala.foreach { line => quietly(line.client); line.upstream.foreach(quietly) }
  }
}
