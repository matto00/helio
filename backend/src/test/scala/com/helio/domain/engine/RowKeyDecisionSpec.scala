package com.helio.domain.engine

import com.helio.domain.model.RowKeep
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.nio.ByteBuffer
import scala.collection.immutable.BitSet

/** HEL-609 D4: the decision over key hashes; `0` stands for a row with no key. */
class RowKeyDecisionSpec extends AnyWordSpec with Matchers {

  private def keys(values: Int*): Array[Byte] = {
    val buffer = ByteBuffer.allocate(values.size * RowKeyHash.Bytes)
    values.foreach(v => buffer.putLong(0L).putLong(v.toLong))
    buffer.array()
  }

  private def stored(seq: Long, skipped: Int, values: Int*) = RowKeyDecision.Stored(seq, values.size, skipped, Some(keys(values: _*)))

  "keep last" should {
    "take every stored row with an incoming key, and keep the last of the delivery's own" in {
      val d = RowKeyDecision(Seq(stored(1, 0, 1, 2, 1), stored(2, 0, 3)), keys(1, 4, 4, 1), RowKeep.Last)
      d.incoming shouldBe BitSet(2, 3)
      d.removed shouldBe Vector(1L -> BitSet(0, 2))
      d.leftOut shouldBe 0
      d.replaced shouldBe 4 // two stored rows and two of the delivery's own
    }
  }

  "keep first" should {
    "leave out what is stored or came earlier, and take nothing" in {
      val d = RowKeyDecision(Seq(stored(1, 0, 1, 2)), keys(1, 4, 4, 2), RowKeep.First)
      d.incoming shouldBe BitSet(1)
      d.removed shouldBe empty
      d.leftOut shouldBe 3
      d.replaced shouldBe 0
    }
  }

  "either choice" should {
    "keep every row with no key and count it, and ignore rows already dropped or without hashes" in {
      for (keep <- Vector(RowKeep.First, RowKeep.Last)) {
        val old = RowKeyDecision.Stored(2, 1, 0, None)
        val d   = RowKeyDecision(Seq(stored(1, 1, 7, 0), old), keys(0, 7, 0), keep)
        d.incoming shouldBe BitSet(0, 1, 2)
        d.removed shouldBe empty
        d.withoutKey shouldBe 2
        d.leftOut + d.replaced shouldBe 0
      }
    }

    "decide 10,000 rows against 10,000" in {
      val store = (0 until 10).map(p => stored(p.toLong, 0, (p * 1000 + 1 to p * 1000 + 1000): _*))
      val d     = RowKeyDecision(store, keys((5001 to 15000): _*), RowKeep.Last)
      d.incoming.size shouldBe 10000
      d.replaced shouldBe 5000
      d.removed.map(_._1) shouldBe Vector(5L, 6L, 7L, 8L, 9L)
      RowKeyDecision(store, keys((5001 to 15000): _*), RowKeep.First).leftOut shouldBe 5000
    }
  }
}
