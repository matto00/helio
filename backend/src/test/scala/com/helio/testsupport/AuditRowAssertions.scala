package com.helio.testsupport

import com.helio.infrastructure.crypto.TokenHashing
import org.scalatest.matchers.should.Matchers
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.Locale
import scala.concurrent.Await
import scala.concurrent.duration.DurationInt

/** HEL-562 D17: reading stored `audit_events` rows whole, and asserting that a typed address is in none of a row's columns. */
trait AuditRowAssertions { this: Matchers =>

  /** Every audit row, every column, keyed by id. */
  protected def storedAuditRows(db: JdbcBackend.Database): Map[String, JsObject] =
    Await.result(db.run(sql"SELECT id::text, to_jsonb(a)::text FROM audit_events a".as[(String, String)]), 10.seconds)
      .map { case (id, row) => id -> row.parseJson.asJsObject }.toMap

  /** The rows written by `body`, once `expected` of them have arrived (audit writes are not awaited by the request). */
  protected def auditRowsWrittenBy(db: JdbcBackend.Database, expected: Int)(body: => Unit): Vector[JsObject] = {
    val before = storedAuditRows(db).keySet
    body
    val deadline = System.nanoTime() + 5.seconds.toNanos
    def fresh    = (storedAuditRows(db) -- before).values.toVector
    var rows     = fresh
    while (rows.size < expected && System.nanoTime() < deadline) { Thread.sleep(25); rows = fresh }
    Thread.sleep(150)
    fresh
  }

  /** Neither the address, nor its part before or after the `@`, nor the plain SHA-256 of it as typed or normalised. */
  protected def holdNothingOfAddress(rows: Seq[JsObject], typed: String): Unit = {
    val normalised = typed.trim.toLowerCase(Locale.ROOT)
    val needles    = normalised +: normalised.split("@").toVector :+ TokenHashing.sha256Hex(normalised) :+ TokenHashing.sha256Hex(typed)
    rows should not be empty
    rows.foreach { row =>
      val text = row.compactPrint.toLowerCase(Locale.ROOT)
      needles.foreach(needle => withClue(s"needle ${needles.indexOf(needle)} in the row of ${row.fields("action")}: ")(text should not include needle))
    }
  }

  /** `action reason userId` of a row, `-` where the metadata has no `userId`; fails on any other metadata key. */
  protected def outcome(row: JsObject): String = {
    val metadata = row.fields("metadata").asJsObject.fields
    (metadata.keySet -- Set("reason", "userId")) shouldBe empty
    val text = (key: String) => metadata.get(key).fold("-") { case JsString(s) => s; case other => other.compactPrint }
    s"${row.fields("action").convertTo[String](DefaultJsonProtocol.StringJsonFormat)} ${text("reason")} ${text("userId")}"
  }
}
