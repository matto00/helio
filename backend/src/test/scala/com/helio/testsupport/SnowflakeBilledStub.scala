package com.helio.testsupport

import com.helio.domain.connectors.{SnowflakeConnectorDriver, SnowflakeDriverSupport, SnowflakeTestKeys}
import org.scalatest.Suite
import spray.json._

/** HEL-2288: [[SnowflakeDriverSupport]]'s loopback stub and a driver over it, held by a fixture that already mixes in the BigQuery
 *  stub (the two share member names, so they cannot be one object). Abstract, so test discovery never runs it as a suite. */
abstract class SnowflakeBilledStub extends Suite with SnowflakeDriverSupport {

  lazy val driver: SnowflakeConnectorDriver = new TestDriver()

  /** The key a stored source holds; the driver signs with the same one, which the stub verifies. */
  def privateKey: String = SnowflakeTestKeys.privatePem

  def accountName: String = account
  def userName: String    = sfUser

  /** One text column `name` with one row, for every statement; the free `EXPLAIN` is answered the same way. */
  def start(): Unit = {
    beforeAll()
    script = standard(s => result(s.handle, Seq(column("name", "text")), Seq(Seq(Some("alice")))))
  }

  def stop(): Unit = afterAll()

  def forget(): Unit = clearSeen()

  /** Every request the stub was sent, of any kind. */
  def requests: Int = seenList.size

  /** The statements that start a warehouse: every submit but the compile-only `EXPLAIN`. */
  def queries: Int = submits.count(!_.isExplain)

  def problems: List[String] = seenList.flatMap(_.problem)
}
