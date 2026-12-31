package com.helio.domain.engine

import com.helio.domain.model.RowKeep

import java.nio.ByteBuffer
import java.util.{HashMap => JHashMap, HashSet => JHashSet, UUID}
import scala.collection.immutable.BitSet
import scala.collection.mutable

/** HEL-609 D4: which incoming rows stay and which stored rows go, over key hashes alone. One pass over each side: O(stored + incoming). */
object RowKeyDecision {

  /** One stored payload. `skippedRows` leading rows were already dropped by the cap; `keys` is absent for a payload stored without hashes. */
  final case class Stored(seq: Long, rowCount: Int, skippedRows: Int, keys: Option[Array[Byte]])

  /** `incoming`: the indexes of the delivery's rows to store. `removed`: per payload `seq`, the indexes of its rows to take out. `leftOut`:
   *  incoming rows not stored because their key is stored or came earlier (`first`). `replaced`: stored or earlier rows that lost to a newer
   *  one (`last`). `withoutKey`: incoming rows with no key. */
  final case class Decision(incoming: BitSet, removed: Vector[(Long, BitSet)], leftOut: Int, replaced: Int, withoutKey: Int)

  /** `java.util.UUID` as a 16-byte value that is `Comparable`, so a crowded bucket is treed. */
  private def keyAt(keys: Array[Byte], index: Int): Option[UUID] = {
    val buffer = ByteBuffer.wrap(keys, index * RowKeyHash.Bytes, RowKeyHash.Bytes)
    val high   = buffer.getLong
    val low    = buffer.getLong
    Option.when(high != 0L || low != 0L)(new UUID(high, low))
  }

  /** HEL-2320: every incoming row is stored and none is taken out, for a key column that has never had a value. Still a decision: the rows'
   *  hashes are stored with them. */
  def keepAll(incoming: Array[Byte]): Decision = {
    val count = incoming.length / RowKeyHash.Bytes
    val all   = mutable.BitSet.empty
    (0 until count).foreach(all += _)
    Decision(all.toImmutable, Vector.empty, 0, 0, (0 until count).count(keyAt(incoming, _).isEmpty))
  }

  def apply(stored: Seq[Stored], incoming: Array[Byte], keep: RowKeep): Decision = {
    val count = incoming.length / RowKeyHash.Bytes
    // Key -> the incoming row that would hold it: its first for `first`, its last for `last`.
    val wanted     = new JHashMap[UUID, Integer]()
    val kept       = mutable.BitSet.empty
    var withoutKey = 0
    var lost       = 0
    var i          = 0
    while (i < count) {
      keyAt(incoming, i) match {
        case None => kept += i; withoutKey += 1
        case Some(key) =>
          val before = wanted.get(key)
          if (before == null) wanted.put(key, i)
          else {
            lost += 1
            if (keep == RowKeep.Last) wanted.put(key, i)
          }
      }
      i += 1
    }

    var removed   = Vector.empty[(Long, BitSet)]
    var fromStore = 0
    val present   = new JHashSet[UUID]()
    stored.foreach { payload =>
      payload.keys.foreach { keys =>
        val gone = mutable.BitSet.empty
        var row  = payload.skippedRows
        while (row < payload.rowCount) {
          keyAt(keys, row).filter(wanted.containsKey).foreach { key =>
            if (keep == RowKeep.Last) gone += row else present.add(key)
          }
          row += 1
        }
        if (gone.nonEmpty) {
          removed = removed :+ (payload.seq -> gone.toImmutable)
          fromStore += gone.size
        }
      }
    }
    val entries = wanted.entrySet().iterator()
    while (entries.hasNext) {
      val entry = entries.next()
      if (present.contains(entry.getKey)) lost += 1 else kept += entry.getValue.intValue
    }
    val leftOut = if (keep == RowKeep.First) lost else 0
    val replaced = if (keep == RowKeep.Last) lost + fromStore else 0
    Decision(kept.toImmutable, removed, leftOut, replaced, withoutKey)
  }
}
