package com.helio.domain.model

import spray.json.JsonParserSettings

/** How JSON read back from a `jsonb` column is parsed wherever it can hold a value a run computed or a row stored. */
object StoredJson {

  /** `jsonb` writes a number out in full (`1e150` is 151 characters), past spray's default of 100 (HEL-630). 400 covers every
   *  `Double` (the longest, near the smallest, is under 350). */
  val ParserSettings: JsonParserSettings = JsonParserSettings.default.withMaxNumberCharacters(400)
}
