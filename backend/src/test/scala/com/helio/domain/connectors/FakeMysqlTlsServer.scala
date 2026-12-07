package com.helio.domain.connectors

import java.io.{ByteArrayOutputStream, DataInputStream, InputStream, OutputStream}
import java.net.{InetAddress, ServerSocket, Socket}
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.{SSLContext, SSLSocket}

/** HEL-1864 D6: a minimal in-test MySQL front door. It sends a protocol-10 greeting advertising CLIENT_PROTOCOL_41, CLIENT_SECURE_CONNECTION
 *  and CLIENT_PLUGIN_AUTH (Connector/J refuses a greeting without them for a reason unrelated to TLS), with CLIENT_SSL only when `offerSsl`.
 *  It records whether a HandshakeResponse (the packet that carries the user name) reached it, in plaintext or over TLS. */
final class FakeMysqlTlsServer(tls: Option[SSLContext], offerSsl: Boolean, breakTls: Boolean = false) extends AutoCloseable {

  private val server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
  val port: Int = server.getLocalPort

  /** The client asked to switch to TLS (the SSLRequest packet arrived). */
  val sslRequested = new AtomicBoolean(false)

  /** The server side of the TLS handshake completed. */
  val tlsCompleted = new AtomicBoolean(false)

  /** A HandshakeResponse arrived over a plain socket / over TLS. */
  val plaintextResponse = new AtomicBoolean(false)
  val tlsResponse       = new AtomicBoolean(false)

  private val thread = new Thread(() => acceptLoop(), "fake-mysql-tls")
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
    val out = sock.getOutputStream
    writePacket(out, 0, greeting())
    val in     = sock.getInputStream
    val packet = readPacket(in)
    if (offerSsl && packet.length == 32 && tls.isDefined) {
      sslRequested.set(true)
      if (breakTls) { out.write(Array.fill[Byte](32)(0x41)); out.flush() }
      else {
        val ssl = tls.get.getSocketFactory.createSocket(sock, null, sock.getPort, false).asInstanceOf[SSLSocket]
        ssl.setUseClientMode(false)
        ssl.startHandshake()
        tlsCompleted.set(true)
        readPacket(ssl.getInputStream)
        tlsResponse.set(true)
      }
    } else if (packet.length > 32) plaintextResponse.set(true)
  }

  private def greeting(): Array[Byte] = {
    val caps = 0x1 | 0x4 | 0x8 | 0x200 | (if (offerSsl) 0x800 else 0) | 0x2000 | 0x8000 | (1 << 19) | (1 << 21)
    val b    = new ByteArrayOutputStream()
    b.write(0x0a)
    b.write("8.0.0-fake".getBytes("US-ASCII")); b.write(0)
    b.write(Array[Byte](1, 0, 0, 0))
    b.write("abcdefgh".getBytes("US-ASCII")); b.write(0)
    b.write(Array[Byte]((caps & 0xff).toByte, ((caps >> 8) & 0xff).toByte))
    b.write(45)
    b.write(Array[Byte](2, 0))
    b.write(Array[Byte](((caps >> 16) & 0xff).toByte, ((caps >> 24) & 0xff).toByte))
    b.write(21)
    b.write(new Array[Byte](10))
    b.write("ijklmnopqrst".getBytes("US-ASCII")); b.write(0)
    b.write("mysql_native_password".getBytes("US-ASCII")); b.write(0)
    b.toByteArray
  }

  private def writePacket(out: OutputStream, seq: Int, payload: Array[Byte]): Unit = {
    out.write(Array[Byte]((payload.length & 0xff).toByte, ((payload.length >> 8) & 0xff).toByte, ((payload.length >> 16) & 0xff).toByte, seq.toByte))
    out.write(payload); out.flush()
  }

  private def readPacket(in: InputStream): Array[Byte] = {
    val d      = new DataInputStream(in)
    val header = new Array[Byte](4)
    d.readFully(header)
    val len = (header(0) & 0xff) | ((header(1) & 0xff) << 8) | ((header(2) & 0xff) << 16)
    val buf = new Array[Byte](len)
    d.readFully(buf)
    buf
  }

  override def close(): Unit = server.close()
}
