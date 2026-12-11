package com.helio.api.routes.audit

import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.nio.file.{Files, Paths}
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import scala.concurrent.Await
import scala.concurrent.duration.DurationInt

/** Shared helpers for the HEL-2047 audit sort specs: the seam fixtures under `shared-test-fixtures/audit-sort/` and a
 *  direct insert onto the privileged pool (the repository's `append` cannot set `created_at`, which the tie fixtures
 *  need). */
object AuditSortFixtures {

  private val dir = Paths.get("../shared-test-fixtures/audit-sort")

  private def readJson(name: String): JsObject =
    new String(Files.readAllBytes(dir.resolve(name)), "UTF-8").parseJson.asJsObject

  private def strings(v: JsValue): Vector[String] = v.asInstanceOf[JsArray].elements.map(_.asInstanceOf[JsString].value)

  private val sortOptions: JsObject = readJson("sort-options.json")
  private val labels: JsObject      = readJson("labels.json")

  val Sorts: Vector[String]      = strings(sortOptions.fields("sorts"))
  val Directions: Vector[String] = strings(sortOptions.fields("directions"))

  def actionLabels: Map[String, String] =
    labels.fields("actions").asJsObject.fields.map { case (k, v) => k -> v.asInstanceOf[JsString].value }
  def actorLabels: Map[String, String] =
    labels.fields("actors").asJsObject.fields.map { case (k, v) => k -> v.asInstanceOf[JsString].value }

  /** One audit row for [[insert]]. */
  final case class Row(
      actor: Option[String],
      source: String = "ui",
      action: String = "dashboard.create",
      resourceType: String = "dashboard",
      resourceId: Option[String] = None,
      tokenId: Option[String] = None,
      createdAt: Instant = Instant.now()
  )

  /** Inserts on whichever (privileged) database is passed; returns the new id. */
  def insert(db: JdbcBackend.Database, r: Row): String = {
    val id = UUID.randomUUID().toString
    Await.result(
      db.run(
        sqlu"""INSERT INTO audit_events (id, actor_user_id, actor_token_id, source, action, resource_type, resource_id, metadata, created_at)
               VALUES ($id::uuid, ${r.actor}::uuid, ${r.tokenId}::uuid, ${r.source}, ${r.action}, ${r.resourceType}, ${r.resourceId},
                       '{}'::jsonb, ${Timestamp.from(r.createdAt)})"""
      ),
      10.seconds
    )
    id
  }

  /** At least 25 events with deliberate ties (shared action, source, created_at) and nulls (resource_id, token). */
  def tieRows(actor: String): Seq[Row] = {
    val t0      = Instant.parse("2026-03-01T00:00:00Z")
    val actions = Seq("dashboard.create", "auth.login", "panel.update", "unmapped.code", "token.create")
    val sources = Seq("ui", "pat", "system", "mcp")
    val tokens  = Seq(UUID.fromString("00000000-0000-0000-0000-000000000001").toString, UUID.fromString("00000000-0000-0000-0000-000000000002").toString)
    // Within one source (i % 4) the token alternates between two distinct ids, so the token-id order is exercised.
    (0 until 32).map { i =>
      Row(
        actor        = Some(actor),
        source       = sources(i % sources.size),
        action       = actions(i % actions.size),
        resourceType = if (i % 3 == 0) "dashboard" else "panel",
        resourceId   = if (i % 4 == 0) None else Some(s"r-${i % 5}"),
        tokenId      = if (i % 2 == 0) Some(tokens((i / 4) % tokens.size)) else None,
        createdAt    = t0.plusSeconds((i / 4).toLong) // groups of four share created_at
      )
    }
  }
}
