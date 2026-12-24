package com.helio.domain.connectors

import com.helio.domain.model.SqlSourceConfig
import com.helio.testsupport.{AcceptRecordingListener, SqlTestTls}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.InetAddress
import java.util.concurrent.ConcurrentLinkedQueue
import scala.jdk.CollectionConverters._
import scala.util.{Success, Try}

/** HEL-2088 D6 (b): every blocked address class is refused under the PRODUCTION `isBlocked`, for both dialects, with a fake resolver
 *  and a `.invalid` host (so no real DNS can decide the outcome: a refusal says "disallowed address", never "Could not resolve", and the
 *  fake resolver is recorded as having been asked for exactly that host). Where the blocked class is loopback, a listener proves zero
 *  accepted connections; every other class has no listener to open (no spec connects to a non-loopback address). */
class SqlHostSeamBlockedClassesSpec extends AnyWordSpec with Matchers {

  private val blockedClasses = Seq(
    "loopback v4"            -> "127.0.0.1",
    "loopback v6"            -> "::1",
    "10/8"                   -> "10.1.2.3",
    "172.16/12"              -> "172.16.5.4",
    "192.168/16"             -> "192.168.1.9",
    "link-local"             -> "169.254.1.1",
    "cloud metadata"         -> "169.254.169.254",
    "unique-local fd00::/8"  -> "fd00::1234",
    "any-local v4"           -> "0.0.0.0",
    "any-local v6"           -> "::",
    "multicast v4"           -> "224.0.0.1",
    "multicast v6"           -> "ff02::1",
    "0/8"                    -> "0.0.0.1",
    "100.64/10"              -> "100.64.0.1",
    "192.0.0/24"             -> "192.0.0.1",
    "198.18/15"              -> "198.18.0.1",
    "240/4"                  -> "240.0.0.1",
    "v4-compatible metadata" -> "::169.254.169.254",
    "v4-translated metadata" -> "::ffff:0:a9fe:a9fe",
    "nat64 metadata"         -> "64:ff9b::a9fe:a9fe",
    "local-use nat64"        -> "64:ff9b:1::1",
    "teredo"                 -> "2001::1",
    "6to4 metadata"          -> "2002:a9fe:a9fe::1"
  )

  private def cfg(dialect: String, host: String, port: Int): SqlSourceConfig =
    SqlTestTls.insecure(SqlSourceConfig(dialect, host, port, "appdb", "someuser", "somepassword", "SELECT 1"))

  for {
    dialect         <- Seq("postgresql", "mysql")
    (label, literal) <- blockedClasses
  } s"$dialect with a fake host mapped to $label ($literal)" should {

    "be refused with the disallowed-address message under the production predicate, asking only the fake resolver" in {
      val listener = AcceptRecordingListener.start()
      try {
        val asked    = new ConcurrentLinkedQueue[String]()
        val host     = s"blocked-${label.replaceAll("[^a-z0-9]+", "-")}.seam-b.invalid"
        val resolver = (h: String) => { asked.add(h); Success(Array(InetAddress.getByName(literal))) }
        val result   = Try(SqlConnectorDriver.connect(cfg(dialect, host, listener.port), resolver))
        result.foreach(_.close())
        val ex = result.failed.get
        ex shouldBe a[SqlEgressRefusedException]
        ex.getMessage should include("disallowed address")
        ex.getMessage should not include "Could not resolve"
        asked.asScala.toList shouldBe List(host)
        val (accepted, sentinel) = listener.acceptedThroughSentinel()
        accepted shouldBe List(sentinel)
      } finally listener.close()
    }
  }
}
