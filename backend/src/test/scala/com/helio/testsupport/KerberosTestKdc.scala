package com.helio.testsupport

import java.io.IOException
import java.net.{DatagramPacket, DatagramSocket, InetAddress}
import java.nio.file.{Files, Path}
import java.util.concurrent.atomic.AtomicInteger

/** HEL-2256: a key server of the tests' own that receives requests and never answers. One per JVM, because the JDK reads the Kerberos
 *  configuration once and keeps it; the system property naming the file is set only while [[during]] runs. Suites of one forked JVM run
 *  one after another (`Test / testForkedParallel := false`), so no other suite runs beside it. */
object KerberosTestKdc {
  val Realm = "X.INVALID"

  private val received = new AtomicInteger(0)

  def requests: Int = received.get

  private lazy val config: Path = {
    val socket = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
    val listen = new Thread(() =>
      try while (true) { socket.receive(new DatagramPacket(new Array[Byte](4096), 4096)); received.incrementAndGet() }
      catch { case _: IOException => () }, "kerberos-test-kdc")
    listen.setDaemon(true)
    listen.start()
    val file = Files.createTempFile("krb5-test", ".conf") // temp-dir-hygiene: reviewed — one per JVM, deleted on exit
    file.toFile.deleteOnExit()
    // A short per-request timeout and one try, so a step left behind ends soon.
    Files.writeString(file, s"""[libdefaults]
      | default_realm = $Realm
      | dns_lookup_kdc = false
      | udp_preference_limit = 4096
      | kdc_timeout = 8000
      | max_retries = 1
      |[realms]
      | $Realm = {
      |  kdc = 127.0.0.1:${socket.getLocalPort}
      | }
      |""".stripMargin)
    file
  }

  def during[T](body: => T): T = {
    val key      = "java.security.krb5.conf"
    val previous = Option(System.getProperty(key))
    System.setProperty(key, config.toString)
    try body
    finally {
      previous.fold { System.clearProperty(key); () }(v => { System.setProperty(key, v); () })
    }
  }
}
