package com.helio.domain.connectors

import com.helio.domain.engine.JsonFlattener
import spray.json.{JsNull, JsObject, JsValue}

import java.util.{HashSet => JHashSet}

/** HEL-2268: the rows a preview of one object shows, with the columns the schema has. `window` is the rows the schema is inferred from: nested objects
 *  are classified as maps or structs over all of it (fewer rows can give another answer), and the first `shown` of them are flattened as
 *  [[ObjectRowUnion]] flattens. A column none of the shown rows holds is added to the first of them as null, so the rows' keys together are the
 *  window's columns. A window over a limit on nested names is that limit's `Left`. */
private[connectors] object ObjectPreviewRows {

  def apply(window: Vector[JsValue], shown: Int): Either[String, Vector[JsValue]] = {
    val objects = window.collect { case o: JsObject => o }
    JsonFlattener.detectColumns(objects).map { counts =>
      val (head, rest) = objects.splitAt(shown)
      withColumnsOf(head.map(ObjectRowUnion.flatten(_, counts.mapPaths)), rest, counts.mapPaths)
    }
  }

  /** Only the first row is given the nulls: filling every row would multiply a wide, sparse file by the rows shown. */
  private def withColumnsOf(rows: Vector[JsObject], rest: Vector[JsObject], mapPaths: Set[String]): Vector[JsObject] =
    rows.headOption.fold(rows) { first =>
      // A java set: the names are a sender's, and it trees a crowded bucket (HEL-2212).
      val present = new JHashSet[String]
      rows.foreach(_.fields.keysIterator.foreach(present.add))
      val missing = Vector.newBuilder[(String, JsValue)]
      rest.foreach(JsonFlattener.leaves(_, mapPaths).foreach { case (name, _) => if (present.add(name)) missing += name -> JsNull })
      rows.updated(0, JsObject(first.fields ++ missing.result()))
    }
}
