package com.helio.domain.connectors

import com.mysql.cj.protocol.AuthenticationPlugin
import com.mysql.cj.protocol.a.NativePacketPayload

import java.io.{ByteArrayOutputStream, IOException}
import java.net.{InetAddress, ServerSocket, Socket, SocketException, SocketTimeoutException}
import java.nio.charset.StandardCharsets.UTF_8
import java.util.{List => JList}
import java.util.concurrent.{CompletableFuture, TimeUnit}
import javax.net.ssl.SSLSocketFactory

/** HEL-2256: a driver error raised from inside pgjdbc's own connect, after its TCP connect. */
final class DriverErrorSslFactory extends SSLSocketFactory {
  override def createSocket(s: Socket, host: String, port: Int, autoClose: Boolean): Socket = throw new NoClassDefFoundError("fake driver")
  override def getDefaultCipherSuites: Array[String]                                        = Array.empty
  override def getSupportedCipherSuites: Array[String]                                      = Array.empty
  override def createSocket(): Socket                                                       = throw new IOException("unused")
  override def createSocket(host: String, port: Int): Socket                                = throw new IOException("unused")
  override def createSocket(host: InetAddress, port: Int): Socket                           = throw new IOException("unused")
  override def createSocket(host: String, port: Int, local: InetAddress, localPort: Int): Socket      = throw new IOException("unused")
  override def createSocket(host: InetAddress, port: Int, local: InetAddress, localPort: Int): Socket = throw new IOException("unused")
}

/** HEL-2256: a driver error raised from inside Connector/J's own connect, after its TCP connect. */
final class DriverErrorAuthPlugin extends AuthenticationPlugin[NativePacketPayload] {
  override def getProtocolPluginName: String                                  = DriverErrorAuthPlugin.Name
  override def requiresConfidentiality(): Boolean                             = false
  override def isReusable: Boolean                                            = true
  override def setAuthenticationParameters(user: String, password: String): Unit = ()
  override def nextAuthenticationStep(fromServer: NativePacketPayload, toServer: JList[NativePacketPayload]): Boolean =
    throw new NoClassDefFoundError("fake driver")
}

object DriverErrorAuthPlugin {
  val Name = "helio_test_login"
}

/** A one-connection server on an ephemeral loopback port that takes a driver as far as the two classes above, then only
 *  watches whether the client closes the socket. */
final class HeldSocketServer(dialect: String) extends AutoCloseable {
  private val server = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
  private val ended  = new CompletableFuture[java.lang.Boolean]()
  val port: Int      = server.getLocalPort

  private val thread = new Thread(() => serve(), "held-socket-server")
  thread.setDaemon(true)
  thread.start()

  /** True when the client closed its socket; false when it was still open 4 s after the server's last byte. */
  def clientClosed: Boolean = ended.get(10, TimeUnit.SECONDS).booleanValue

  private def serve(): Unit =
    try {
      val s = server.accept()
      try {
        s.setSoTimeout(4000)
        val in = s.getInputStream
        if (dialect == "mysql") s.getOutputStream.write(greeting)
        else { in.readNBytes(8); s.getOutputStream.write('S') }
        try { while (in.read() >= 0) {}; ended.complete(true) }
        catch {
          case _: SocketTimeoutException => ended.complete(false)
          case _: SocketException        => ended.complete(true)
        }
      } finally s.close()
    } catch { case e: IOException => ended.completeExceptionally(e); () }

  /** Protocol 10 greeting naming [[DriverErrorAuthPlugin]], with no TLS offered. */
  private def greeting: Array[Byte] = {
    val caps = 0x1 | 0x8 | 0x200 | 0x2000 | 0x8000 | 0x80000
    val b    = new ByteArrayOutputStream()
    b.write(10)
    b.write("8.0.30\u0000".getBytes(UTF_8))
    b.write(Array[Byte](1, 0, 0, 0))
    b.write("abcdefgh\u0000".getBytes(UTF_8))
    b.write(Array[Byte]((caps & 0xff).toByte, ((caps >> 8) & 0xff).toByte, 33, 2, 0, ((caps >> 16) & 0xff).toByte, ((caps >> 24) & 0xff).toByte, 21))
    b.write(new Array[Byte](10))
    b.write("abcdefghijkl\u0000".getBytes(UTF_8))
    b.write(s"${DriverErrorAuthPlugin.Name}\u0000".getBytes(UTF_8))
    val payload = b.toByteArray
    Array[Byte](payload.length.toByte, 0, 0, 0) ++ payload
  }

  override def close(): Unit = { server.close(); thread.join(5000) }
}
