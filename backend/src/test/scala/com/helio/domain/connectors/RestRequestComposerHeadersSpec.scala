package com.helio.domain.connectors

import com.helio.domain.model.{Connector, ConnectorId, RestApiConfig, UserId}
import org.apache.pekko.http.scaladsl.model.HttpRequest
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.time.Instant
import java.util.UUID

/** HEL-1717 task 4.4: how `RestRequestComposer.composeRequest` merges connector and source headers (D2a) and picks the body content
 *  type (D3). Pure: no actor system, no database. */
class RestRequestComposerHeadersSpec extends AnyWordSpec with Matchers {

  private def connector(config: String): Connector =
    Connector(
      id = ConnectorId(UUID.randomUUID().toString), ownerId = UserId(UUID.randomUUID().toString), name = "c", kind = "rest_api",
      baseUrl = "https://api.example.invalid", config = config, credentialId = None, createdAt = Instant.now(), updatedAt = Instant.now()
    )

  private def compose(config: RestApiConfig, connectorConfig: String, credential: String = ""): HttpRequest =
    RestRequestComposer.composeRequest(config, connector(connectorConfig), credential) match {
      case Right(r) => r
      case Left(e)  => fail(s"expected a request, got Left($e)")
    }

  private def headerValues(r: HttpRequest, name: String): List[String] =
    r.headers.filter(_.is(name.toLowerCase)).map(_.value).toList

  private val postBody = """{"query":"{ viewer { id } }"}"""
  private def post(extra: RestApiConfig => RestApiConfig = identity): RestApiConfig =
    extra(RestApiConfig(connectorId = "c", endpoint = "/graphql", method = "POST", body = Some(postBody)))

  "composeRequest header merge (D2a)" should {
    "send one header when connector and source names differ only in case, with the source value" in {
      val r = compose(
        RestApiConfig(connectorId = "c", endpoint = "/x", headers = Map("x-team" -> "b")),
        """{"authType":"none","defaultHeaders":{"X-Team":"a"}}"""
      )
      headerValues(r, "x-team") shouldBe List("b")
    }

    "send a connector header the source does not set" in {
      val r = compose(
        RestApiConfig(connectorId = "c", endpoint = "/x"),
        """{"authType":"none","defaultHeaders":{"apollo-require-preflight":"true"}}"""
      )
      headerValues(r, "apollo-require-preflight") shouldBe List("true")
    }

    "let the credential win over a legacy stored Authorization default" in {
      val r = compose(
        RestApiConfig(connectorId = "c", endpoint = "/x"),
        """{"authType":"bearer","defaultHeaders":{"authorization":"Bearer other"}}""", credential = "real-token"
      )
      r.headers.filter(_.is("authorization")).map(_.value) shouldBe List("Bearer real-token")
    }

    "compose a request with no connector headers exactly as the source describes it" in {
      val r = compose(RestApiConfig(connectorId = "c", endpoint = "/x", headers = Map("X-S" -> "s")), """{"authType":"none"}""")
      r.headers.map(h => h.name -> h.value) shouldBe List("X-S" -> "s")
      r.entity.isKnownEmpty shouldBe true
    }
  }

  "composeRequest body content type (D3)" should {
    "use the connector default Content-Type for a body with no bodyContentType" in {
      val r = compose(post(), """{"authType":"none","defaultHeaders":{"Content-Type":"application/vnd.api+json"}}""")
      r.entity.contentType.mediaType.value shouldBe "application/vnd.api+json"
    }

    "read the connector default Content-Type case-insensitively" in {
      val r = compose(post(), """{"authType":"none","defaultHeaders":{"content-type":"application/vnd.api+json"}}""")
      r.entity.contentType.mediaType.value shouldBe "application/vnd.api+json"
    }

    "let the source's bodyContentType win over the connector default" in {
      val r = compose(
        post(_.copy(bodyContentType = Some("text/plain"))),
        """{"authType":"none","defaultHeaders":{"Content-Type":"application/vnd.api+json"}}"""
      )
      r.entity.contentType.mediaType.value shouldBe "text/plain"
    }

    "fall back to application/json when the connector default does not parse, never a Left" in {
      val r = compose(post(), """{"authType":"none","defaultHeaders":{"Content-Type":"garbage"}}""")
      r.entity.contentType.mediaType.value shouldBe "application/json"
    }

    "fall back to application/json with no Content-Type anywhere" in {
      compose(post(), """{"authType":"none"}""").entity.contentType.mediaType.value shouldBe "application/json"
    }

    "not send the connector default Content-Type as a raw header on a request with a body" in {
      val r = compose(post(), """{"authType":"none","defaultHeaders":{"Content-Type":"application/json"}}""")
      headerValues(r, "content-type") shouldBe Nil
      r.entity.contentType.mediaType.value shouldBe "application/json"
    }

    "send no connector Content-Type on a request without a body" in {
      val r = compose(
        RestApiConfig(connectorId = "c", endpoint = "/x", method = "GET"),
        """{"authType":"none","defaultHeaders":{"Content-Type":"application/json","X-K":"v"}}"""
      )
      headerValues(r, "content-type") shouldBe Nil
      r.entity.contentType.mediaType.value should not be "application/json"
      headerValues(r, "x-k") shouldBe List("v")
    }

    "keep a source Content-Type header's behaviour: it removes the connector default, so the body falls back to application/json" in {
      val r = compose(
        post(_.copy(headers = Map("content-type" -> "text/plain"))),
        """{"authType":"none","defaultHeaders":{"Content-Type":"application/vnd.api+json"}}"""
      )
      r.entity.contentType.mediaType.value shouldBe "application/json"
    }

    "still build a GET source whose own Content-Type header does not parse" in {
      val r = RestRequestComposer.composeRequest(
        RestApiConfig(connectorId = "c", endpoint = "/x", headers = Map("Content-Type" -> "garbage")),
        connector("""{"authType":"none"}"""), ""
      )
      r.isRight shouldBe true
    }
  }
}
