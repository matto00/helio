package com.helio.domain.connectors

import com.helio.domain.engine.{JsonFlattener, SchemaInferenceEngine, SourceReadLimits}
import com.helio.domain.model.DataFieldType
import spray.json.{JsNull, JsObject, JsString, JsValue}

import scala.collection.mutable

/** The rows one object contributes (already cut to the row cap), at its place in name order. */
final case class ObjectRows(position: Int, rows: Vector[JsValue])

/** HEL-583 D6: the rows of several objects as one row set with one column list. In this order: the column and name limits over ALL rows (so map
 *  classification and the same-hash guard hold for the union, not per object); the cell limit and the charge of the null-filled size, before anything
 *  is built; flattening with the union's map paths, an object leaf becoming its JSON text; the type check between objects; then the null fill, which
 *  comes after flattening because a null at `a` beside an `a.x` elsewhere would invent a column. */
object ObjectRowUnion {

  /** `charged` is what the rows-pool account already holds for these rows and `tally` their counts. */
  def union(
      objects: Vector[ObjectRows],
      maxCells: Long,
      budgetBytes: Long,
      tally: RestRowEstimate.Tally,
      charged: Long,
      account: RowsAccount
  ): Either[String, Vector[JsValue]] = {
    val all = objects.flatMap(_.rows).collect { case o: JsObject => o }
    JsonFlattener.detectColumns(all).left.map(unionLimit).flatMap { counts =>
      val cells  = all.size.toLong * counts.columns
      val filled = SourceReadLimits.restRowBytes(all.size.toLong, math.max(tally.values, cells), math.max(tally.keys, cells), tally.chars)
      if (cells > maxCells) Left(MultiObjectMessages.cells(maxCells))
      else if (filled > budgetBytes) Left(MultiObjectMessages.budget(budgetBytes))
      else if (account != null && filled > charged && !account.charge(filled - charged)) Left(SourceReadLimits.SourceRowsBusyMessage)
      else reconcile(objects.map(o => o.position -> o.rows.collect { case r: JsObject => flatten(r, counts.mapPaths) }))
    }
  }

  /** A union's same-hash names cannot be fixed by a root selector, so the refusal says what can be done. */
  private def unionLimit(err: String): String =
    if (err == SourceReadLimits.FlattenSameHashMessage) SourceReadLimits.HeaderSameHashMessage else err

  private[connectors] def flatten(row: JsObject, mapPaths: Set[String]): JsObject =
    JsObject(JsonFlattener.flattenJsObject(row, mapPaths).fields.map {
      case (name, o: JsObject) => name -> (JsString(o.compactPrint): JsValue)
      case leaf                => leaf
    })

  private def reconcile(objects: Vector[(Int, Vector[JsObject])]): Either[String, Vector[JsValue]] = {
    val names = mutable.TreeSet.empty[String]
    objects.foreach { case (_, rows) => rows.foreach(_.fields.keysIterator.foreach(names += _)) }
    val columns = names.toVector
    clash(objects, columns).toLeft {
      objects.flatMap { case (_, rows) =>
        rows.map(row => JsObject(columns.iterator.map(c => c -> row.fields.getOrElse(c, JsNull)).toMap): JsValue)
      }
    }
  }

  /** The first object, in name order, holding a column whose type does not agree with the objects before it. Nulls have no type. */
  private def clash(objects: Vector[(Int, Vector[JsObject])], columns: Vector[String]): Option[String] = {
    val seen = Array.fill[Option[DataFieldType]](columns.size)(None)
    objects.iterator.flatMap { case (position, rows) =>
      columns.iterator.zipWithIndex.flatMap { case (column, i) =>
        SchemaInferenceEngine.columnType(rows.iterator.flatMap(_.fields.get(column))).flatMap { found =>
          seen(i) match {
            case None =>
              seen(i) = Some(found)
              None
            case Some(before) =>
              val joined = SchemaInferenceEngine.join(before, found)
              if (joined.isDefined) { seen(i) = joined; None }
              else Some(MultiObjectMessages.typeClash(position, i + 1))
          }
        }
      }
    }.nextOption()
  }
}
