package com.helio.api.routes

/** HEL-2239 D4: one column list of a response, written element by element from the vector the request already holds: nothing but the element being
 *  written is built. `source` and `kind` name what is written (the same vector may be written in several places, and in several element shapes), so its
 *  length is measured once per distinct pair. */
final class SchemaList private (val source: AnyRef, val kind: String, items: () => Iterator[String]) {

  /** The compact JSON of each element, in order; a fresh pass on every call. */
  def elements: Iterator[String] = items()

  def size: Int = items().size
}

object SchemaList {

  /** A list whose elements are `values` of `source`, each written by `json`. */
  def apply[A](source: AnyRef, kind: String)(values: () => Iterator[A])(json: A => String): SchemaList =
    new SchemaList(source, kind, () => values().map(json))
}
