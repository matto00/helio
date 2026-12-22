package com.helio.domain.steps

import com.helio.domain.steps.ValueCanon.Canon

import java.util.{HashMap => JHashMap, TreeMap => JTreeMap}
import scala.collection.immutable.HashMap
import scala.collection.mutable
import scala.collection.mutable.ArrayBuffer

/** HEL-2222: the one way the steps group, index or de-duplicate rows by a CELL VALUE (or a vector of them). Use it where you would write `rows.groupBy(key)`, a
 *  `Set` or `distinct` over values, or a `Map` indexed by a value; never a Scala hashed collection keyed by a cell value. Cell values come from users, and
 *  values chosen to share one hash code make every Scala hashed collection linear per key (16,000 such values took 3 seconds in `groupBy`).
 *
 *  It groups by `key.##` first, in a `java.util.HashMap[Integer, _]` (distinct hash codes that land in one bucket are tree-ordered by Java, so they cost a
 *  logarithm). Keys with ONE `##` live in a [[Bucket]]: a short list searched with `==` (exactly today's equality) while it holds at most [[Bucket.Crowded]]
 *  keys, then also a `TreeMap` on [[ValueCanon]], so a lookup compares with the few keys that can be `==` instead of all of them.
 *
 *  Same groups, same group keys (the FIRST instance seen, as `groupBy` keeps: `1L` then `1.0` give a group keyed `1L`) and, from [[inGroupByOrder]], the same
 *  order as `Iterable.groupBy` produced, for every input except the number cases below, where Scala's `==` joins numbers that are not the same number or is not transitive
 *  (design D3a; chosen values only, no ordinary data holds them):
 *   - a pair equal only through floating-point rounding (a whole number against a decimal of magnitude 2^24 or more for `Float`, 2^53 or more for `Double`) is
 *     two groups when its `##` holds 9 or more keys, where `groupBy` made one; other keys equal to one of the pair may then group differently too;
 *   - `get` (join and lookup) matches only keys with the same `##`, where an `immutable.HashMap` also compared across hash codes that landed in one slot.
 *   - `count_distinct` over an equal pair with different hash codes (`BigDecimal("4E19")` with `4.0E19`) counts two values, where the `toSet` it replaces compared
 *     with `==` alone and counted one (grouping already kept such a pair apart);
 *   - `count_distinct` over numbers of different types where `==` is not transitive (`Long` 2^60, `Double` 2^60, `BigDecimal(2^60)`) counts them as one, as
 *     `groupBy` does; the immutable `toSet` it replaces could count them as three.
 *
 *  Not thread safe: build and read it on one thread. */
private[steps] final class ValueGroups[T](keepRows: Boolean, newRows: () => mutable.Builder[T, Seq[T]] = null) {
  import ValueGroups._

  /** For each `##`, the one [[Group]] that has it (nearly always) or, once a second key shares it, a [[Bucket]] of them. */
  private val slots = new JHashMap[Integer, AnyRef]
  private var made  = 0
  private var adds  = 0

  private def newGroup(key: Any): Group[T] = {
    val group = new Group[T](key, keepRows, made, newRows)
    made += 1
    group
  }

  /** Adds `item` to the group of `key`, making the group if `key` is new; returns the group (`count == 1` right after it was made). */
  def add(key: Any, item: T): Group[T] = {
    val hashed = Integer.valueOf(key.##)
    val slot   = slots.get(hashed)
    val group: Group[T] =
      if (slot == null) {
        val first = newGroup(key)
        slots.put(hashed, first)
        first
      } else if (slot.isInstanceOf[Group[_]]) {
        val single = slot.asInstanceOf[Group[T]]
        if (key == single.key) single
        else {
          val second = newGroup(key)
          slots.put(hashed, new Bucket[T](single, second))
          second
        }
      } else {
        val bucket = slot.asInstanceOf[Bucket[T]]
        val found  = bucket.find(key)
        if (found != null) found
        else {
          val another = newGroup(key)
          bucket.add(another)
          another
        }
      }
    group.add(item)
    adds += 1
    group
  }

  /** The group of `key`, or null. */
  def get(key: Any): Group[T] = {
    val slot = slots.get(Integer.valueOf(key.##))
    if (slot == null) null
    else if (slot.isInstanceOf[Group[_]]) { val single = slot.asInstanceOf[Group[T]]; if (key == single.key) single else null }
    else slot.asInstanceOf[Bucket[T]].find(key)
  }

  /** The number of groups (different keys). */
  def size: Int = made

  /** The number of items added, over all groups. */
  def total: Int = adds

  /** The groups in the order their keys were first seen. */
  def inFirstSeenOrder: Vector[Group[T]] = {
    val out = new Array[AnyRef](made)
    def place(group: Group[T]): Unit = out(group.seen) = group
    slots.values.forEach {
      case bucket: Bucket[_] => bucket.asInstanceOf[Bucket[T]].groups.foreach(place)
      case single            => place(single.asInstanceOf[Group[T]])
    }
    Vector.tabulate(made)(i => out(i).asInstanceOf[Group[T]])
  }

  /** The groups in the order `rows.groupBy(key)` iterates them, as a `List`: the steps `map` over it where they mapped over the `groupBy` result, whose `map`
   *  made a `List`, and a step downstream sums a List differently from a Vector (negative zeros). Not the library's trie walk reimplemented, but the library itself over one stand-in per hash
   *  code: an object whose `hashCode` is that `##` and whose `equals` is identity, and a second stand-in when that `##` holds two or more keys, so that it
   *  forms a sub-node in the stand-in map exactly as the real keys do. A `HashMap`'s order depends only on the hash codes (and, for one hash code, on the
   *  order of insertion, which is first-seen order here as in the mutable map `groupBy` fills), and there are at most two entries per hash code. */
  def inGroupByOrder: List[Group[T]] = {
    var standIns = HashMap.empty[StandIn, AnyRef]
    slots.forEach { (hash, slot) =>
      standIns = standIns.updated(new StandIn(hash), slot)
      if (slot.isInstanceOf[Bucket[_]]) standIns = standIns.updated(new StandIn(hash), null)
    }
    val out = List.newBuilder[Group[T]]
    standIns.valuesIterator.foreach {
      case null              => ()
      case bucket: Bucket[_] => out ++= bucket.asInstanceOf[Bucket[T]].groups
      case single            => out += single.asInstanceOf[Group[T]]
    }
    out.result()
  }
}

private[steps] object ValueGroups {

  /** Groups `items` by `keyOf`. With `keepRows` false a group keeps only its first and last item and its count. A group's rows are of the same kind of
   *  `Seq` as `items` (a `Vector` for a `Vector`, a `List` for a `List`), as `groupBy` made them: a step downstream may fold or reduce differently on each
   *  (a sum of negative zeros is -0.0 reduced over a Vector and +0.0 folded over a List). */
  def apply[T](items: Seq[T], keepRows: Boolean = true)(keyOf: T => Any): ValueGroups[T] = {
    val groups = new ValueGroups[T](keepRows, () => items.iterableFactory.newBuilder[T])
    items.foreach(item => groups.add(keyOf(item), item))
    groups
  }

  /** The different non-null values `valueOf` gives over `items`, each with its count (`total` is the number of non-null values). */
  def counted[R](items: Iterable[R])(valueOf: R => Any): ValueGroups[Unit] = {
    val groups = new ValueGroups[Unit](keepRows = false)
    items.foreach { item =>
      val value = valueOf(item)
      if (value != null) groups.add(value, ())
    }
    groups
  }

  /** One group: its key (the first instance seen), its first and last item, its count, and its items in input order when kept. */
  final class Group[T](val key: Any, keepRows: Boolean, private[steps] val seen: Int, newRows: () => mutable.Builder[T, Seq[T]]) {
    private var n                                = 0
    private var firstItem: T                     = _
    private var lastItem: T                      = _
    // made at the second item: most groups of a table of distinct values have one row
    private var builder: mutable.Builder[T, Seq[T]] = null
    private var kept: Seq[T]                     = null

    private def rowsBuilder(): mutable.Builder[T, Seq[T]] = if (newRows == null) Vector.newBuilder[T] else newRows()

    private[steps] def add(item: T): Unit = {
      if (n == 0) firstItem = item
      else if (keepRows) {
        if (builder == null) { builder = rowsBuilder(); builder += firstItem }
        builder += item
      }
      lastItem = item
      n += 1
    }

    def count: Int = n
    def first: T   = firstItem
    def last: T    = lastItem

    /** The items in input order (only when the groups keep rows). */
    def rows: Seq[T] = {
      if (!keepRows) throw new IllegalStateException("this ValueGroups does not keep rows")
      if (kept == null) kept = if (builder == null) { val one = rowsBuilder(); one += firstItem; one.result() } else builder.result()
      kept
    }
  }

  /** The stand-in key of the order reproduction: `hashCode` is the `##` it stands for, `equals` is identity. */
  private final class StandIn(hash: Int) {
    override def hashCode: Int = hash
  }

  /** The keys that share one `##`, in first-seen order, and, once there are more than [[Bucket.Crowded]], an index of them on [[ValueCanon]]. */
  private final class Bucket[T](first: Group[T], second: Group[T]) {
    val groups: ArrayBuffer[Group[T]]                         = ArrayBuffer(first, second)
    private var index: JTreeMap[Canon, ArrayBuffer[Group[T]]] = null

    // what `find` learned about the key it just missed, so that `add` of that key's new group neither computes its canon nor searches the index again
    private var missedKey: Any                    = null
    private var missedCanon: Canon                = null
    private var missedList: ArrayBuffer[Group[T]] = null

    def find(key: Any): Group[T] =
      if (index == null) scan(groups, key)
      else {
        val canon      = ValueCanon.of(key)
        val candidates = index.get(canon)
        val found      = if (candidates == null) null else scan(candidates, key)
        if (found == null) { missedKey = key; missedCanon = canon; missedList = candidates }
        found
      }

    def add(group: Group[T]): Unit = {
      groups += group
      if (index != null) indexGroup(group)
      else if (groups.size > Bucket.Crowded) {
        index = new JTreeMap[Canon, ArrayBuffer[Group[T]]](ValueCanon.comparator)
        groups.foreach(indexGroup)
      }
    }

    private def indexGroup(group: Group[T]): Unit =
      if (missedCanon != null && (group.key.asInstanceOf[AnyRef] eq missedKey.asInstanceOf[AnyRef])) {
        if (missedList == null) index.put(missedCanon, ArrayBuffer(group)) else missedList += group
        missedKey = null; missedCanon = null; missedList = null
      } else {
        val canon = ValueCanon.of(group.key)
        val list  = index.get(canon)
        if (list == null) index.put(canon, ArrayBuffer(group)) else list += group
      }

    private def scan(candidates: ArrayBuffer[Group[T]], key: Any): Group[T] = {
      var i     = 0
      var found = null.asInstanceOf[Group[T]]
      while (found == null && i < candidates.size) {
        if (key == candidates(i).key) found = candidates(i)
        i += 1
      }
      found
    }
  }

  private object Bucket {

    /** A bucket searches linearly while it holds at most this many keys: the same limit as `SourceReadLimits.MaxSameHashNames`. */
    val Crowded: Int = 8
  }
}
