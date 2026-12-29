package com.helio.domain.connectors

import com.helio.domain.engine.{JsonFlattener, LinkedNameMap}
import spray.json.{JsNull, JsObject, JsValue}

import java.util.{HashSet => JHashSet}

/** HEL-2268, HEL-2285: the rows a preview shows, with the columns the schema has. A column none of the shown rows holds is added to the first shown object
 *  row as null, so the rows' keys together are the columns, and every object row's keys are in the schema's order (code units of the full name). A row
 *  that is not an object stays as it is, in place. */
private[helio] object ObjectPreviewRows {

  /** `window` is the rows the schema is inferred from: nested objects are classified as maps or structs over all of it (fewer rows can give another
   *  answer), and the first `shown` of them are flattened as [[ObjectRowUnion]] flattens. A window over a limit on nested names is that limit's `Left`. */
  def apply(window: Vector[JsValue], shown: Int): Either[String, Vector[JsValue]] =
    JsonFlattener.detectColumns(window.collect { case o: JsObject => o }).map { counts =>
      val (head, rest) = window.splitAt(shown)
      val rows = head.map {
        case o: JsObject => ObjectRowUnion.flatten(o, counts.mapPaths)
        case other       => other
      }
      val later = rest.iterator.flatMap {
        case o: JsObject => JsonFlattener.leaves(o, counts.mapPaths).iterator.map(_._1)
        case _           => Iterator.empty[String]
      }
      completed(rows, later)
    }

  /** `rows` already flat, and the column names the source has. */
  def withColumns(rows: Vector[JsValue], names: Iterable[String]): Vector[JsValue] = completed(rows, names.iterator)

  /** Only the first object row is given the nulls: filling every row would multiply a wide, sparse reply by the rows shown. */
  private def completed(rows: Vector[JsValue], names: Iterator[String]): Vector[JsValue] = {
    val first = rows.indexWhere(_.isInstanceOf[JsObject])
    if (first < 0) rows
    else {
      // A java set: the names are a sender's, and it trees a crowded bucket (HEL-2212).
      val present = new JHashSet[String]
      rows.foreach {
        case o: JsObject => o.fields.keysIterator.foreach(present.add)
        case _           => ()
      }
      val missing = names.filter(present.add).map(_ -> (JsNull: JsValue)).toVector
      rows.zipWithIndex.map {
        case (o: JsObject, i) => ordered(o.fields.toVector ++ (if (i == first) missing else Vector.empty))
        case (other, _)       => other
      }
    }
  }

  private def ordered(fields: Vector[(String, JsValue)]): JsValue = JsObject(LinkedNameMap.from(fields.sortBy(_._1)))
}
