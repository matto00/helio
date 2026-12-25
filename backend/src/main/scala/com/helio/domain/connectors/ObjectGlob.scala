package com.helio.domain.connectors

import java.util.{HashMap => JHashMap}

/** HEL-583 D2: what a prefix or glob source matches. `listPrefix` is the text every matching key starts with (what the store is asked to list);
 *  `matches` is asked of the whole key. */
final class ObjectMatcher(val listPrefix: String, val matches: String => Boolean)

object ObjectMatcher {
  def apply(mode: ObjectMatch, pattern: String): ObjectMatcher = mode match {
    case ObjectMatch.Prefix => new ObjectMatcher(pattern, _.startsWith(pattern))
    case ObjectMatch.Glob   =>
      val glob = ObjectGlob.compile(pattern)
      new ObjectMatcher(ObjectGlob.staticPrefix(pattern), glob.matches)
  }
}

/** The small glob language: `*` is any run of characters without `/`, `?` one character but `/`, `**` any run including `/`, everything else itself
 *  (there is no escape). Matching is by code point, over the whole key.
 *
 *  Bit-parallel (Shift-And): one state per character of the pattern that consumes one (a literal or `?`), and a self-loop per state where a star
 *  stands. One pass over the key, each character costing one operation per 64 states, whatever the key and the pattern hold: no backtracking, no regex. */
final class ObjectGlob private (
    states: Int,
    literals: JHashMap[Int, Array[Long]],
    anyOne: Array[Long],
    loopSegment: Array[Long],
    loopAll: Array[Long]
) {

  private val words = anyOne.length

  def matches(key: String): Boolean = {
    val live = new Array[Long](words)
    live(0) = 1L
    var i = 0
    while (i < key.length) {
      val c     = key.codePointAt(i)
      val slash = c == '/'
      val lit   = literals.get(c)
      var carry = 0L
      var any   = 0L
      var w     = 0
      while (w < words) {
        val current = live(w)
        val consume = (if (lit == null) 0L else lit(w)) | (if (slash) 0L else anyOne(w))
        val moved   = current & consume
        val stays   = current & (if (slash) loopAll(w) else loopAll(w) | loopSegment(w))
        live(w) = (moved << 1) | carry | stays
        carry = moved >>> 63
        any |= live(w)
        w += 1
      }
      if (any == 0L) return false
      i += Character.charCount(c)
    }
    (live(states >> 6) & (1L << (states & 63))) != 0L
  }
}

object ObjectGlob {

  private def isWildcard(c: Char): Boolean = c == '*' || c == '?'

  /** The text before the first wildcard: what can be listed. */
  def staticPrefix(pattern: String): String = pattern.takeWhile(!isWildcard(_))

  def compile(pattern: String): ObjectGlob = {
    val codePoints = pattern.codePoints().toArray
    // One more bit than there are consuming characters: the accepting state.
    val words       = (codePoints.count(_ != '*') >> 6) + 1
    val literals    = new JHashMap[Int, Array[Long]]
    val anyOne      = new Array[Long](words)
    val loopSegment = new Array[Long](words)
    val loopAll     = new Array[Long](words)
    def set(bits: Array[Long], state: Int): Unit = bits(state >> 6) |= 1L << (state & 63)
    var state = 0
    var i     = 0
    while (i < codePoints.length) {
      val c = codePoints(i)
      if (c == '*') {
        var run = 1
        while (i + run < codePoints.length && codePoints(i + run) == '*') run += 1
        set(if (run > 1) loopAll else loopSegment, state)
        i += run
      } else {
        if (c == '?') set(anyOne, state)
        else {
          var bits = literals.get(c)
          if (bits == null) { bits = new Array[Long](words); literals.put(c, bits) }
          set(bits, state)
        }
        state += 1
        i += 1
      }
    }
    new ObjectGlob(state, literals, anyOne, loopSegment, loopAll)
  }
}
