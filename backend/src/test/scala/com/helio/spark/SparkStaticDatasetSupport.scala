package com.helio.spark

import com.helio.domain.model._
import spray.json._

import java.time.Instant
import java.util.UUID
import scala.collection.mutable
import scala.concurrent.ExecutionContext

/** The implicit `ExecutionContext` and the static-dataset fixture shared by the SparkJobSubmitter specs. */
trait SparkStaticDatasetSupport {

  implicit val ec: ExecutionContext = ExecutionContext.global

  // In-memory payloads the `staticDs` helper stashes for each test; the mock DataSourceRepository serves them back.
  protected val staticPayloads = mutable.Map.empty[String, JsObject]

  /** Build a `DatasetSource` with the given columns and rows. The `{columns,
   *  rows}` JSON payload is stashed in `staticPayloads` keyed by id so the
   *  mock repo's `readDatasetRows` can serve it back. */
  protected def staticDs(
      cols: Seq[(String, String)],
      rows: Seq[Seq[JsValue]],
      idOverride: Option[String] = None
  ): DataSource = {
    val id      = DataSourceId(idOverride.getOrElse(UUID.randomUUID().toString))
    val colJson = JsArray(cols.map { case (n, t) =>
      JsObject("name" -> JsString(n), "type" -> JsString(t))
    }.toVector)
    val rowJson = JsArray(rows.map(r => JsArray(r.toVector)).toVector)
    val payload = JsObject("columns" -> colJson, "rows" -> rowJson)
    staticPayloads(id.value) = payload
    DatasetSource(
      id        = id,
      name      = "test-source",
      ownerId   = UserId("user-1"),
      createdAt = Instant.now(),
      updatedAt = Instant.now()
    )
  }

}
