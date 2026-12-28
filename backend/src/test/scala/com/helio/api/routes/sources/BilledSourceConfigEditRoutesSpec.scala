package com.helio.api.routes.sources

import com.helio.api.routes.googlesheets.GoogleSheetsGrantFixture
import com.helio.domain.connectors.ConnectorRegistry
import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.testsupport.FeatureFlagTestSupport
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.time.Instant
import java.util.UUID

/** HEL-2288: a sample of a billed source is kept across every edit, which holds only while no billed kind accepts a config edit. */
class BilledSourceConfigEditRoutesSpec extends AnyWordSpec with Matchers with GoogleSheetsGrantFixture {

  // `sheetsOn` turns every source flag on, so each billed kind's edit is refused for itself, not for its flag.
  private lazy val onRoutes: Route = buildRoutes(flags = FeatureFlagTestSupport.sheetsOn)

  /** One stored source and an edit of its query, per billed kind. A new billed kind has to add its row here. */
  private val editsByKind: Map[String, (DataSourceId => DataSource, String)] = Map(
    DataSourceKind.BigQuery -> (
      ((id: DataSourceId) => BigQuerySource(id, "events", UserId(userIdA), Instant.now(), Instant.now(),
        BigQuerySourceConfig("my-project", None, None, Some("SELECT 1"), None, None, ConnectorCredentialId(UUID.randomUUID().toString), "sa@my-project.iam.gserviceaccount.com"))),
      """{"config":{"projectId":"my-project","query":"SELECT 2"}}"""
    ),
    DataSourceKind.Snowflake -> (
      ((id: DataSourceId) => SnowflakeSource(id, "orders", UserId(userIdA), Instant.now(), Instant.now(),
        SnowflakeSourceConfig("myorg-account1", "helio_svc", "WH", "READER", "SELECT 1", credentialId = ConnectorCredentialId(UUID.randomUUID().toString)))),
      """{"config":{"query":"SELECT 2"}}"""
    )
  )

  "every kind that is billed per read" should {
    "refuse an edit of a source's query" in {
      withClue("a billed kind without a row here: ") {
        ConnectorRegistry.all.filter(_.billedPerRead).map(_.kind).toSet shouldBe editsByKind.keySet
      }
      for ((kind, (source, edit)) <- editsByKind) {
        val id = DataSourceId(UUID.randomUUID().toString)
        await(new DataSourceRepository(ctx)(typedSystem.executionContext).insert(source(id), AuthenticatedUser(UserId(userIdA))))
        Patch(s"/api/data-sources/${id.value}", json(edit)).addHeader(sessionCookie(sessionA)).addHeader(csrfHeader) ~> onRoutes ~> check {
          withClue(s"$kind became editable: an editable billed kind must drop its loaded samples when its config changes. ${responseAs[String]}: ") {
            status shouldBe StatusCodes.BadRequest
            responseAs[String] should include("cannot be edited")
          }
        }
      }
    }
  }
}
