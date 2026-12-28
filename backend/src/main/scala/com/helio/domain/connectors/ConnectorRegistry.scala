package com.helio.domain.connectors

import com.helio.domain.model.DataSourceKind

/** Aggregates the `ConnectorMetadata` for all nine source kinds (HEL-527 added `bigquery`, sourced from `BigQueryConnectorDriver.metadata`;
 *  HEL-564 added `gcs` on the `object_storage` transport, from `GcsConnectorDriver.metadata`) — the read/discovery surface
 *  `GET /api/connector-types` and the MCP `list_connector_types` tool serve verbatim (HEL-484).
 *
 *  Every entry is a dependency-free static `ConnectorMetadata` value (design.md Decision 1):
 *  `sql`/`rest_api` are sourced from their `ConnectorDriver[Config]` implementation's companion-object
 *  `metadata` `val` (never a live instance, since `RestApiConnectorDriver` requires an `ActorSystem` to
 *  construct); the five content/upload kinds (`csv`/`dataset`/`text`/`pdf`/`image`), which have no
 *  `ConnectorDriver[Config]` implementation, get static `ConnectorMetadata` values registered directly
 *  below. `DataSourceKind.All` derives its accepted-kind set from `all` (`DataSource.scala`).
 *
 *  Entry order is the pre-registry source-type picker order (REST API, CSV, Manual/Dataset, SQL, Text,
 *  PDF, Image); `ConnectorBrandRegistry` (HEL-2181) keeps the same order for the tiles. Every entry names its
 *  `transport`, the base layer it reads through.
 *
 *  '''requiredFields for the content kinds''': hand-drawn from each kind's config payload shape in
 *  `api/protocols/DataSourceProtocol.scala` — these describe the *stored* config shape (e.g. the
 *  uploads-root-relative path), not a caller-supplied create request. `GET /api/connector-types` is a
 *  read/discovery surface, not a create-time validator (design.md Non-Goals) — a real create call
 *  for these kinds is a file upload or URL, not a raw `path`.
 *
 *  '''Why literal kind strings, not `DataSourceKind.Csv` etc.''': `DataSourceKind.All` derives from
 *  `ConnectorRegistry.all` (`DataSource.scala`). If these entries referenced `DataSourceKind`'s
 *  constants, reading `ConnectorRegistry.all` would force `DataSourceKind`'s object initializer to
 *  run before it finished computing `All` (which itself needs `ConnectorRegistry.all`) — a circular
 *  `<clinit>` that throws `NullPointerException` on whichever object initializes first. Literal
 *  strings here (matching `SqlConnectorDriver`/`RestApiConnectorDriver.metadata`'s existing `kind = "sql"` /
 *  `"rest_api"` style) make the dependency strictly one-directional. */
object ConnectorRegistry {

  private val csvMetadata: ConnectorMetadata = ConnectorMetadata(
    kind = "csv",
    displayName = "CSV File",
    supportsIncremental = false,
    authKind = "none",
    transport = ConnectorTransport.File,
    billedPerRead = false,
    requiredFields = Vector(ConnectorFieldDescriptor(name = "path", label = "Path", secret = false))
  )

  private val datasetMetadata: ConnectorMetadata = ConnectorMetadata(
    kind = "dataset",
    displayName = "Manual",
    supportsIncremental = false,
    authKind = "none",
    transport = ConnectorTransport.Manual,
    billedPerRead = false,
    // No config payload exists for DatasetSource (DatasetSourceResponse carries
    // no `config` field) — drawn instead from StaticDataPayload, the closest
    // analog ("Static connector API types" section of DataSourceProtocol.scala).
    requiredFields = Vector(
      ConnectorFieldDescriptor(name = "columns", label = "Columns", secret = false),
      ConnectorFieldDescriptor(name = "rows", label = "Rows", secret = false)
    )
  )

  private val textMetadata: ConnectorMetadata = ConnectorMetadata(
    kind = "text",
    displayName = "Text/Markdown",
    supportsIncremental = false,
    authKind = "none",
    transport = ConnectorTransport.File,
    billedPerRead = false,
    requiredFields = Vector(ConnectorFieldDescriptor(name = "path", label = "Path", secret = false))
  )

  private val pdfMetadata: ConnectorMetadata = ConnectorMetadata(
    kind = "pdf",
    displayName = "PDF",
    supportsIncremental = false,
    authKind = "none",
    transport = ConnectorTransport.File,
    billedPerRead = false,
    requiredFields = Vector(ConnectorFieldDescriptor(name = "path", label = "Path", secret = false))
  )

  private val imageMetadata: ConnectorMetadata = ConnectorMetadata(
    kind = "image",
    displayName = "Image",
    supportsIncremental = false,
    authKind = "none",
    transport = ConnectorTransport.File,
    billedPerRead = false,
    requiredFields = Vector(ConnectorFieldDescriptor(name = "path", label = "Path", secret = false))
  )

  // HEL-604: push source; the user supplies no credential (the ingest token is minted by helio).
  private val webhookMetadata: ConnectorMetadata = ConnectorMetadata(
    kind = "webhook",
    displayName = "Incoming webhook",
    supportsIncremental = false,
    authKind = "none",
    transport = ConnectorTransport.Push,
    billedPerRead = false,
    requiredFields = Vector(ConnectorFieldDescriptor(name = "rootSelector", label = "Root selector", secret = false))
  )

  // Declared last within the object body — `all` reads the private vals
  // above, which must already be initialized (Scala evaluates an object's
  // members top-to-bottom on first access; a forward reference here would
  // read `null` instead of the intended value).
  val all: Vector[ConnectorMetadata] = Vector(
    RestApiConnectorDriver.metadata,
    csvMetadata,
    datasetMetadata,
    SqlConnectorDriver.metadata,
    textMetadata,
    pdfMetadata,
    imageMetadata,
    BigQueryConnectorDriver.metadata,
    GcsConnectorDriver.metadata,
    S3ConnectorDriver.metadata,
    webhookMetadata,
    TwitchConnectorDriver.metadata,
    SnowflakeConnectorDriver.metadata
  )

  /** HEL-2288: whether a read of a source of `kind` is billed. An unknown kind answers `true`, so an unregistered one is never read unasked. */
  def billedPerRead(kind: String): Boolean = {
    val canonical = DataSourceKind.canonicalize(kind)
    all.find(_.kind == canonical).forall(_.billedPerRead)
  }
}
