package com.helio.services.patchsets

import spray.json.{JsObject, JsString, JsonParser}

import java.nio.file.{Files, Paths}

/** HEL-2089: the seam fixture `shared-test-fixtures/refinement-refusal/user-texts.json`, the user-facing refusal texts the
 *  drawer shows verbatim. The backend specs assert the server's texts equal these; the drawer jest test reads the same file. */
object RefusalUserTexts {
  private val fields: Map[String, JsString] =
    JsonParser(Files.readString(Paths.get("../shared-test-fixtures/refinement-refusal/user-texts.json"))).asJsObject.fields.collect {
      case (k, s: JsString) => k -> s
    }

  val restHost: String = fields("restHost").value
  val sqlHost: String  = fields("sqlHost").value
  val sqlTls: String   = fields("sqlTls").value

  /** The `message` field of an error JSON body. */
  def messageOf(body: String): String =
    JsonParser(body) match {
      case o: JsObject => o.fields("message").asInstanceOf[JsString].value
      case other       => throw new IllegalArgumentException(s"not an object: $other")
    }
}
