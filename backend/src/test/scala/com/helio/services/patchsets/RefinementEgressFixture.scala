package com.helio.services.patchsets

import com.helio.services.sources.ContentSourceSupport
import com.sun.net.httpserver.HttpServer

import java.io.IOException
import java.net.{InetAddress, InetSocketAddress, ServerSocket}
import java.util.concurrent.atomic.AtomicInteger
import scala.util.{Success, Try}

/** HEL-2007: a loopback fixture that COUNTS what actually reaches it, so "no request" is observed on the wire rather than
 *  inferred from a mock. The production egress guard refuses loopback, so the fixture is reached under a NAMED host that only
 *  the injectable resolve/isBlocked seams admit (every other host keeps the real guard); without that a zero count would hold
 *  with or without the gate under test. */
final class RefinementEgressFixture(val name: String = "refine-fixture.test") {

  private val loopback = InetAddress.getByName("127.0.0.1")

  private val httpCount = new AtomicInteger(0)
  private val sqlCount  = new AtomicInteger(0)

  private val http = HttpServer.create(new InetSocketAddress(loopback, 0), 0)
  http.createContext("/", exchange => {
    httpCount.incrementAndGet()
    val body = """[{"a":1,"b":"x"}]""".getBytes("UTF-8")
    exchange.getResponseHeaders.add("Content-Type", "application/json")
    exchange.sendResponseHeaders(200, body.length.toLong)
    exchange.getResponseBody.write(body)
    exchange.close()
  })
  http.start()

  private val sql = new ServerSocket(0, 50, loopback)
  private val acceptor = new Thread(() =>
    try while (true) { val s = sql.accept(); sqlCount.incrementAndGet(); s.close() }
    catch { case _: IOException => () }
  )
  acceptor.setDaemon(true)
  acceptor.start()

  val httpPort: Int = http.getAddress.getPort
  val sqlPort: Int  = sql.getLocalPort

  def httpRequests: Int = httpCount.get()
  def sqlAccepts: Int   = sqlCount.get()

  def reset(): Unit = { httpCount.set(0); sqlCount.set(0) }

  val resolveHost: String => Try[Array[InetAddress]] =
    h => if (h == name) Success(Array(loopback)) else ContentSourceSupport.defaultResolveHost(h)

  /** The SQL drivers resolve the host themselves (not through [[resolveHost]]), so a SQL root can only reach the fixture as
   *  `localhost`, the one loopback name the real resolver knows: the same admission the existing SQL specs use. */
  val sqlHost: String = "localhost"

  val isBlocked: (String, InetAddress) => Boolean =
    (h, addr) => if (h == name || h == sqlHost) false else ContentSourceSupport.isBlockedAddress(addr)

  def restUrl(path: String = "/data"): String = s"http://$name:$httpPort$path"

  def sqlUrl: String = s"postgresql://$sqlHost:$sqlPort/app"

  def stop(): Unit = { http.stop(0); sql.close() }
}
