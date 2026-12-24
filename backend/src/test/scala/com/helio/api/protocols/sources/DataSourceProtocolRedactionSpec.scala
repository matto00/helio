package com.helio.api.protocols.sources

import com.helio.api.protocols.sources.RestApiConfigPayload
import com.helio.api.protocols.sources.{DataSourceResponse, RestSourceResponse, RowListResponse, RowResponseRow, SqlSourceResponse}
import com.helio.api.JsonProtocols
import com.helio.domain.model.{RestApiConfig, SqlSourceConfig}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-1976: credential redaction, secret-leak, row-list and dataset-schema wire tests (same subjects as the original [[DataSourceProtocolSpec]]). */
class DataSourceProtocolRedactionSpec extends AnyWordSpec with Matchers with JsonProtocols {

  "DataSourceResponse.fromDomain credential redaction" should {
    import com.helio.domain.model.{ApiKeyPlacement, DataSourceId, RestApiAuth, RestSource, SqlSource, UserId}
    import java.time.Instant

    val now   = Instant.parse("2026-05-14T00:00:00Z")
    val owner = UserId("00000000-0000-0000-0000-000000000001")
    val id    = DataSourceId("ds-redact")

    // HEL-822: `RestApiConfig`/`RestApiConfigPayload` carry no credential at all anymore —
    // auth lives entirely on the referenced Connector, resolved separately. There is
    // structurally nothing left to redact on a REST source response; these two cases replace
    // the old bearer/api-key redaction assertions.
    "carry no auth/credential field on a REST source response" in {
      val src = RestSource(id, "rest", owner, now, now,
        RestApiConfig(connectorId = "conn-1", endpoint = "/data", method = "GET"))
      val resp = DataSourceResponse.fromDomain(src, src.inferredSchema).asInstanceOf[RestSourceResponse]
      resp.config.auth shouldBe None
      resp.config.connectorId shouldBe Some("conn-1")
    }

    "redact SQL passwords (non-empty)" in {
      val src = SqlSource(id, "sql", owner, now, now,
        SqlSourceConfig("postgresql", "host", 5432, "db", "user", "real-password", "SELECT 1"))
      val resp = DataSourceResponse.fromDomain(src, src.inferredSchema).asInstanceOf[SqlSourceResponse]
      resp.config.password shouldBe "***"
      // Other fields are preserved.
      resp.config.user     shouldBe "user"
      resp.config.query    shouldBe "SELECT 1"
    }

    "leave empty SQL passwords untouched (no spurious redaction)" in {
      val src = SqlSource(id, "sql", owner, now, now,
        SqlSourceConfig("postgresql", "host", 5432, "db", "user", "", "SELECT 1"))
      val resp = DataSourceResponse.fromDomain(src, src.inferredSchema).asInstanceOf[SqlSourceResponse]
      resp.config.password shouldBe ""
    }
  }

  // HEL-460: assertions against the *actual serialized JSON* of a response, not merely a helper's
  // return value — this is the check that would fail if the redaction seam were wired but bypassed
  // at the response boundary (e.g. a future `fromDomain` case that forgets to call
  // `SecretRedaction.redact`).
  "DataSourceResponse.fromDomain serialized JSON never leaks raw secrets" should {
    import com.helio.domain.model.{ApiKeyPlacement, DataSourceId, RestApiAuth, RestSource, SqlSource, UserId}
    import java.time.Instant

    val now   = Instant.parse("2026-05-14T00:00:00Z")
    val owner = UserId("00000000-0000-0000-0000-000000000001")
    val id    = DataSourceId("ds-redact-json")

    // HEL-822: no auth field remains on the REST source payload at all — the "never leaks"
    // guarantee is now structural (no `auth`/token/value key can appear), not a redaction
    // behavior to test.
    "never contain an auth/token/value key in a REST source's serialized JSON" in {
      val src = RestSource(id, "rest", owner, now, now,
        RestApiConfig(connectorId = "conn-1", endpoint = "/data", method = "GET"))
      val text = DataSourceResponse.fromDomain(src, src.inferredSchema).toJson.compactPrint
      text should not include "token"
      text should not include "\"auth\""
    }

    "never contain the raw SQL password in the serialized JSON" in {
      val rawPassword = "super-secret-db-password-xyz"
      val src = SqlSource(id, "sql", owner, now, now,
        SqlSourceConfig("postgresql", "host", 5432, "db", "user", rawPassword, "SELECT 1"))
      val text = DataSourceResponse.fromDomain(src, src.inferredSchema).toJson.compactPrint
      text should not include rawPassword
      text should include(""""password":"***"""")
    }
  }

  // HEL-1121 tasks.md 4.8 (AC #5, MUST): `nextCursor: Option[Long]` must genuinely be absent from
  // the serialized JSON when `None` -- never emitted as a `null` value. Checked via a raw
  // `JsObject.fields.contains` probe, not a round-trip back to a case class (both `null` and
  // absent would parse back to `None`, masking a `null`-emission bug).
  "RowListResponse.nextCursor serialization" should {
    val row = RowResponseRow(id = "row-1", seq = 0L, updatedAt = "2026-05-14T00:00:00Z", data = Vector(JsString("x")))

    "omits the nextCursor key entirely when None" in {
      val json = RowListResponse(rows = Vector(row), nextCursor = None, total = 1).toJson.asJsObject
      json.fields.contains("nextCursor") shouldBe false
    }

    "includes nextCursor as a JSON number when Some" in {
      val json = RowListResponse(rows = Vector(row), nextCursor = Some(5L), total = 6).toJson.asJsObject
      json.fields.get("nextCursor") shouldBe Some(JsNumber(5))
    }
  }

  // HEL-1124 design.md Decision 3: `DatasetFieldDeclarationPayload.default`'s
  // `Option[Option[JsValue]]` idiom must distinguish "no default supplied" (absent key) from
  // "an explicit null default" (present key, JSON null) -- both round-trip to different Scala
  // values, unlike a raw `jsonFormat5` which would collapse both to `None`.
  "DatasetFieldDeclarationPayload.default wire idiom" should {
    "reads an absent default key as outer None" in {
      val json = """{"name": "a", "type": "string"}""".parseJson
      json.convertTo[DatasetFieldDeclarationPayload].default shouldBe None
    }

    "reads an explicit JSON null default as Some(None)" in {
      val json = """{"name": "a", "type": "string", "default": null}""".parseJson
      json.convertTo[DatasetFieldDeclarationPayload].default shouldBe Some(None)
    }

    "reads a present default value as Some(Some(value))" in {
      val json = """{"name": "a", "type": "string", "default": "fallback"}""".parseJson
      json.convertTo[DatasetFieldDeclarationPayload].default shouldBe Some(Some(JsString("fallback")))
    }

    "reads an absent required key as None (service defaults it to false)" in {
      val json = """{"name": "a", "type": "string"}""".parseJson
      json.convertTo[DatasetFieldDeclarationPayload].required shouldBe None
    }

    "reads an absent previousName as None" in {
      val json = """{"name": "a", "type": "string"}""".parseJson
      json.convertTo[DatasetFieldDeclarationPayload].previousName shouldBe None
    }
  }

  "UpdateDatasetSchemaRequest.confirmDrop wire default" should {
    "defaults to false when the key is entirely absent" in {
      val json = """{"fields": [{"name": "a", "type": "string"}]}""".parseJson
      json.convertTo[UpdateDatasetSchemaRequest].confirmDrop shouldBe false
    }

    "reads an explicit true" in {
      val json = """{"fields": [{"name": "a", "type": "string"}], "confirmDrop": true}""".parseJson
      json.convertTo[UpdateDatasetSchemaRequest].confirmDrop shouldBe true
    }
  }

  "SchemaUpdateConflictResponse" should {
    "round-trips rejectedFields and message" in {
      val r = SchemaUpdateConflictResponse(Vector(SchemaFieldRejection("a", "reason")), "message")
      r.toJson.convertTo[SchemaUpdateConflictResponse] shouldBe r
    }
  }

  "DatasetSchemaUpdateResponse" should {
    "is a distinct type from the shipped DatasetSchemaResponse -- carries rowsMigrated, unlike GET's response" in {
      val r = DatasetSchemaUpdateResponse(Vector(DatasetFieldResponse("a", "string", required = false, default = None)), rowsMigrated = 3)
      val json = r.toJson.asJsObject
      json.fields.keySet shouldBe Set("fields", "rowsMigrated")
      r.toJson.convertTo[DatasetSchemaUpdateResponse] shouldBe r
    }
  }
}
