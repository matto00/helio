package com.helio.services.sources

import com.helio.domain.connectors.SqlSyncCharge
import com.helio.domain.engine.{SchemaInferenceEngine, StoredRowsPrice}
import com.helio.domain.model.InferredSchema
import com.helio.infrastructure.persistence.sources.{AppendBatch, IncrementalFacts}
import spray.json._

import java.nio.charset.StandardCharsets.UTF_8
import java.time.Instant
import java.util.UUID
import scala.collection.immutable.TreeSet

/** HEL-2279 D3.3: a sync's rows as the payloads of the store. */
private[sources] object SqlSyncPayloads {

  private val MaxTextBytes: Long = SqlSyncCharge.PayloadTextBytes
  private val MaxPrice: Long     = 32L * 1024 * 1024

  private final case class Row(json: JsObject, text: String, bytes: Long, price: Long)

  /** In the rows' order, each payload at most `MaxTextBytes` of text and `MaxPrice` of price, or one row. */
  private def chunks(rows: Vector[Row]): Vector[Vector[Row]] = {
    val (done, open, _, _) = rows.foldLeft((Vector.empty[Vector[Row]], Vector.empty[Row], 0L, 0L)) { case ((done, open, bytes, price), row) =>
      if (open.nonEmpty && (bytes + row.bytes > MaxTextBytes || price + row.price > MaxPrice))
        (done :+ open, Vector(row), row.bytes, row.price)
      else (done, open :+ row, bytes + row.bytes, price + row.price)
    }
    if (open.isEmpty) done else done :+ open
  }

  private def batch(rows: Vector[Row], at: Instant): AppendBatch = {
    val text                = rows.map(_.text).mkString("[", ",", "]")
    val (fields, untyped)   = SchemaInferenceEngine.fieldsAndUntyped(rows.map(_.json), Set.empty)
    val facts = IncrementalFacts(TreeSet.from(untyped), TreeSet.empty[String], TreeSet.empty[String], StoredRowsPrice.heapBytes(text, 0L))
    AppendBatch(UUID.randomUUID(), text, rows.size, text.getBytes(UTF_8).length,
      Some(SchemaInferenceFacade.toSchemaFields(InferredSchema(fields))), at, facts)
  }

  /** `rows` with their compact texts. With more rows than `perPayload`, the ones past it (the row kept beyond the row cap) get a
   *  payload of their own, so that the store's row limit stays exact. */
  def apply(rows: Vector[(JsObject, String)], perPayload: Int, at: Instant): Vector[AppendBatch] = {
    val (within, beyond) = rows.map { case (json, text) =>
      Row(json, text, text.getBytes(UTF_8).length.toLong, StoredRowsPrice.textClaim(s"[$text]"))
    }.splitAt(perPayload)
    (chunks(within) ++ chunks(beyond)).map(batch(_, at))
  }
}
