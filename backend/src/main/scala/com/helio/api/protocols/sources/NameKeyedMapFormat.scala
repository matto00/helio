package com.helio.api.protocols.sources

import com.helio.domain.engine.RequestNameLimits
import spray.json._

/** HEL-2221 D3: the one `Map[String, String]` format for the config maps whose keys a caller chooses (a REST source's `headers` and `parameters`). It reads like
 *  spray's `mapFormat` (same map, same error text) unless more than 8 keys share one hash code, when it builds a `TreeMap` so decoding such a body, or such a stored
 *  config, costs a logarithm per name and never refuses. The `Option` format is declared too, at its exact type, so the case-class formats (`jsonFormat16`) find
 *  these two and never the inherited generic `mapFormat`. The refusal on a write lives with the write (`RestApiConfigPayload.namesProblem`), never here. */
trait NameKeyedMapFormat { this: DefaultJsonProtocol =>

  implicit val nameKeyedStringMapFormat: RootJsonFormat[Map[String, String]] = RequestNameLimits.stringMapFormat

  implicit val nameKeyedOptionalStringMapFormat: JsonFormat[Option[Map[String, String]]] = optionFormat(nameKeyedStringMapFormat)
}
