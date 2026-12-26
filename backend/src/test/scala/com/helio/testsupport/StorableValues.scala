package com.helio.testsupport

/** HEL-2270: the shared vocabulary of the storable-value specs. */
object StorableValues {

  /** The one character spray reads as end of input, built from its code so no source file holds it raw. */
  val RawChar: String = 0xffff.toChar.toString

  /** The two ways a client can send it: raw, as a browser does, and as a JSON escape. */
  val forms: Seq[(String, String)] = Seq("raw" -> RawChar, "escaped" -> "\\uffff")

  val CharacterTail: String   = "a character that cannot be stored (U+0000, U+FFFF or an unpaired surrogate)"
  val CharacterReason: String = s"contains $CharacterTail"
  val NumberReason: String    = "is a number that cannot be stored (too large, or over 400 characters when written out in full)"
}
