package com.helio.domain.engine

import java.util.{LinkedHashMap => JLinkedHashMap}
import scala.annotation.unchecked.uncheckedVariance
import scala.collection.immutable.{AbstractMap, SeqMap, StrictOptimizedMapOps, Iterable => ImmutableIterable}
import scala.collection.{MapFactory, MapFactoryDefaults, mutable}
import scala.jdk.CollectionConverters._

/** HEL-2234 D2: an insertion-ordered immutable map that builds in ONE pass whatever its keys hash to. Scala's immutable `HashMap` keeps keys with one hash code in a
 *  collision node searched linearly, so a row of n column names that share a hash code (a pivot's generated names can) costs n^2/2 comparisons to build, and `VectorMap` keeps
 *  a `HashMap` index of its own. This map holds a `java.util.LinkedHashMap`, which turns a crowded bin into a tree ordered by `String.compareTo`, so a build costs up to a logarithm
 *  a key. The table is filled only by the builder and never changed after `result()`.
 *
 *  Iteration is insertion order; a later duplicate key overwrites the value and keeps the first position (as `VectorMap`). `get` and `contains` use `containsKey`, so a present
 *  `null` cell is `Some(null)` and an absent key is `None`. `updated` and `removed` copy the table (O(n) a call): build a row in one `map`/`++`/`transform`, never one key at a time.
 *  Keys must be `Comparable` for the tree bin to work; only `String` keys are used. */
final class LinkedNameMap[K, +V] private (private val table: JLinkedHashMap[K, V @uncheckedVariance])
    extends AbstractMap[K, V]
    with SeqMap[K, V]
    with StrictOptimizedMapOps[K, V, LinkedNameMap, LinkedNameMap[K, V]]
    with MapFactoryDefaults[K, V, LinkedNameMap, ImmutableIterable] {

  override def mapFactory: MapFactory[LinkedNameMap] = LinkedNameMap

  override def empty: LinkedNameMap[K, V] = LinkedNameMap.empty

  override def size: Int = table.size

  override def knownSize: Int = table.size

  override def isEmpty: Boolean = table.isEmpty

  override def contains(key: K): Boolean = table.containsKey(key)

  def get(key: K): Option[V] = if (table.containsKey(key)) Some(table.get(key)) else None

  override def getOrElse[V1 >: V](key: K, default: => V1): V1 = if (table.containsKey(key)) table.get(key) else default

  def iterator: Iterator[(K, V)] = table.entrySet().iterator().asScala.map(e => (e.getKey, e.getValue))

  override def keysIterator: Iterator[K] = table.keySet().iterator().asScala

  override def valuesIterator: Iterator[V] = table.values().iterator().asScala

  def updated[V1 >: V](key: K, value: V1): LinkedNameMap[K, V1] = {
    val copy = new JLinkedHashMap[K, V1](table)
    copy.put(key, value)
    new LinkedNameMap(copy)
  }

  def removed(key: K): LinkedNameMap[K, V] =
    if (!table.containsKey(key)) this
    else {
      val copy = new JLinkedHashMap[K, V](table)
      copy.remove(key)
      new LinkedNameMap(copy)
    }
}

object LinkedNameMap extends MapFactory[LinkedNameMap] {

  def empty[K, V]: LinkedNameMap[K, V] = new LinkedNameMap(new JLinkedHashMap[K, V])

  def from[K, V](it: IterableOnce[(K, V)]): LinkedNameMap[K, V] = it match {
    case m: LinkedNameMap[K, V] @unchecked => m
    case _                                 => (newBuilder[K, V] ++= it).result()
  }

  def newBuilder[K, V]: mutable.Builder[(K, V), LinkedNameMap[K, V]] = new mutable.Builder[(K, V), LinkedNameMap[K, V]] {
    private var table = new JLinkedHashMap[K, V]

    def addOne(entry: (K, V)): this.type = { table.put(entry._1, entry._2); this }

    def clear(): Unit = table = new JLinkedHashMap[K, V]

    def result(): LinkedNameMap[K, V] = { val done = new LinkedNameMap(table); table = new JLinkedHashMap[K, V]; done }
  }
}
