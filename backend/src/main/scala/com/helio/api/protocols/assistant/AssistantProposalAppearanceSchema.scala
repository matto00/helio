package com.helio.api.protocols.assistant

import spray.json._

/** HEL-2084: the `appearance` property of the `propose_dashboard` tool schema, written out in full
 *  (a Claude tool schema cannot use `$ref`, and the drift gate compares only property NAMES, so a bare object would pass
 *  it while telling the model nothing). Mirrors `schemas/dashboards/dashboard-appearance.schema.json`: both colours
 *  required, and a `canvas` that is a gradient, a texture or an uploaded image. Validation and the upload-ownership
 *  check are the server's (the same ones PATCH /api/dashboards/:id applies). */
private[assistant] object AssistantProposalAppearanceSchema {

  private val HexStop = JsObject("type" -> JsString("string"), "pattern" -> JsString("^#[0-9a-fA-F]{6}$"))

  private val Uuid = JsObject(
    "type"        -> JsString("string"),
    "pattern"     -> JsString("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$"),
    "description" -> JsString(
      "The bare lowercase UUID of an image upload YOU own (never a URL). An upload you do not own, or that does not exist, " +
        "is refused with a 400."
    )
  )

  private def required(keys: String*): JsArray = JsArray(keys.map(JsString(_)).toVector)

  private val GradientCanvas = JsObject(
    "type" -> JsString("object"),
    "properties" -> JsObject(
      "kind"      -> JsObject("const" -> JsString("gradient")),
      "stops"     -> JsObject("type" -> JsString("array"), "minItems" -> JsNumber(2), "maxItems" -> JsNumber(3), "items" -> HexStop),
      "direction" -> JsObject("enum" -> JsArray(Vector("to-bottom", "to-right", "to-bottom-right", "to-top-right", "radial").map(JsString(_))))
    ),
    "required"             -> required("kind", "stops", "direction"),
    "additionalProperties" -> JsFalse
  )

  private val TextureCanvas = JsObject(
    "type" -> JsString("object"),
    "properties" -> JsObject(
      "kind"    -> JsObject("const" -> JsString("texture")),
      "texture" -> JsObject("enum" -> JsArray(Vector("grain", "paper").map(JsString(_))))
    ),
    "required"             -> required("kind", "texture"),
    "additionalProperties" -> JsFalse
  )

  private val ImageCanvas = JsObject(
    "type" -> JsString("object"),
    "properties" -> JsObject(
      "kind"     -> JsObject("const" -> JsString("image")),
      "uploadId" -> Uuid,
      "fit"      -> JsObject("enum" -> JsArray(Vector("cover", "contain").map(JsString(_))))
    ),
    "required"             -> required("kind", "uploadId", "fit"),
    "additionalProperties" -> JsFalse
  )

  val AppearanceSchema: JsObject = JsObject(
    "type" -> JsString("object"),
    "description" -> JsString(
      "Optional background of the new dashboard. Both `background` and `gridBackground` (CSS colour strings, " +
        "e.g. \"transparent\" or \"#20232f\") are required when it is given. `canvas` is optional and is painted instead of " +
        "the flat colours: a gradient (2 or 3 `#rrggbb` stops and a direction), a texture, or an uploaded image."
    ),
    "properties" -> JsObject(
      "background"     -> JsObject("type" -> JsString("string")),
      "gridBackground" -> JsObject("type" -> JsString("string")),
      "canvas"         -> JsObject("oneOf" -> JsArray(Vector(GradientCanvas, TextureCanvas, ImageCanvas)))
    ),
    "required"             -> required("background", "gridBackground"),
    "additionalProperties" -> JsFalse
  )
}
