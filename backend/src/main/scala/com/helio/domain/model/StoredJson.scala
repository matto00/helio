package com.helio.domain.model

import spray.json._

/** How JSON text read back from a store is parsed. Every parse of stored JSON goes through here (guarded under
 *  `infrastructure/persistence` by `StoredJsonParseGuardSpec`), so a value that reads back in one place can be copied to another
 *  without becoming unreadable there. */
object StoredJson {

  /** `jsonb` writes a number out in full (`1e150` is 151 characters), past spray's default of 100 (HEL-630). 400 covers every
   *  `Double` (the longest, near the smallest, is under 350). */
  val MaxNumberChars: Int = 400

  private val ParserSettings: JsonParserSettings = JsonParserSettings.default.withMaxNumberCharacters(MaxNumberChars)

  /** HEL-2270: spray takes a raw U+FFFF as end of input, and `jsonb` writes the character raw. It can only be inside a string
   *  there, so writing it as its escape is exact. Nothing is copied unless the character is present. */
  def readable(text: String): String =
    if (text.indexOf(0xffff) < 0) text else text.replace(0xffff.toChar.toString, "\\uffff")

  def parse(text: String): JsValue = JsonParser(ParserInput(readable(text)), ParserSettings)

  /** A stored `data_sources.dataset_schema`. */
  def parseDeclaration(text: String): Vector[DatasetFieldDeclaration] = {
    import DefaultJsonProtocol._
    parse(text).convertTo[Vector[DatasetFieldDeclaration]]
  }
}
