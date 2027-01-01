package com.helio.api.protocols.sources

import spray.json._

/** HEL-1907 (design.md D1): the body of `PATCH /api/data-sources/:id`. Route-only: `UpdateDataSourceRequest` (name only) is what
 *  refinement patch-sets decode and what `DataSourceService.update` takes, and stays unchanged, so a refinement can never carry `config`.
 *
 *  `config` is the raw merge-patch object: an absent key keeps its stored value, an explicit `null` clears an optional one. It is
 *  decoded to a typed payload only AFTER it is overlaid on the stored config (`SourceConfigEditService`).
 *
 *  `clearStoredRows` (HEL-2279 D8): SQL only, with a change of query, column or mode; absent is false. */
final case class PatchDataSourceRequest(name: Option[String], config: Option[JsObject], clearStoredRows: Option[Boolean] = None)

object SourceConfigEditProtocol extends DefaultJsonProtocol {
  implicit val patchDataSourceRequestFormat: RootJsonFormat[PatchDataSourceRequest] = jsonFormat3(PatchDataSourceRequest.apply)
}
