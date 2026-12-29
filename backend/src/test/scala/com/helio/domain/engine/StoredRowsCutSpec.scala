package com.helio.domain.engine

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-609 D6: rows are cut out of the stored text without parsing it. */
class StoredRowsCutSpec extends AnyWordSpec with Matchers {

  private val rows = Vector(
    """{"a":[1,[2,{"b":"]},["}]],"c":{}}""",
    """{"q":"\"}],{","s":"\\","t":"\\\""}""",
    """{"w":"日本語 — ünï ,[{"}""",
    "{}",
    """{"n":-1.5E+7,"z":null,"y":[]}"""
  ).map(_.parseJson.compactPrint)

  private val text = rows.mkString("[", ",", "]")

  "the cutter" should {
    "keep the chosen rows byte for byte, for every choice" in {
      for (mask <- 0 until (1 << rows.size)) {
        val kept = rows.zipWithIndex.collect { case (r, i) if (mask & (1 << i)) != 0 => r }
        StoredRowsCut(text, i => (mask & (1 << i)) != 0) shouldBe kept.mkString("[", ",", "]")
      }
    }

    "price the new text with the old repeated-name share, never below its own price, and keep no price as none" in {
      val cut      = StoredRowsCut(text, _ % 2 == 0)
      val repeated = 4000L
      val price    = StoredRowsCut.price(text, Some(StoredRowsPrice.heapBytes(text, repeated)), cut).get
      price shouldBe StoredRowsPrice.textClaim(cut) + 2 * repeated
      price should be >= StoredRowsPrice.heapBytes(cut, 0L)
      StoredRowsCut.price(text, None, cut) shouldBe None
    }

    "cut the key hashes with the rows" in {
      val all = Array.tabulate[Byte](3 * RowKeyHash.Bytes)(i => (i / RowKeyHash.Bytes).toByte)
      StoredRowsCut.keys(all, 3, _ != 1) shouldBe (all.take(16) ++ all.drop(32))
    }
  }
}
