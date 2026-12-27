package com.helio.testsupport

import java.io.IOException
import java.net.{InetAddress, ServerSocket}
import java.nio.charset.StandardCharsets.ISO_8859_1
import java.util.concurrent.atomic.AtomicReference

/** A loopback server (port 0) that answers every request with exactly the text it is given, so a spec can write reply bytes that no HTTP
 *  server library would send. */
final class RawReplyServer {

  private val socket = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))

  val reply = new AtomicReference[String]("HTTP/1.1 200 OK\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")

  val port: Int = socket.getLocalPort

  private val thread = new Thread(() => {
    try
      while (true) {
        val client = socket.accept()
        try {
          client.setSoTimeout(5000)
          val in   = client.getInputStream
          val read = new StringBuilder
          var byte = 0
          while (!read.endsWith("\r\n\r\n") && { byte = in.read(); byte >= 0 }) read.append(byte.toChar)
          // The body is read too, so that closing the socket does not reset the connection under the reply.
          val length = "(?i)content-length: *(\\d+)".r.findFirstMatchIn(read).fold(0)(_.group(1).toInt)
          in.readNBytes(length)
          client.getOutputStream.write(reply.get.getBytes(ISO_8859_1))
          client.getOutputStream.flush()
          client.shutdownOutput()
          while (in.read() >= 0) {}
        } catch { case _: IOException => () }
        finally client.close()
      }
    catch { case _: IOException => () }
  })
  thread.setDaemon(true)
  thread.start()

  def stop(): Unit = { socket.close(); thread.join(5000) }
}
