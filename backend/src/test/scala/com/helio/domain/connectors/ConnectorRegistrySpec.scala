package com.helio.domain.connectors

import com.helio.api.protocols.sources.ConnectorMetadataResponse
import com.helio.domain.connectors.{ConnectorRegistry, RestApiConnectorDriver, SqlConnectorDriver}
import com.helio.domain.model.DataSourceKind
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-484 — the drift-detection mechanism design.md Decision 3 calls for: a test that FAILS if a
 *  source kind is added to `DataSourceKind`/a new `DataSource` subtype without a matching
 *  `ConnectorRegistry` registration, or vice versa. Both sets below are asserted against a literal
 *  kind-name set written independently in this file (not derived from either production value) —
 *  the point being that a typo'd `kind` on a hand-authored registry entry, or a new
 *  `DataSource` subtype's `kind` string added without updating the registry, fails this spec even
 *  though `DataSourceKind.All` trivially equals `ConnectorRegistry.all.map(_.kind).toSet` by
 *  construction post-HEL-484. */
class ConnectorRegistrySpec extends AnyWordSpec with Matchers {

  // Independently authored — NOT derived from ConnectorRegistry.all or
  // DataSourceKind.All. If either production value drifts from this set
  // (a kind added/removed on one side only), one of the assertions below fails.
  private val expectedKinds: Set[String] =
    Set("csv", "rest_api", "sql", "dataset", "text", "pdf", "image", "bigquery", "gcs", "s3", "webhook", "twitch", "snowflake")

  "ConnectorRegistry.all" should {

    "contain exactly one entry per source kind, matching the independently-authored kind set" in {
      ConnectorRegistry.all.map(_.kind).toSet shouldBe expectedKinds
      ConnectorRegistry.all should have size 13
    }

    "equal DataSourceKind.All (pins the derivation invariant against a future literal-Set regression)" in {
      ConnectorRegistry.all.map(_.kind).toSet shouldBe DataSourceKind.All
    }

    "also match the independently-authored kind set via DataSourceKind.All" in {
      DataSourceKind.All shouldBe expectedKinds
    }

    "source the sql entry from SqlConnectorDriver.metadata, dependency-free" in {
      ConnectorRegistry.all.find(_.kind == "sql") shouldBe Some(SqlConnectorDriver.metadata)
    }

    "source the rest_api entry from RestApiConnectorDriver.metadata (companion object), dependency-free" in {
      ConnectorRegistry.all.find(_.kind == "rest_api") shouldBe Some(RestApiConnectorDriver.metadata)
    }
  }

  "ConnectorRegistry billedPerRead" should {

    // HEL-2288: compared in both directions, so a new kind needs a line here as well as an answer in its metadata.
    "be answered for every kind" in {
      ConnectorRegistry.all.map(m => m.kind -> m.billedPerRead).toMap shouldBe Map(
        "rest_api" -> false,
        "csv"      -> false,
        "dataset"  -> false,
        "sql"      -> false,
        "text"     -> false,
        "pdf"      -> false,
        "image"    -> false,
        "bigquery" -> true,
        "gcs"      -> false,
        "s3"       -> false,
        "webhook"  -> false,
        "twitch"   -> false,
        "snowflake" -> true
      )
    }

    "canonicalise the kind and answer true for one that is not registered" in {
      ConnectorRegistry.billedPerRead("static") shouldBe false
      ConnectorRegistry.billedPerRead("bigquery") shouldBe true
      ConnectorRegistry.billedPerRead("a-kind-nobody-declared") shouldBe true
    }

    "reach the connector-types payload for every kind" in {
      ConnectorRegistry.all.map(ConnectorMetadataResponse.fromDomain).map(r => r.kind -> r.billedPerRead) shouldBe
        ConnectorRegistry.all.map(m => m.kind -> m.billedPerRead)
    }
  }

  "ConnectorRegistry transport" should {

    "declare http for rest_api and bigquery, sql for sql, file for the four file kinds and manual for dataset" in {
      ConnectorRegistry.all.map(m => m.kind -> m.transport.wire) shouldBe Vector(
        "rest_api" -> "http",
        "csv"      -> "file",
        "dataset"  -> "manual",
        "sql"      -> "sql",
        "text"     -> "file",
        "pdf"      -> "file",
        "image"    -> "file",
        "bigquery" -> "http",
        "gcs"      -> "object_storage",
        "s3"       -> "object_storage",
        "webhook"  -> "push",
        "twitch"   -> "http",
        "snowflake" -> "http"
      )
    }

    // Pre-change values, written out independently: transport is additive.
    "leave kind, displayName, supportsIncremental and authKind at their pre-change values" in {
      ConnectorRegistry.all.map(m => (m.kind, m.displayName, m.supportsIncremental, m.authKind)) shouldBe Vector(
        ("rest_api", "REST API", false, "configurable"),
        ("csv", "CSV File", false, "none"),
        ("dataset", "Manual", false, "none"),
        ("sql", "SQL Database", false, "basic"),
        ("text", "Text/Markdown", false, "none"),
        ("pdf", "PDF", false, "none"),
        ("image", "Image", false, "none"),
        ("bigquery", "Google BigQuery", false, "service_account"),
        ("gcs", "Google Cloud Storage", false, "service_account"),
        ("s3", "Amazon S3", false, "access_key"),
        ("webhook", "Incoming webhook", false, "none"),
        ("twitch", "Twitch", false, "oauth2"),
        ("snowflake", "Snowflake", false, "key_pair")
      )
    }
  }

  "ConnectorRegistry SQL/REST requiredFields" should {

    // Explicit lists (not reflection) — matches SqlSourceConfigPayload's 7
    // fields (DataSourceProtocol.scala), all required; `password` is secret.
    "match SqlSourceConfigPayload's required field names" in {
      val sql = ConnectorRegistry.all.find(_.kind == "sql").get
      sql.requiredFields.map(_.name) shouldBe Vector(
        "dialect", "host", "port", "database", "user", "password", "query"
      )
      sql.requiredFields.find(_.name == "password").map(_.secret) shouldBe Some(true)
    }

    // RestApiConfigPayload's only non-Option field is `url`; method/auth/headers
    // are all Option — not enumerated as top-level required fields.
    "match RestApiConfigPayload's required field names" in {
      val rest = ConnectorRegistry.all.find(_.kind == "rest_api").get
      rest.requiredFields.map(_.name) shouldBe Vector("connectorId")
      rest.requiredFields.head.secret shouldBe false
    }
  }

  "DataSourceKind.parseKind" should {

    "accept exactly the 8 kind strings post-derivation, bigquery included" in {
      expectedKinds.foreach { kind =>
        DataSourceKind.parseKind(kind) shouldBe Right(kind)
      }
    }

    "still reject an unknown kind with the same error message shape" in {
      DataSourceKind.parseKind("unknown") shouldBe
        Left(s"Unknown source type: 'unknown'. Valid values: ${expectedKinds.toSeq.sorted.mkString(", ")}")
    }

    "accept the retired 'static' literal as an alias resolving to 'dataset' (HEL-1073)" in {
      DataSourceKind.parseKind("static") shouldBe Right("dataset")
    }
  }

  "DataSourceKind.canonicalize" should {

    "map the retired 'static' literal to 'dataset'" in {
      DataSourceKind.canonicalize("static") shouldBe "dataset"
    }

    "leave every other kind string unchanged" in {
      expectedKinds.foreach { kind =>
        DataSourceKind.canonicalize(kind) shouldBe kind
      }
    }
  }

  "ConnectorRegistry.all" should {
    "no longer register 'static' as a kind (HEL-1073: renamed to 'dataset')" in {
      ConnectorRegistry.all.map(_.kind) should not contain "static"
    }
  }
}
