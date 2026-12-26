package com.helio.services.sources

import org.apache.pekko.util.ByteString

/** HEL-604: what a delivery's numbers hold beyond the parsed tree `SourceReadLimits.estimateParseBytes` prices.
 *
 *  `BigDecimal` keeps the string it is first printed as, and a delivery prints every number while its tree is still held (the text to
 *  store, and the cells of arrays). Per number that is a `String` (24 bytes), its array (a 16-byte header, up to 7 of padding), one byte a
 *  character and up to 14 more for the canonical form (`StoredParserSettings`): under 64 bytes plus one per character sent. A number
 *  longer than a `long` also holds its digits as a `BigInteger`, which the second byte per character covers. Charged per number, so a body
 *  of text pays nothing; measured in the change's `measurements.md`. */
private[sources] object WebhookNumberHold {

  private val BytesPerNumber    = 64L
  private val BytesPerCharacter = 2L

  /** Counted from the body's bytes without allocating: every run of number characters that starts outside a string. */
  def of(body: ByteString): Long = {
    var i        = 0
    var inString = false
    var hold     = 0L
    while (i < body.length) {
      val c = body(i).toChar
      if (inString) {
        if (c == '\\') i += 1
        else if (c == '"') inString = false
      } else if (c == '"') inString = true
      else if (c == '-' || (c >= '0' && c <= '9')) {
        val start = i
        while (i + 1 < body.length && partOfNumber(body(i + 1).toChar)) i += 1
        hold += BytesPerNumber + BytesPerCharacter * (i - start + 1)
      }
      i += 1
    }
    hold
  }

  private def partOfNumber(c: Char): Boolean = (c >= '0' && c <= '9') || c == '.' || c == 'e' || c == 'E' || c == '+' || c == '-'
}
