package com.helio.domain.connectors

import java.io.{DataInputStream, OutputStream}
import java.net.{InetAddress, ServerSocket, Socket}
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.{SSLContext, SSLSocket}

/** HEL-1864 D6: a minimal in-test PostgreSQL front door. It speaks only the SSLRequest exchange and the first byte of a StartupMessage, so a
 *  test can prove what a client did (and did NOT) send. `tls = None` answers `N` (no TLS); `breakTls` answers `S` and then writes garbage. */
final class FakePgTlsServer(tls: Option[SSLContext], breakTls: Boolean = false) extends AutoCloseable {

  private val server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
  val port: Int = server.getLocalPort

  /** A StartupMessage (the one that carries the user name) reached the fake. */
  val startupReceived = new AtomicBoolean(false)

  /** The server side of a TLS handshake completed. */
  val tlsCompleted = new AtomicBoolean(false)

  private val thread = new Thread(() => acceptLoop(), "fake-pg-tls")
  thread.setDaemon(true)
  thread.start()

  private def acceptLoop(): Unit =
    try while (!server.isClosed) {
      val s = server.accept()
      try serve(s)
      catch { case _: Exception => () }
      finally try s.close() catch { case _: Exception => () }
    }
    catch { case _: Exception => () }

  private def serve(sock: Socket): Unit = {
    sock.setSoTimeout(10000)
    var in: DataInputStream = new DataInputStream(sock.getInputStream)
    var out: OutputStream   = sock.getOutputStream
    var done                = false
    while (!done) {
      val len  = in.readInt()
      val code = in.readInt()
      if (len == 8 && code == 80877103) {
        tls match {
          case Some(_) if breakTls =>
            out.write('S'); out.write(Array.fill[Byte](64)(0x41)); out.flush(); done = true
          case Some(ctx) =>
            out.write('S'); out.flush()
            val ssl = ctx.getSocketFactory.createSocket(sock, null, sock.getPort, false).asInstanceOf[SSLSocket]
            ssl.setUseClientMode(false)
            ssl.startHandshake()
            tlsCompleted.set(true)
            in = new DataInputStream(ssl.getInputStream)
            out = ssl.getOutputStream
          case None =>
            out.write('N'); out.flush()
        }
      } else if (len == 8 && code == 80877104) {
        out.write('N'); out.flush()
      } else {
        startupReceived.set(true)
        done = true
      }
    }
  }

  override def close(): Unit = server.close()
}
