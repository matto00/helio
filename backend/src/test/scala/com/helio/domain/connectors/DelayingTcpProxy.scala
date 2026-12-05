package com.helio.domain.connectors

import java.io.{InputStream, OutputStream}
import java.net.{InetAddress, ServerSocket, Socket}
import java.util.concurrent.atomic.AtomicInteger

/** HEL-1963 design D2: a small in-test forwarder in front of a TCP server that adds `delayMs` to each server-to-client TURN: when the client
 *  has written since the server last answered, the next server bytes wait `delayMs` before they are forwarded. `turns` counts those turns,
 *  which is the number of sequential round trips a read made. */
final class DelayingTcpProxy(targetPort: Int, delayMs: Long) extends AutoCloseable {
  private val server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
  private val turnCounter = new AtomicInteger(0)
  @volatile private var closed = false

  val port: Int = server.getLocalPort
  def turns: Int = turnCounter.get()

  private val acceptor = new Thread(() => {
    while (!closed) {
      try {
        val client = server.accept()
        val upstream = new Socket(InetAddress.getByName("127.0.0.1"), targetPort)
        client.setTcpNoDelay(true); upstream.setTcpNoDelay(true)
        @volatile var pending = false
        pipe(client.getInputStream, upstream.getOutputStream, () => pending = true, () => false)
        pipe(upstream.getInputStream, client.getOutputStream, () => (), () => { val p = pending; pending = false; p })
      } catch { case _: Exception => () }
    }
  }, "delaying-proxy-accept")
  acceptor.setDaemon(true); acceptor.start()

  private def pipe(in: InputStream, out: OutputStream, onData: () => Unit, takeTurn: () => Boolean): Unit = {
    val t = new Thread(() => {
      val buf = new Array[Byte](65536)
      try {
        var n = in.read(buf)
        while (n >= 0) {
          onData()
          if (takeTurn()) { turnCounter.incrementAndGet(); if (delayMs > 0) Thread.sleep(delayMs) }
          out.write(buf, 0, n); out.flush()
          n = in.read(buf)
        }
      } catch { case _: Exception => () }
      finally { try out.close() catch { case _: Exception => () } }
    }, "delaying-proxy-pipe")
    t.setDaemon(true); t.start()
  }

  override def close(): Unit = { closed = true; try server.close() catch { case _: Exception => () } }
}
