package com.helio.domain.engine

/** HEL-2215: the ticket's wide reply texts, shared by the env-gated heap harnesses ([[SchemaReplyConcurrentHeapSpec]], [[SchemaRunPathHeapSpec]]). */
object SchemaHeapReplies {

  private val Digits = "0123456789abcdefghijklmnopqrstuvwxyz"

  private def name4(i: Int): String = {
    val sb = new StringBuilder(4)
    var n  = i
    var k  = 0
    while (k < 4) { sb.append(Digits.charAt(n % 36)); n /= 36; k += 1 }
    sb.toString
  }

  /** One object of `fields` four-character children. `prefixLen = 0` puts them at the top (flat); otherwise they sit under ONE parent
   *  whose name is `prefixLen` Cyrillic characters (HEL-2205's reviewer shape: `cyr prefix=59 fields=100000`, `prefix=80 fields=197000`). */
  def replyText(prefixLen: Int, fields: Int): String = {
    val sb = new StringBuilder(fields * 10 + prefixLen * 2 + 8)
    sb.append('{')
    if (prefixLen > 0) sb.append('"').append("Ж" * prefixLen).append("\":{")
    var i = 0
    while (i < fields) { if (i > 0) sb.append(','); sb.append('"').append(name4(i)).append("\":1"); i += 1 }
    if (prefixLen > 0) sb.append('}')
    sb.append('}').toString
  }

  /** HEL-2215 D9 round 2: an array of `rows` objects of `keys` keys each, no key shared by two rows (`rows x keys` distinct columns). */
  def disjointText(rows: Int, keys: Int): String = {
    val sb = new StringBuilder(rows * keys * 10 + 16).append('[')
    var r  = 0
    while (r < rows) {
      if (r > 0) sb.append(',')
      sb.append('{')
      var k = 0
      while (k < keys) { if (k > 0) sb.append(','); sb.append('"').append(java.lang.Integer.toString(r * keys + k, 36)).append("\":1"); k += 1 }
      sb.append('}'); r += 1
    }
    sb.append(']').toString
  }

  /** HEL-2215 D9 round 3 (S2): an array of `rows` objects that are `levels` deep, every level holding `fan` scalar keys no other row shares plus the key `n` (shared by every
   *  row) that holds the next level. `JsonFlattener.detectColumns` keeps the entries of every level it is inside of while it recurses (the shared `n` is why it recurses), so
   *  the distinct keys of ALL levels are live at once: `rows x fan x levels`, against `rows x fan` at the widest single depth. */
  def nestedWideText(rows: Int, fan: Int, levels: Int): String = {
    val sb = new StringBuilder(rows * fan * levels * 11 + 16).append('[')
    var r  = 0
    while (r < rows) {
      if (r > 0) sb.append(',')
      var lvl = 0
      while (lvl < levels) {
        sb.append('{')
        var k = 0
        while (k < fan) { if (k > 0) sb.append(','); sb.append('"').append(java.lang.Integer.toString(r * fan + k, 36)).append(('a' + lvl).toChar).append("\":1"); k += 1 }
        if (lvl < levels - 1) sb.append(",\"n\":")
        lvl += 1
      }
      sb.append("}" * levels)
      r += 1
    }
    sb.append(']').toString
  }

  /** workers, rows, fan, levels of the nested-wide scenarios (S2). */
  val nestedWideCases: Map[String, (Int, Int, Int, Int)] = Map(
    "nw2500x30x8w16"  -> ((16, 2500, 30, 8)),
    "nw3000x24x10w16" -> ((16, 3000, 24, 10))
  )

  /** workers, rows, keys per row of the disjoint-rows scenarios. */
  val disjointCases: Map[String, (Int, Int, Int)] = Map(
    "dj25000x28w16" -> ((16, 25000, 28)),
    "dj26000x28w16" -> ((16, 26000, 28)),
    "dj27000x28w16" -> ((16, 27000, 28))
  )

  /** workers, prefixLen, fields per scenario name (the ticket's concurrency). */
  val cases: Map[String, (Int, Int, Int)] = Map(
    "flat3"        -> ((3, 0, 930000)),
    "flat4"        -> ((4, 0, 930000)),
    "nested100k16" -> ((16, 59, 100000)),
    "nested197k4"  -> ((4, 80, 197000))
  )
}
