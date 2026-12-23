package com.helio.domain.engine

import java.util.{LinkedHashSet => JLinkedHashSet, Set => JSet, TreeSet => JTreeSet}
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

  /** HEL-2221: the names that occur more than once, each once, sorted: the `groupBy(identity)` / `diff(distinct)` replacement, in `java.util` collections. */
  def duplicates(names: IterableOnce[String]): Vector[String] = firstRepeatOrder(names, new JTreeSet[String])

  /** The same names in the order each one is FIRST repeated: exactly `names.diff(names.distinct).distinct`, for messages that listed them that way. */
  def repeatedInOrder(names: IterableOnce[String]): Vector[String] = firstRepeatOrder(names, new JLinkedHashSet[String])

  private def firstRepeatOrder(names: IterableOnce[String], dups: JSet[String]): Vector[String] = {
    val seen = new JLinkedHashSet[String]
    names.iterator.foreach(n => if (!seen.add(n)) dups.add(n))
    Vector.from(dups.iterator().asScala)
  }
}
