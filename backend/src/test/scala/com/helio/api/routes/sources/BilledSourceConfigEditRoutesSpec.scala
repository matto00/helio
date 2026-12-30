package com.helio.api.routes.sources

import com.helio.domain.connectors.ConnectorRegistry
import com.helio.domain.model._
import com.helio.testsupport.BilledReadsFixture
import org.apache.pekko.http.scaladsl.model.HttpMethods
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-2288 / HEL-2321: a billed kind may accept a config edit (the app drops the loaded sample), but the edit itself reads nothing billed.
 *  Every request the billed source's stub receives is counted, the free ones apart from the billed ones. */
class BilledSourceConfigEditRoutesSpec extends AnyWordSpec with Matchers with BilledReadsFixture {

  /** An edit of the query, and the free requests it sends, per billed kind. A new billed kind has to add its row here. */
  private val editsByKind: Map[String, Int] = Map(
    DataSourceKind.BigQuery  -> 1, // the dry run that finds the columns
    DataSourceKind.Snowflake -> 0
  )

  "every kind that is billed per read" should {
    "send no billed request for an edit of a source's query" in {
      withClue("a billed kind without a row here: ") {
        ConnectorRegistry.all.filter(_.billedPerRead).map(_.kind).toSet shouldBe editsByKind.keySet
      }
      for ((kind, requests) <- editsByKind) withClue(s"$kind: ") {
        val id = billedSource(kind, s"edit-$kind")
        resetReads()
        val (status, body) = send(HttpMethods.PATCH, s"/api/data-sources/$id", Some(JsObject("config" -> JsObject("query" -> JsString("SELECT 2 AS name")))))
        withClue(body)(status shouldBe 200)
        billedReads shouldBe 0
        billedRequests shouldBe requests
      }
    }
  }
}
