package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import org.apache.pekko.util.ByteString
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.util.{HashMap => JHashMap}
import scala.util.Random

/** HEL-2215 D9 round 3 (two security findings on `JsonValueScan.scanWide`, relayed by the driver):
 *  - S1: the distinct-key counter hashed keys with an unkeyed function (FNV-1a), so keys CHOSEN to collide made the distinct count, and with it the estimate, too low.
 *    The keys below are built offline in this spec to share one FNV-1a hash (a chain of 4-letter blocks, each block pair found by a birthday search from the running
 *    state: 16 pairs of 6-character blocks, 2^16 keys of 96 characters, all one hash code). Under the unkeyed function the scan reported ONE distinct key; a keyed hash cannot be predicted.
 *  - S2: the width priced only the widest single depth, while `JsonFlattener.detectColumns` keeps the entries of every level it is inside of while it recurses,
 *    so a shape that is wide at every level holds the SUM of its levels' distinct keys at once. */
class JsonValueScanAdversarialSpec extends AnyWordSpec with Matchers {

  private val Unbounded = Long.MaxValue / 4

  private def fnv(start: Int, s: String): Int = { var h = start; s.foreach(c => h = (h ^ c) * 16777619); h }

  /** The printable ASCII a JSON key may hold without an escape (no quote, no backslash). */
  private val Alphabet = (' ' to '~').filterNot(c => c == '"' || c == '\\').toVector

  /** All 2^`pairs` keys of a chain of `pairs` 6-character blocks, where each block position offers two strings that leave FNV-1a in the same state
   *  (a birthday search over seeded random blocks from the running state; 4 letters over a-z have no collision at all, FNV's multiply spreads too little). */
  private def collidingKeys(pairs: Int): Vector[String] = {
    var state = 0x811c9dc5
    var keys  = Vector("")
    val rnd   = new Random(2215)
    (0 until pairs).foreach { _ =>
      val seen                    = new JHashMap[Int, String]
      var found: (String, String) = null
      var tries                   = 0
      while (found == null && tries < 4000000) {
        val block = String.valueOf(Array.fill(6)(Alphabet(rnd.nextInt(Alphabet.size))))
        val prev  = seen.put(fnv(state, block), block)
        if (prev != null && prev != block) found = (prev, block)
        tries += 1
      }
      require(found != null, "no FNV-1a collision found")
      state = fnv(state, found._1)
      keys = keys.flatMap(k => Vector(k + found._1, k + found._2))
    }
    keys
  }

  private def rowsOf(keys: Seq[String]): ByteString = ByteString.fromString(keys.map(k => "{\"" + k + "\":1}").mkString("[", ",", "]"))

  private lazy val crafted: Vector[String] = collidingKeys(16)

  "the crafted keys" should {
    "really share one FNV-1a hash (the offline search worked) and be 65,536 different strings" in {
      crafted.distinct.size shouldBe 65536
      crafted.map(fnv(0x811c9dc5, _)).distinct.size shouldBe 1
    }
  }

  "S1, keys chosen to collide under the unkeyed hash" should {
    "still be counted as the distinct keys they are: the width is not 1" in {
      val c = JsonValueScan.scanWide(rowsOf(crafted), Unbounded)
      c.widestObject shouldBe 1L
      withClue(s"width ${c.width} for ${crafted.size} distinct keys that share one hash: ")(c.width should be >= (crafted.size * 95L / 100L))
    }

    "be counted right under any SipHash key, so no fixed collision set exists for a keyed hash" in {
      val body = rowsOf(crafted)
      Seq((1L, 2L), (0L, 0L), (-1L, 0x123456789abcdefL), (0x5555aaaaL, -7L)).foreach { case (k0, k1) =>
        val c = JsonValueScan.scanWide(body, Unbounded, k0, k1)
        withClue(s"key ($k0, $k1): width ${c.width}: ")(c.width should (be >= (crafted.size * 95L / 100L) and be <= (crafted.size * 105L / 100L)))
      }
    }

    "price the crafted body like a same-size body of ordinary distinct keys" in {
      def estimate(body: ByteString): Double = {
        val c = JsonValueScan.scanWide(body, Unbounded)
        SourceReadLimits.estimateParseBytes(c.values, c.keys, body.length.toLong, c.width) / 1048576.0
      }
      val ordinary = (0 until crafted.size).map(i => String.format("%096d", Int.box(i)))
      withClue("crafted vs ordinary same-length keys: ")(estimate(rowsOf(crafted)) should be >= estimate(rowsOf(ordinary)) * 0.95)
    }
  }

  "S2, a shape that is wide at every level" should {
    def nested(rows: Int, fan: Int, levels: Int): ByteString = {
      val sb = new StringBuilder().append('[')
      (0 until rows).foreach { r =>
        if (r > 0) sb.append(',')
        (0 until levels).foreach { lvl =>
          sb.append('{')
          (0 until fan).foreach { k => if (k > 0) sb.append(','); sb.append('"').append(java.lang.Integer.toString(r * fan + k, 36)).append(('a' + lvl).toChar).append("\":1") }
          if (lvl < levels - 1) sb.append(",\"n\":")
        }
        sb.append("}" * levels)
      }
      ByteString.fromString(sb.append(']').toString)
    }

    "be priced at the keys of ALL its levels, which the column count holds at once, not the widest depth's" in {
      val c = JsonValueScan.scanWide(nested(2000, 5, 6), Unbounded) // 6 levels x 10,000 distinct keys, plus the shared `n`
      withClue(s"width ${c.width}: ")(c.width should be >= 59000L) // 60,000 (the widest single depth alone is 10,000)
    }

    "leave a shape that repeats its keys across rows priced at the keys it really has" in {
      val rows = ByteString.fromString((0 until 5000).map(i => s"""{"id":$i,"a":{"x":1,"y":2},"b":{"z":3}}""").mkString("[", ",", "]"))
      JsonValueScan.scanWide(rows, Unbounded).width should be <= 8L
    }
  }
}
