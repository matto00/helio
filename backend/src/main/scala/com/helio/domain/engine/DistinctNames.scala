package com.helio.domain.engine

import java.util.{LinkedHashSet => JLinkedHashSet}
import scala.jdk.CollectionConverters._

/** HEL-2212 D8a: the names of columns that came from a source, once each, in first-seen order.
 *
 *  Use this, and not `distinct`, `toSet` into a mutable set or a `mutable` map, for ANY collection of names a source's reply, file or rows chose. A Scala
 *  `mutable` hashed collection keeps names whose hash codes land in one bucket in a chain, so tens of thousands of such names (each passing the same-hash
 *  check, which only limits names with one hash CODE) make every build quadratic. A `java.util` hashed collection turns a crowded bucket into a tree ordered by the
 *  string itself, so a lookup costs a logarithm whatever the names are. */
object DistinctNames {

  def of(names: IterableOnce[String]): Vector[String] = {
    val seen = new JLinkedHashSet[String]
    names.iterator.foreach(n => seen.add(n))
    Vector.from(seen.iterator().asScala)
  }
}
