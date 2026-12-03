package com.helio.domain.steps

/** The `cfg` builder shared by the ConvertFormatStep specs. */
object ConvertFormatTestSupport {

  def cfg(field: String, from: String, to: String, outputField: String = ""): ConvertFormatConfig =
    ConvertFormatConfig(field, from, to, if (outputField.isEmpty) field else outputField)
}
