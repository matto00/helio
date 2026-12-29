package com.helio.domain.connectors

import com.helio.api.protocols.sources.{DataSourceConfigCodec, RestApiConfigPayload}
import com.helio.domain.model._
import com.helio.services.googlesheets.{GoogleSheetsConnectorTokenSource, GoogleSheetsScopes, GoogleSheetsTokenError, GoogleSheetsTokenProvider}
import com.helio.services.sources.{GoogleSheetsConnectorRules, GoogleSheetsSourceConfig}
import org.apache.pekko.http.scaladsl.model.HttpMethods
import org.apache.pekko.http.scaladsl.model.headers.Authorization
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.time.Instant
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-504 pure specs (no server, no database): the connector auth shape (5.1), the request guard (5.4), the header-row row shape (5.5),
 *  the Sheets source normalisation (5.6) and the connector rules (5.2), plus the token-error mapping (5.3). */
class GoogleSheetsShapeAndGuardSpec extends AnyWordSpec with Matchers {

  private implicit val ec: ExecutionContext = ExecutionContext.global

  private val Sheets = "https://sheets.googleapis.com/v4"
  private val Owner  = UserId("00000000-0000-0000-0000-0000000000aa")

  private def sheetsShape = ConnectorAuthShape(authType = "oauth2", oauthProvider = Some("google_sheets"))

  private def connector(config: String = ConnectorAuthShape.encode(sheetsShape), baseUrl: String = Sheets): Connector =
    Connector(ConnectorId("c1"), Owner, "Sheets", DataSourceKind.RestApi, baseUrl, config, Some(ConnectorCredentialId("cred")), Instant.EPOCH, Instant.EPOCH)

  private val getConfig = RestApiConfig(connectorId = "c1", endpoint = "/spreadsheets/abc/values/A1", rootSelector = Some("values"))

  // ---- 5.1 ConnectorAuthShape round trip ------------------------------------------------------------------------------

  "ConnectorAuthShape.oauthProvider" should {
    "survive encode and parse, and an update that copies the shape" in {
      val parsed = ConnectorAuthShape.parse(ConnectorAuthShape.encode(sheetsShape))
      parsed.authType shouldBe "oauth2"
      parsed.oauthProvider shouldBe Some("google_sheets")
      ConnectorAuthShape.parse(ConnectorAuthShape.encode(parsed.copy(`implicit` = false))).oauthProvider shouldBe Some("google_sheets")
    }

    "read as None from a stored row written before the field existed" in {
      val legacy = """{"authType":"bearer","defaultHeaders":{"X-A":"1"},"implicit":false}"""
      val parsed = ConnectorAuthShape.parse(legacy)
      parsed.authType shouldBe "bearer"
      parsed.oauthProvider shouldBe None
      parsed.defaultHeaders shouldBe Map("X-A" -> "1")
    }

    "not write the key for a connector without a provider" in {
      ConnectorAuthShape.encode(ConnectorAuthShape(authType = "bearer")) should not include "oauthProvider"
    }
  }

  "ConnectorAuthType.OAuth2" should {
    "be implemented, and the grant scope stays read-only" in {
      ConnectorAuthType.OAuth2.implemented shouldBe true
      GoogleSheetsScopes.Readonly shouldBe "https://www.googleapis.com/auth/spreadsheets.readonly"
      GoogleSheetsScopes.Allowed.filter(_.contains("spreadsheets")) shouldBe Set(GoogleSheetsScopes.Readonly)
    }
  }

  // ---- 5.2 connector rules ---------------------------------------------------------------------------------------------

  private def rules(kind: String = "rest_api", baseUrl: String = Sheets, config: String = ConnectorAuthShape.encode(sheetsShape), credential: Boolean = false) =
    GoogleSheetsConnectorRules.validate(kind, baseUrl, config.parseJson.asJsObject, credential, Sheets)

  "GoogleSheetsConnectorRules" should {
    "accept the Sheets shape, with or without a trailing slash on the base URL" in {
      rules() shouldBe Right(())
      rules(baseUrl = Sheets + "/") shouldBe Right(())
    }

    "refuse oauth2 with no provider, another provider, a credential, another base URL or another kind" in {
      rules(config = """{"authType":"oauth2"}""").left.toOption.get should include("oauthProvider")
      rules(config = """{"authType":"oauth2","oauthProvider":"github"}""").left.toOption.get should include("google_sheets")
      rules(credential = true).left.toOption.get should include("credential")
      rules(baseUrl = "https://evil.example.com/v4").left.toOption.get should include(Sheets)
      rules(kind = "sql").left.toOption.get should include("rest_api")
    }

    "leave every other auth type alone" in {
      rules(kind = "rest_api", baseUrl = "https://api.example.com", config = """{"authType":"bearer"}""", credential = true) shouldBe Right(())
      rules(kind = "sql", baseUrl = "x", config = """{}""") shouldBe Right(())
    }
  }

  // ---- 5.4 guard --------------------------------------------------------------------------------------------------------

  "GoogleSheetsRequestGuard" should {
    "accept a body-less, un-paged GET to the Sheets base URL, with or without a trailing slash on either side" in {
      GoogleSheetsRequestGuard.check(connector(), getConfig, Sheets) shouldBe Right(())
      GoogleSheetsRequestGuard.check(connector(baseUrl = Sheets + "/"), getConfig, Sheets) shouldBe Right(())
      GoogleSheetsRequestGuard.check(connector(), getConfig, Sheets + "/") shouldBe Right(())
    }

    "refuse POST, a body, pagination, another base URL and a missing or unknown provider" in {
      GoogleSheetsRequestGuard.check(connector(), getConfig.copy(method = "POST"), Sheets).isLeft shouldBe true
      GoogleSheetsRequestGuard.check(connector(), getConfig.copy(body = Some("{}")), Sheets).isLeft shouldBe true
      GoogleSheetsRequestGuard.check(connector(), getConfig.copy(pagination = RestPagination.parse("""{"style":"page","pageSizeParam":"size","pageSize":4}""".parseJson).toOption), Sheets).isLeft shouldBe true
      GoogleSheetsRequestGuard.check(connector(baseUrl = "https://evil.example.com/v4"), getConfig, Sheets).isLeft shouldBe true
      val noProvider = GoogleSheetsRequestGuard.check(connector(config = """{"authType":"oauth2"}"""), getConfig, Sheets)
      noProvider shouldBe Left("This connector's OAuth provider is not supported")
      GoogleSheetsRequestGuard.check(connector(config = """{"authType":"oauth2","oauthProvider":"github"}"""), getConfig, Sheets).isLeft shouldBe true
    }

    "not apply to a connector that is not oauth2" in {
      GoogleSheetsRequestGuard.check(connector(config = """{"authType":"bearer"}""", baseUrl = "x"), getConfig.copy(method = "POST"), Sheets) shouldBe Right(())
    }
  }

  "RestRequestComposer.composeRequest" should {
    "send an oauth2 credential as a Bearer header" in {
      val request = RestRequestComposer.composeRequest(getConfig, connector(), "tok-123", Sheets).toOption.get
      request.method shouldBe HttpMethods.GET
      request.header[Authorization].map(_.credentials.token()) shouldBe Some("tok-123")
    }

    "run the guard again for an oauth2 shape, even when the caller skipped the resolver" in {
      RestRequestComposer.composeRequest(getConfig.copy(method = "POST"), connector(), "tok-123", Sheets).isLeft shouldBe true
      RestRequestComposer.composeRequest(getConfig, connector(baseUrl = "https://evil.example.com/v4"), "tok-123", Sheets).isLeft shouldBe true
    }
  }

  // ---- 5.5 row shape ----------------------------------------------------------------------------------------------------

  private def shaped(values: String): Either[String, Vector[JsValue]] =
    RestRootSelector.rows(s"""{"values":$values}""".parseJson, Some("values"), Some(RowShape.HeaderRow))

  private def obj(fields: (String, JsValue)*): JsValue = JsObject(fields: _*)

  "the header_row row shape" should {
    "turn a short row's missing trailing cell into null and ignore a cell past the last column" in {
      shaped("""[["name","qty"],["a",1],["b"],["c",3,"extra"]]""") shouldBe Right(
        Vector(obj("name" -> JsString("a"), "qty" -> JsNumber(1)), obj("name" -> JsString("b"), "qty" -> JsNull), obj("name" -> JsString("c"), "qty" -> JsNumber(3)))
      )
    }

    "yield zero rows for an empty array, a header with no rows and a header with no cells" in {
      shaped("[]") shouldBe Right(Vector.empty)
      shaped("""[["a","b"]]""") shouldBe Right(Vector.empty)
      shaped("""[[]]""") shouldBe Right(Vector.empty)
    }

    "yield zero rows when the last selector segment is absent from an object (Google omits values for an empty range)" in {
      RestRootSelector.rows("""{"range":"A1:C3"}""".parseJson, Some("values"), Some(RowShape.HeaderRow)) shouldBe Right(Vector.empty)
    }

    "still fail for a missing intermediate segment or a non-object" in {
      RestRootSelector.rows("""{"x":1}""".parseJson, Some("a.values"), Some(RowShape.HeaderRow)).isLeft shouldBe true
      RestRootSelector.rows("[1]".parseJson, Some("values"), Some(RowShape.HeaderRow)).isLeft shouldBe true
    }

    "keep the selector error for a missing segment when no row shape is set" in {
      RestRootSelector.rows("""{"range":"A1"}""".parseJson, Some("values"), None).left.toOption.get should include("rootSelector 'values' not found")
    }

    "name numeric and boolean header cells by their plain text" in {
      shaped("""[[2023,2024],[1,2]]""") shouldBe Right(Vector(obj("2023" -> JsNumber(1), "2024" -> JsNumber(2))))
      shaped("""[[true,"x"],[1,2]]""") shouldBe Right(Vector(obj("true" -> JsNumber(1), "x" -> JsNumber(2))))
    }

    "render a numeric header with toPlainString, never as 1E+3" in {
      shaped("""[[1E+3,2.50],[1,2]]""") shouldBe Right(Vector(obj("1000" -> JsNumber(1), "2.50" -> JsNumber(2))))
    }

    "trim a string header cell" in {
      shaped("""[["  id ","name"],[1,"a"]]""") shouldBe Right(Vector(obj("id" -> JsNumber(1), "name" -> JsString("a"))))
    }

    "fail with a message naming the problem for a duplicate, blank or null header cell and for an array or object cell" in {
      shaped("""[["id","id"],[1,2]]""") shouldBe Left("The header cells 1 and 2 have the same name. Each column needs its own name")
      // A name used three times reports its first two places.
      shaped("""[["a","qty","b","qty","qty"],[1,2,3,4,5]]""") shouldBe Left("The header cells 2 and 4 have the same name. Each column needs its own name")
      shaped("""[["id",""],[1,2]]""").isLeft shouldBe true
      shaped("""[["id","  "],[1,2]]""").isLeft shouldBe true
      shaped("""[["id",null],[1,2]]""").isLeft shouldBe true
      shaped("""[["id",["x"]],[1,2]]""").isLeft shouldBe true
      shaped("""[["id",{"a":1}],[1,2]]""").isLeft shouldBe true
    }

    "fail for a body that is not an array of arrays" in {
      shaped("""{"a":1}""").isLeft shouldBe true
      shaped(""""text"""").isLeft shouldBe true
      shaped("""[["id"],"notarow"]""").isLeft shouldBe true
    }

    "leave a source without a row shape reading exactly as before" in {
      RestRootSelector.rows("""{"values":[["a","b"],[1,2]]}""".parseJson, Some("values"), None) shouldBe
        Right(Vector("""["a","b"]""".parseJson, """[1,2]""".parseJson))
      RestRootSelector.rows("""[{"id":1}]""".parseJson, None) shouldBe Right(Vector("""{"id":1}""".parseJson))
    }
  }

  "the rowShape config field" should {
    val base = RestApiConfigPayload(connectorId = Some("c1"), endpoint = Some("/x"), rowShape = Some("header_row"))

    "be accepted on write and read back from the domain config" in {
      val config = RestApiConfigPayload.toDomain(base).toOption.get
      config.rowShape shouldBe Some(RowShape.HeaderRow)
      RestApiConfigPayload.fromDomain(config).rowShape shouldBe Some("header_row")
    }

    "refuse an unknown value and rowShape together with pagination" in {
      RestApiConfigPayload.toDomain(base.copy(rowShape = Some("grid"))).left.toOption.get should include("rowShape")
      val paged = base.copy(pagination = Some("""{"style":"page","pageSizeParam":"size","pageSize":4}""".parseJson))
      RestApiConfigPayload.toDomain(paged).left.toOption.get should include("pagination")
    }

    "survive a rowCap-only edit (payload round trip) and a stored read" in {
      val config = RestApiConfigPayload.toDomain(base).toOption.get
      val edited = RestApiConfigPayload.toDomain(RestApiConfigPayload.fromDomain(config).copy(rowCap = Some(JsNumber(50)))).toOption.get
      edited.rowShape shouldBe Some(RowShape.HeaderRow)
      edited.rowCap shouldBe Some(50)
      DataSourceConfigCodec.decodeRest(DataSourceConfigCodec.encodeRest(edited)).toOption.get.rowShape shouldBe Some(RowShape.HeaderRow)
    }

    "decode a stored config that has no rowShape, and one with an unknown value, without failing" in {
      DataSourceConfigCodec.decodeRest("""{"connectorId":"c1","endpoint":"/x"}""").toOption.get.rowShape shouldBe None
      DataSourceConfigCodec.decodeRest("""{"connectorId":"c1","endpoint":"/x","rowShape":"grid"}""").isRight shouldBe true
    }
  }

  // ---- 5.6 source normalisation -------------------------------------------------------------------------------------------

  private def params(id: String = "1AbC-d_9", tab: String = "Q1 Sales", range: String = "A1:C10") =
    getConfig.copy(endpoint = "/ignored", method = "POST", body = Some("{}"), parameters = Map("spreadsheetId" -> id, "tab" -> tab, "range" -> range))

  "GoogleSheetsSourceConfig" should {
    "recognise a Sheets connector by its auth shape only" in {
      GoogleSheetsSourceConfig.isSheetsConnector(connector()) shouldBe true
      GoogleSheetsSourceConfig.isSheetsConnector(connector(config = """{"authType":"bearer"}""")) shouldBe false
    }

    "derive the request: path, query, method, no body, root selector, row shape, no paging" in {
      val n = GoogleSheetsSourceConfig.normalize(params(), connector()).toOption.get
      n.endpoint shouldBe "/spreadsheets/1AbC-d_9/values/'Q1%20Sales'!A1:C10"
      n.queryParams.pairs shouldBe Vector("majorDimension" -> "ROWS", "valueRenderOption" -> "UNFORMATTED_VALUE", "dateTimeRenderOption" -> "FORMATTED_STRING")
      n.method shouldBe "GET"
      n.body shouldBe None
      n.rootSelector shouldBe Some("values")
      n.rowShape shouldBe Some(RowShape.HeaderRow)
      n.pagination shouldBe None
      n.rateLimit shouldBe None
    }

    "double a quote in the tab and percent-encode a slash or a template brace" in {
      GoogleSheetsSourceConfig.normalize(params(tab = "Bob's"), connector()).toOption.get.endpoint should include("'Bob''s'!A1:C10")
      GoogleSheetsSourceConfig.normalize(params(tab = "a/b"), connector()).toOption.get.endpoint should include("a%2Fb")
      val braces = GoogleSheetsSourceConfig.normalize(params(tab = "{{x}}"), connector()).toOption.get.endpoint
      braces should not include "{{"
      TemplateInterpolator.resolveEndpoint(braces, Map.empty).isRight shouldBe true
    }

    "name the parameter in a refusal" in {
      GoogleSheetsSourceConfig.normalize(params(id = "a/b"), connector()).left.toOption.get should include("spreadsheetId")
      GoogleSheetsSourceConfig.normalize(params(id = ""), connector()).left.toOption.get should include("spreadsheetId")
      GoogleSheetsSourceConfig.normalize(params(tab = " "), connector()).left.toOption.get should include("tab")
      GoogleSheetsSourceConfig.normalize(params(range = ""), connector()).left.toOption.get should include("range")
    }

    "leave a config on a connector that is not Sheets untouched" in {
      GoogleSheetsSourceConfig.normalize(params(id = "a/b"), connector(config = """{"authType":"none"}""")) shouldBe Right(params(id = "a/b"))
    }
  }

  // ---- 5.3 token error mapping --------------------------------------------------------------------------------------------

  private def adapterFor(answer: Either[GoogleSheetsTokenError, String]) = {
    val provider = new GoogleSheetsTokenProvider(null, null, null, null) {
      override def accessTokenFor(userId: UserId): Future[Either[GoogleSheetsTokenError, String]] = Future.successful(answer)
    }
    new GoogleSheetsConnectorTokenSource(provider)
  }

  private def token(answer: Either[GoogleSheetsTokenError, String], providerName: String = "google_sheets") =
    Await.result(adapterFor(answer).accessTokenFor(Owner, providerName), 5.seconds)

  "GoogleSheetsConnectorTokenSource" should {
    "hand out the provider's token" in {
      token(Right("tok-1")) shouldBe Right("tok-1")
    }

    "curate each token error" in {
      token(Left(GoogleSheetsTokenError.NotConnected)) shouldBe Left(GoogleSheetsMessages.NotConnected)
      token(Left(GoogleSheetsTokenError.ReauthorizationRequired)) shouldBe Left(GoogleSheetsMessages.Reconnect)
      token(Left(GoogleSheetsTokenError.Unavailable)) shouldBe Left(GoogleSheetsMessages.Unavailable)
    }

    "refuse a provider it does not serve without asking for a token" in {
      token(Right("tok-1"), providerName = "github").isLeft shouldBe true
    }
  }
}
