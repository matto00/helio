package com.helio.domain.connectors

import com.helio.domain.engine.{SchemaHeapReplies, SourceReadLimits}
import org.apache.pekko.util.ByteString
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-2215 ruling b1c80b: the parse estimate covers what a reply holds while its parse reservation is taken, the parsed tree AND the column count
 *  (`JsonFlattener.detectColumns`) that runs over it, at 1.10x or more. The rows are the measurements of `SchemaParseCountMeasure`
 *  (`red-evidence/b1c80b-measure-*.txt`): the live set in MiB, `max(parse peak, count peak)`, a floor (a sampler can only under-state a transient). */
class ParseEstimateFitSpec extends AnyWordSpec with Matchers {

  private final case class Row(name: String, values: Long, keys: Long, bytes: Long, widest: Long, liveMib: Double)

  private val rows = Vector(
    Row("nested100k", 100002L, 100001L, 900124L, 100000L, 34.5),
    Row("nested197k", 197002L, 197001L, 1773166L, 197000L, 36.1),
    Row("flat100k", 100001L, 100000L, 900001L, 100000L, 17.0),
    Row("flat700k", 700001L, 700000L, 6300001L, 700000L, 237.4),
    Row("flat930k", 930001L, 930000L, 8370001L, 930000L, 302.4),
    Row("X1 one object, 708,310 short keys", 708311L, 708310L, 8388611L, 708310L, 243.6),
    Row("sleeper", 691030L, 678474L, 14665388L, 12229L, 124.5),
    Row("S5a", 2097153L, 1048576L, 8388609L, 1L, 216.7),
    Row("S5b", 4194305L, 0L, 8388609L, 0L, 326.6),
    Row("S5d", 1613196L, 1290556L, 8388615L, 4L, 228.6),
    Row("S5e", 1488312L, 1353010L, 8388663L, 10L, 231.2),
    Row("S5g", 4194305L, 0L, 8388609L, 0L, 285.6),
    Row("S1", 135514L, 116154L, 8388901L, 15L, 43.1),
    Row("S2", 245421L, 220878L, 8388855L, 9L, 58.3),
    Row("R1", 176173L, 151005L, 8389073L, 15L, 47.6),
    Row("R2", 630491L, 540420L, 8388637L, 7L, 95.5),
    Row("R3", 686833L, 670080L, 8388951L, 40L, 95.3),
    Row("R4", 1006634L, 1L, 8388612L, 1L, 90.6),
    // HEL-2215 D9 round 2: an array of rows whose keys are all different (`red-evidence/d9r2-measure-a-before-fix.txt`); the widest ONE object has 9-30 keys,
    // the column count holds every distinct key (`distinct` = rows x keys, which is what the scan reports as the widest level once D9 round 2 is in).
    Row("dj25000x28 disjoint rows, 700,000 columns", 725001L, 700000L, 6302013L, 700000L, 186.2),
    Row("dj26000x28 disjoint rows, 728,000 columns (under the cap)", 754001L, 728000L, 6556013L, 728000L, 213.6),
    Row("dj27000x28 disjoint rows, 756,000 columns (over the cap)", 783001L, 756000L, 6810013L, 756000L, 217.7),
    Row("dj25000x30 disjoint rows, 750,000 columns (the cap)", 775001L, 750000L, 6752013L, 750000L, 205.2),
    Row("dj100000x9 disjoint rows, 900,000 columns", 1000001L, 900000L, 8252013L, 900000L, 308.6),
    // HEL-2215 D9 round 3 (S2): wide at EVERY level, the entries of all levels live at once; the larger of two readings each (`red-evidence/d9r3-nw-measure-before.txt`, `-after.txt`).
    Row("nw2500x30x8, 8 levels of 75,000 distinct keys", 620001L, 617500L, 5726097L, 600000L, 181.3),
    Row("nw3000x24x10, 10 levels of 72,000 distinct keys", 750001L, 747000L, 6888121L, 720000L, 197.5)
  )

  /** The shapes as `JsonValueScan.scanWide` reports them: a body whose rows share no key. */
  private def disjointBody(rows: Int, keys: Int): ByteString =
    ByteString.fromString((0 until rows).map(r => (0 until keys).map(k => "\"" + java.lang.Integer.toString(r * keys + k, 36) + "\":1").mkString("{", ",", "}")).mkString("[", ",", "]"))

  private def newMib(r: Row): Double = SourceReadLimits.estimateParseBytes(r.values, r.keys, r.bytes, r.widest) / 1048576.0
  private def oldMib(r: Row): Double = (82L * r.values + 82L * r.keys + r.bytes * 17L / 4L) / 1048576.0

  "estimateParseBytes" should {
    "cover 1.10x the measured parse-plus-count live set of every measured shape" in {
      rows.foreach(r => withClue(s"${r.name}: estimate ${newMib(r)} MiB, live ${r.liveMib} MiB: ")(newMib(r) should be >= r.liveMib * 1.10))
    }

    "refuse as too dense the one wide object that no longer fits (930,000 keys, 8.0 MiB), and admit 700,000 keys on an empty pool" in {
      val flat930k = rows.find(_.name == "flat930k").get
      val flat700k = rows.find(_.name == "flat700k").get
      SourceReadLimits.estimateParseBytes(flat930k.values, flat930k.keys, flat930k.bytes, flat930k.widest) should be > SourceReadLimits.DefaultReadBudgetBytes
      SourceReadLimits.estimateParseBytes(flat700k.values, flat700k.keys, flat700k.bytes, flat700k.widest) should be < SourceReadLimits.DefaultReadBudgetBytes
    }

    "price a disjoint-rows body, as the scan of its bytes reports it, at 1.10x of what it holds (the column count holds every distinct key, not the widest object's)" in {
      def estimateOfBody(body: ByteString): Double = {
        val c = JsonValueScan.scanWide(body, Long.MaxValue / 4)
        SourceReadLimits.estimateParseBytes(c.values, c.keys, body.length.toLong, c.width) / 1048576.0
      }
      Seq((25000, 28, 186.2), (26000, 28, 213.6), (27000, 28, 217.7), (25000, 30, 205.2), (100000, 9, 308.6)).foreach { case (n, k, live) =>
        withClue(s"$n rows x $k distinct keys, live $live MiB: ")(estimateOfBody(disjointBody(n, k)) should be >= live * 1.10)
      }
    }

    "price a body that is wide at every level, as the scan of its bytes reports it, at 1.10x of the live set of all its levels at once (D9 round 3)" in {
      Seq((2500, 30, 8, 181.3), (3000, 24, 10, 197.5)).foreach { case (n, fan, levels, live) =>
        val body = ByteString.fromString(SchemaHeapReplies.nestedWideText(n, fan, levels))
        val c    = JsonValueScan.scanWide(body, Long.MaxValue / 4)
        withClue(s"$n rows x $fan x $levels levels, width ${c.width}, live $live MiB: ")(
          SourceReadLimits.estimateParseBytes(c.values, c.keys, body.length.toLong, c.width) / 1048576.0 should be >= live * 1.10
        )
      }
    }

    "never price a shape below the HEL-1961 formula" in {
      rows.foreach(r => withClue(r.name)(newMib(r) should be >= oldMib(r)))
    }

    "leave a shape whose widest object is small as the HEL-1961 formula prices it, within the width term" in {
      rows.filter(_.widest <= 40L).foreach(r => withClue(r.name)(newMib(r) - oldMib(r) should be <= 0.01))
    }
  }

  "JsonValueScan.scanWide" should {
    def wide(json: String): JsonValueScan.WideCounts = JsonValueScan.scanWide(ByteString.fromString(json), Long.MaxValue / 4)

    "report the keys of the widest single object, not the total" in {
      wide("""{"a":1,"b":2,"c":3}""").widestObject shouldBe 3L
      wide("""[{"a":1},{"a":1,"b":2},{"a":1}]""").widestObject shouldBe 2L
      wide("""{"a":{"b":1,"c":2,"d":3},"e":1}""").widestObject shouldBe 3L
    }

    "count a key of a sibling object after a closed nested one against the parent" in {
      wide("""{"a":{"x":1},"b":1,"c":2,"d":3}""").widestObject shouldBe 4L
    }

    "report none for arrays, scalars and the empty object" in {
      wide("[1,2,3]").widestObject shouldBe 0L
      wide("42").widestObject shouldBe 0L
      wide("{}").widestObject shouldBe 0L
    }

    "ignore braces and colons inside strings" in {
      wide("""{"a{":"}:","b":["{","}"]}""").widestObject shouldBe 2L
    }

    "agree with scan on values and keys" in {
      val body = ByteString.fromString((1 to 50000).map(i => s"""{"id":$i,"s":"v$i"}""").mkString("[", ",", "]"))
      JsonValueScan.scanWide(body, Long.MaxValue / 4).counts shouldBe JsonValueScan.scan(body, Long.MaxValue / 4)
    }

    "report the distinct keys summed over the nesting depths: rows that repeat their keys count each once, rows that share none count them all" in {
      wide("""[{"a":1,"b":2},{"a":3,"b":4},{"a":5,"b":6}]""").distinctKeys shouldBe 2L
      wide("""[{"a":1,"b":2},{"c":3,"d":4},{"e":5,"f":6}]""").distinctKeys shouldBe 6L
      wide("""{"a":{"x":1},"b":{"y":1,"z":2}}""").distinctKeys shouldBe 5L // depth 1 holds a, b; depth 2 holds x, y, z (D9 round 3: the levels are summed)
      wide("""[{"a":1,"b":2},{"c":3,"d":4}]""").width shouldBe 4L
      val rows = disjointBody(2000, 7)
      JsonValueScan.scanWide(rows, Long.MaxValue / 4).distinctKeys should (be >= 13900L and be <= 14100L)
    }

    "stay bounded on a body nested far deeper than its stack, and over-state a width, never under-state it" in {
      val deep = "[" * 100000 + """{"a":1,"b":2}""" + "]" * 100000
      wide(deep).widestObject should be >= 2L
    }
  }
}
