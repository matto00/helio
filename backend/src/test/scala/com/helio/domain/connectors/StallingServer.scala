package com.helio.domain.connectors

import java.io.{ByteArrayOutputStream, IOException, InputStream, OutputStream}
import java.net.{InetAddress, ServerSocket, Socket}
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.{ConcurrentLinkedQueue, LinkedBlockingQueue, TimeUnit}
import javax.net.ssl.SSLContext
import scala.concurrent.duration.FiniteDuration
import scala.jdk.CollectionConverters._

/** HEL-568 P6: a real loopback socket server that can stall, trickle or answer by hand, and that observes the CLIENT closing its connection.
 *  A Pekko stub cannot do this: it cannot withhold the status line or dribble a header block byte by byte. `respond` is called once per request
 *  head; the connection is kept open afterwards until the client closes it. A close is EOF or a reset on read, or a failed write. */
final class StallingServer(
    respond: (StallingServer.Request, StallingServer.Connection) => Unit,
    bind: String = "127.0.0.1",
    tls: Option[SSLContext] = None
) extends AutoCloseable {
  import StallingServer._

  private val server: ServerSocket = tls match {
    case Some(ctx) => ctx.getServerSocketFactory.createServerSocket(0, 50, InetAddress.getByName(bind))
    case None      => new ServerSocket(0, 50, InetAddress.getByName(bind))
  }
  private val sockets = new ConcurrentLinkedQueue[Socket]()
  private val seen    = new ConcurrentLinkedQueue[Request]()
  private val bytes   = new ByteArrayOutputStream()
  private val gone    = new LinkedBlockingQueue[Option[Request]]()

  val port: Int = server.getLocalPort

  def requests: List[Request] = seen.asScala.toList

  /** TCP connections accepted so far, a connection that never sent a whole request head included. */
  def accepted: Int = sockets.size

  /** Everything every client sent, as ISO-8859-1 text (a TLS ClientHello carries its server name in clear). */
  def receivedText: String = bytes.synchronized(bytes.toString(StandardCharsets.ISO_8859_1.name()))

  /** True once a client has closed a connection whose LAST request satisfies `served`, waiting at most `within`. A spec that makes more than one
   *  request must name the one it means: the connection of an earlier, successful request is closed too. */
  def clientClosedWithin(within: FiniteDuration, served: Request => Boolean = _ => true): Boolean = {
    val deadline = within.fromNow
    var found    = false
    while (!found && deadline.hasTimeLeft())
      found = Option(gone.poll(deadline.timeLeft.toMillis.max(1L), TimeUnit.MILLISECONDS)).exists(_.forall(served))
    found
  }

  private val accepting = daemon("stalling-accept") {
    try while (!server.isClosed) {
      val socket = server.accept()
      sockets.add(socket)
      daemon("stalling-connection")(serve(socket))
      ()
    } catch { case _: IOException => () }
  }

  private def serve(socket: Socket): Unit = {
    val closed = new AtomicBoolean(false)
    var last: Option[Request] = None
    def markClosed(): Unit = if (closed.compareAndSet(false, true) && !server.isClosed) { gone.put(last); () }
    try {
      val in         = socket.getInputStream
      val connection = new Connection(socket.getOutputStream)
      var request    = readRequest(in)
      while (request.isDefined) {
        seen.add(request.get)
        last = request
        respond(request.get, connection)
        request = readRequest(in)
      }
      markClosed()
    } catch { case _: IOException => markClosed() }
  }

  /** The next request head (request line and headers), or `None` at end of stream. */
  private def readRequest(in: InputStream): Option[Request] = {
    val head = new StringBuilder
    var b    = 0
    while (!head.endsWith("\r\n\r\n") && { b = in.read(); b >= 0 }) {
      bytes.synchronized(bytes.write(b))
      head.append(b.toChar)
    }
    if (!head.endsWith("\r\n\r\n")) None
    else {
      val lines = head.toString.split("\r\n").toList
      val headers = lines.drop(1).flatMap { line =>
        line.split(":", 2) match {
          case Array(name, value) => Some(name.trim.toLowerCase -> value.trim)
          case _                  => None
        }
      }
      Some(Request(lines.head.takeWhile(_ != ' '), lines.head, headers.toMap))
    }
  }

  override def close(): Unit = {
    server.close()
    sockets.asScala.foreach(s => try s.close() catch { case _: IOException => () })
    accepting.interrupt()
  }
}

object StallingServer {

  final case class Request(method: String, requestLine: String, headers: Map[String, String])

  final class Connection(out: OutputStream) {
    def send(text: String): Unit = { out.write(text.getBytes(StandardCharsets.ISO_8859_1)); out.flush() }

    /** `text`, one byte every `every`, until it is all sent or the client is gone (the write fails). */
    def trickle(text: String, every: FiniteDuration): Unit = text.foreach { c =>
      Thread.sleep(every.toMillis)
      send(c.toString)
    }
  }

  /** A response head with `length` as the declared body size. */
  def head(status: String = "200 OK", length: Long, extra: String = ""): String =
    s"HTTP/1.1 $status\r\nContent-Type: application/octet-stream\r\nContent-Length: $length\r\nETag: \"etag-1\"\r\n$extra\r\n"

  private def daemon(name: String)(body: => Unit): Thread = {
    val t = new Thread(() => body, name)
    t.setDaemon(true)
    t.start()
    t
  }
}
