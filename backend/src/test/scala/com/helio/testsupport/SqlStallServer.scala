package com.helio.testsupport

import java.io.{DataInputStream, IOException, OutputStream}
import java.net.{InetAddress, InetSocketAddress, ServerSocket, Socket, SocketTimeoutException}
import java.nio.charset.StandardCharsets.UTF_8
import java.util.concurrent.{ConcurrentLinkedQueue, CountDownLatch, TimeUnit}
import java.util.concurrent.atomic.AtomicInteger
import scala.collection.mutable
import scala.concurrent.duration._
import scala.jdk.CollectionConverters._

/** HEL-2256: a loopback server on a port of its own that takes a real driver as far as `stall` and then stops being useful. It records
 *  how many connections it accepted and whether the client closed the first one. */
final class SqlStallServer(dialect: String, stall: SqlStallServer.Stall, address: InetAddress = SqlStallServer.Loopback, fixedPort: Int = 0)
    extends AutoCloseable {
  import SqlStallServer._

  private val server  = new ServerSocket(fixedPort, 50, address)
  private val sockets = new ConcurrentLinkedQueue[Socket]()
  private val count   = new AtomicInteger(0)
  private val gone    = new CountDownLatch(1)

  val port: Int = server.getLocalPort

  def accepted: Int = count.get

  /** True once a client has closed a connection, waiting at most `within`. */
  def clientClosed(within: FiniteDuration): Boolean = gone.await(within.toMillis, TimeUnit.MILLISECONDS)

  daemon("sql-stall-accept") {
    try while (!server.isClosed) {
      val s = server.accept()
      sockets.add(s)
      count.incrementAndGet()
      daemon("sql-stall-connection")(serve(s))
    } catch { case _: IOException => () }
  }

  private def serve(s: Socket): Unit = {
    try {
      val in  = new DataInputStream(s.getInputStream)
      val out = s.getOutputStream
      (dialect, stall) match {
        case (_, Silent) => ()
        case ("postgresql", TlsThenSilence) => sslRequest(in); send(out, "S".getBytes(UTF_8))
        case ("postgresql", TlsThenSlowRecord) => sslRequest(in); send(out, "S".getBytes(UTF_8)); clientHello(in); slowRecord(out)
        case ("postgresql", LoginSilence) => sslRequest(in); send(out, "N".getBytes(UTF_8)); startup(in)
        case ("postgresql", ByteAtATime) =>
          sslRequest(in); send(out, "N".getBytes(UTF_8)); startup(in)
          // A SASL authentication request that says it is 1000 bytes long, its mechanism name arriving one byte at a time.
          trickle(out, Array[Byte]('R', 0, 0, 3, -24, 0, 0, 0, 10) ++ Array.fill[Byte](990)('a'))
        case (_, TlsThenSilence) => greet(out, offerSsl = true); packet(in)
        case (_, TlsThenSlowRecord) => greet(out, offerSsl = true); packet(in); clientHello(in); slowRecord(out)
        case (_, LoginSilence) => greet(out, offerSsl = false); packet(in)
        case (_, ByteAtATime) => trickle(out, mysqlPacket(FakeMysqlServer.greeting(1, offerSsl = false)))
      }
      while (in.read() >= 0) {}
    } catch { case _: IOException => () }
    if (!server.isClosed) gone.countDown()
  }

  private def sslRequest(in: DataInputStream): Unit = in.readFully(new Array[Byte](8))

  private def startup(in: DataInputStream): Unit = in.readFully(new Array[Byte](in.readInt() - 4))

  private def packet(in: DataInputStream): Unit = {
    val h = new Array[Byte](4)
    in.readFully(h)
    in.readFully(new Array[Byte]((h(0) & 0xff) | ((h(1) & 0xff) << 8) | ((h(2) & 0xff) << 16)))
  }

  private def clientHello(in: DataInputStream): Unit = { in.read(new Array[Byte](4096)); () }

  private def mysqlPacket(payload: Array[Byte]): Array[Byte] =
    Array[Byte](payload.length.toByte, (payload.length >> 8).toByte, 0, 0) ++ payload

  private def greet(out: OutputStream, offerSsl: Boolean): Unit = send(out, mysqlPacket(FakeMysqlServer.greeting(1, offerSsl)))

  /** A well-formed TLS handshake record header declaring 16384 bytes, whose body arrives one byte at a time. */
  private def slowRecord(out: OutputStream): Unit = trickle(out, Array[Byte](0x16, 0x03, 0x03, 0x40, 0x00) ++ new Array[Byte](16384))

  private def send(out: OutputStream, bytes: Array[Byte]): Unit = { out.write(bytes); out.flush() }

  /** On a thread of its own, so the reading thread still notices the client's close at once. */
  private def trickle(out: OutputStream, bytes: Array[Byte]): Unit = {
    daemon("sql-stall-trickle") {
      try bytes.foreach { b => Thread.sleep(100); out.write(b.toInt); out.flush() }
      catch { case _: IOException => () }
    }
    ()
  }

  override def close(): Unit = {
    server.close()
    sockets.asScala.foreach(s => try s.close() catch { case _: IOException => () })
  }
}

object SqlStallServer {
  sealed trait Stall
  case object Silent            extends Stall
  case object TlsThenSilence    extends Stall
  case object TlsThenSlowRecord extends Stall
  case object LoginSilence      extends Stall
  case object ByteAtATime       extends Stall

  val Loopback: InetAddress = InetAddress.getByName("127.0.0.1")

  private def daemon(name: String)(body: => Unit): Unit = {
    val t = new Thread(() => body, name)
    t.setDaemon(true)
    t.start()
  }
}

/** HEL-2256: a TCP connect that never completes: a listening socket of the test's own whose backlog is already full, so a further
 *  connect is neither accepted nor refused. */
final class SqlBlackHole(address: InetAddress = SqlStallServer.Loopback) extends AutoCloseable {
  private val server  = new ServerSocket(0, 1, address)
  private val fillers = mutable.ListBuffer.empty[Socket]

  val port: Int = server.getLocalPort

  fill()

  private def fill(): Unit = {
    var full = false
    while (!full && fillers.size < 16) {
      val s = new Socket()
      fillers += s
      try s.connect(new InetSocketAddress(address, port), 300)
      catch { case _: SocketTimeoutException => full = true }
    }
    require(full, "the backlog never filled")
  }

  override def close(): Unit = {
    server.close()
    fillers.foreach(s => try s.close() catch { case _: IOException => () })
  }
}
