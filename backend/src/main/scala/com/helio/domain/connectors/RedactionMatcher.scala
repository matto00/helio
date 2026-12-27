package com.helio.domain.connectors

import java.lang.{StringBuilder => JStringBuilder}
import java.util.Arrays

/** HEL-595: finds protected values in a text a server wrote, however it escaped them: the text is decoded, then searched literally.
 *
 *  A [[View]] is the text's UTF-8 bytes, each with the source characters it came from. The first view is the text itself; three decoders
 *  (JSON unescape; percent-decode with `+` as a space, and with `+` kept) make further ones, to a depth of two, so at most 1 + 3 + 9. Each
 *  value is searched in each view with Knuth-Morris-Pratt, so the work is linear in the text and in the value, with no backtracking. */
private[connectors] object RedactionMatcher {

  /** Characters `start` until `end` of the text. */
  final case class Span(start: Int, end: Int)

  private final class View(val bytes: Array[Byte], val from: Array[Int], val to: Array[Int], val length: Int) {
    def sameBytes(other: View): Boolean = length == other.length && Arrays.equals(bytes, 0, length, other.bytes, 0, length)
  }

  /** Collects a view; a decoder never yields more bytes than it read. */
  private final class Output(capacity: Int) {
    private val bytes  = new Array[Byte](capacity)
    private val from   = new Array[Int](capacity)
    private val to     = new Array[Int](capacity)
    private var length = 0

    def add(byte: Int, start: Int, end: Int): Unit = {
      bytes(length) = byte.toByte
      from(length) = start
      to(length) = end
      length += 1
    }

    def view: View = new View(bytes, from, to, length)
  }

  private val Depth = 2

  /** The fewest bytes of a value, at the very end of a view, that are taken for a value cut off by the body-prefix limit. */
  private val MinCut = 8

  /** The UTF-8 bytes of a code point (a lone surrogate included, so that both sides of a comparison encode it alike). */
  private def utf8(codePoint: Int, emit: Int => Unit): Unit =
    if (codePoint < 0x80) emit(codePoint)
    else if (codePoint < 0x800) { emit(0xc0 | codePoint >> 6); emit(0x80 | codePoint & 0x3f) }
    else if (codePoint < 0x10000) { emit(0xe0 | codePoint >> 12); emit(0x80 | codePoint >> 6 & 0x3f); emit(0x80 | codePoint & 0x3f) }
    else {
      emit(0xf0 | codePoint >> 18); emit(0x80 | codePoint >> 12 & 0x3f); emit(0x80 | codePoint >> 6 & 0x3f); emit(0x80 | codePoint & 0x3f)
    }

  /** What a UTF-8 decode leaves of a character whose bytes a cut-off body lost. */
  private val Replacement = '\uFFFD'

  /** The text as the first view. Replacement characters at its very end yield no byte, as a cut-off escape does, so no view has them. */
  private def viewOf(text: String): View = {
    var end = text.length
    while (end > 0 && text.charAt(end - 1) == Replacement) end -= 1
    val out = new Output(end * 3)
    var i   = 0
    while (i < end) {
      val codePoint = text.codePointAt(i)
      val next      = i + Character.charCount(codePoint)
      utf8(codePoint, out.add(_, i, next))
      i = next
    }
    out.view
  }

  private def bytesOf(value: String): Array[Byte] = {
    val view = viewOf(value)
    Arrays.copyOf(view.bytes, view.length)
  }

  private def copy(view: View, i: Int, out: Output): Unit = out.add(view.bytes(i), view.from(i), view.to(i))

  private def hex(view: View, i: Int): Int = Character.digit((view.bytes(i) & 0xff).toChar, 16)

  private def allHex(view: View, from: Int): Boolean = (from until view.length).forall(hex(view, _) >= 0)

  private val Cut     = -2
  private val Invalid = -1

  /** The UTF-16 unit of the `\\uXXXX` at `i`: [[Cut]] when the view ends inside it, [[Invalid]] when it is none. */
  private def unit(view: View, i: Int): Int = {
    val left = view.length - i
    if (left < 2) { if (left == 1 && view.bytes(i) == '\\') Cut else Invalid }
    else if (view.bytes(i) != '\\' || view.bytes(i + 1) != 'u') Invalid
    else if (left < 6) { if (allHex(view, i + 2)) Cut else Invalid }
    else (2 until 6).foldLeft(0)((value, n) => if (value < 0 || hex(view, i + n) < 0) Invalid else value * 16 + hex(view, i + n))
  }

  /** `\\uXXXX` (surrogate pairs joined), the letter escapes, and a backslash before anything else standing for that character. An invalid
   *  escape stays as it is; one cut off at the very end yields nothing. */
  private def unescapeJson(view: View): View = {
    val out  = new Output(view.length)
    var i    = 0
    var done = false
    while (i < view.length && !done) {
      if (view.bytes(i) != '\\') { copy(view, i, out); i += 1 }
      else if (i + 1 == view.length) done = true
      else if (view.bytes(i + 1) != 'u') {
        val escaped = view.bytes(i + 1) match {
          case 'b'   => '\b'.toInt
          case 'f'   => '\f'.toInt
          case 'n'   => '\n'.toInt
          case 'r'   => '\r'.toInt
          case 't'   => '\t'.toInt
          case other => other.toInt
        }
        out.add(escaped, view.from(i), view.to(i + 1))
        i += 2
      } else {
        val first = unit(view, i)
        if (first == Cut) done = true
        else if (first == Invalid) { copy(view, i, out); i += 1 }
        else {
          var codePoint = first
          var next      = i + 6
          if (Character.isHighSurrogate(first.toChar)) {
            val second = if (next < view.length) unit(view, next) else Cut
            if (second == Cut) done = true
            else if (second >= 0 && Character.isLowSurrogate(second.toChar)) {
              codePoint = Character.toCodePoint(first.toChar, second.toChar)
              next += 6
            }
          }
          if (!done) utf8(codePoint, out.add(_, view.from(i), view.to(next - 1)))
          i = next
        }
      }
    }
    out.view
  }

  /** `%XX` to its byte, and `+` to a space when asked. An invalid escape stays as it is; one cut off at the very end yields nothing. */
  private def percentDecode(view: View, plusIsSpace: Boolean): View = {
    val out  = new Output(view.length)
    var i    = 0
    var done = false
    while (i < view.length && !done) {
      val byte = view.bytes(i)
      if (byte == '%' && i + 2 < view.length && hex(view, i + 1) >= 0 && hex(view, i + 2) >= 0) {
        out.add(hex(view, i + 1) * 16 + hex(view, i + 2), view.from(i), view.to(i + 2))
        i += 3
      } else if (byte == '%' && i + 2 >= view.length && allHex(view, i + 1)) done = true
      else {
        if (plusIsSpace && byte == '+') out.add(' ', view.from(i), view.to(i)) else copy(view, i, out)
        i += 1
      }
    }
    out.view
  }

  private val Decoders: Vector[View => View] = Vector(unescapeJson _, percentDecode(_, plusIsSpace = true), percentDecode(_, plusIsSpace = false))

  /** The view itself and what [[Depth]] layers of decoding make of it; a decoding that changes nothing is skipped with all that follows it. */
  private def views(first: View): Vector[View] =
    Iterator
      .iterate(Vector(first))(level => level.flatMap(view => Decoders.map(_(view)).filterNot(_.sameBytes(view))))
      .take(Depth + 1)
      .flatten
      .toVector

  /** A value's bytes with the Knuth-Morris-Pratt failure table. */
  private final class Needle(value: String) {
    val bytes: Array[Byte] = bytesOf(value)
    private val fail       = new Array[Int](bytes.length)
    locally {
      var k = 0
      var i = 1
      while (i < bytes.length) {
        k = step(k, bytes(i))
        fail(i) = k
        i += 1
      }
    }

    /** The length of the value's prefix that the input now ends with, after `byte`, given the length before it. */
    private def step(matched: Int, byte: Byte): Int = {
      var k = matched
      while (k > 0 && byte != bytes(k)) k = fail(k - 1)
      if (byte == bytes(k)) k + 1 else 0
    }

    /** Every occurrence in `view`, overlapping ones included; with `cutAtEnd`, also a prefix of [[MinCut]] bytes or more that the view
     *  ends with, as a span to the end of the text. */
    def search(view: View, textLength: Int, cutAtEnd: Boolean, found: Span => Unit): Unit = {
      var matched = 0
      var i       = 0
      while (i < view.length) {
        matched = step(matched, view.bytes(i))
        if (matched == bytes.length) {
          found(Span(view.from(i - matched + 1), view.to(i)))
          matched = fail(matched - 1)
        }
        i += 1
      }
      if (cutAtEnd && matched >= MinCut) found(Span(view.from(view.length - matched), textLength))
    }
  }

  private def search(text: String, inViews: => Vector[View], values: Vector[String], cutAtEnd: Boolean): Vector[Span] = {
    val wanted = values.filter(_.nonEmpty).distinct
    if (wanted.isEmpty || text.isEmpty) Vector.empty
    else {
      val all     = inViews
      // A value of replacement characters only has no bytes (see `viewOf`), so there is nothing to search for.
      val needles = wanted.map(new Needle(_)).filter(_.bytes.nonEmpty)
      val spans   = Vector.newBuilder[Span]
      for (needle <- needles; view <- all) needle.search(view, text.length, cutAtEnd, spans += _)
      spans.result()
    }
  }

  /** Where any of `values` stands in `text`, escaped or not, whole or cut off at the end. */
  def spans(text: String, values: Vector[String]): Vector[Span] = search(text, views(viewOf(text)), values, cutAtEnd = true)

  /** Where any of `values` stands in `text` literally. */
  def literalSpans(text: String, values: Vector[String]): Vector[Span] = search(text, Vector(viewOf(text)), values, cutAtEnd = false)

  /** `text` with each run of overlapping spans replaced by one `replacement`; the same string when there is no span. */
  def replace(text: String, spans: Vector[Span], replacement: String): String =
    if (spans.isEmpty) text
    else {
      val out     = new JStringBuilder
      var kept    = 0
      var current: Option[Span] = None
      def emit(span: Span): Unit = {
        out.append(text, kept, span.start).append(replacement)
        kept = span.end
      }
      spans.sortBy(s => (s.start, s.end)).foreach { next =>
        current = current match {
          case Some(open) if next.start < open.end => Some(Span(open.start, math.max(open.end, next.end)))
          case open                                => open.foreach(emit); Some(next)
        }
      }
      current.foreach(emit)
      out.append(text.substring(kept)).toString
    }

  def replaceAll(text: String, values: Vector[String], replacement: String): String = replace(text, spans(text, values), replacement)
}
