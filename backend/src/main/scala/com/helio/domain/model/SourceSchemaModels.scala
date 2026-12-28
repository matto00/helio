package com.helio.domain.model

import spray.json._

// HEL-1983: inferred source schema and data-field types,
// moved verbatim from `model.scala` (same package: no import-site change).

final case class InferredField(name: String, displayName: String, dataType: DataFieldType, nullable: Boolean)
/** `observedRowCount` (HEL-861, design D6): the true row total the connector's `inferSchema`
 *  actually measured, when it could for free -- `RestApiConnectorDriver` already materializes the
 *  full row vector; `SqlConnectorDriver` samples at most 100 rows and cannot know the total, so it
 *  leaves this `None` rather than guess. Defaulted so all 11 existing construction sites keep
 *  compiling unchanged. Has no spray-json format of its own -- the wire type is the separate
 *  `InferredSchemaResponse`. */
final case class InferredSchema(
    fields: Seq[InferredField],
    observedRowCount: Option[Long] = None,
    looksPaged: Boolean = false,
    // HEL-583, HEL-2284: the advisory of a `gcs` or `s3` read (one object, a prefix or a glob) that left rows or objects out; it states no total.
    readNotice: Option[String] = None
)

final case class DataField(
    name: String,
    displayName: String,
    dataType: String,
    nullable: Boolean
)
