package com.helio.api

import com.helio.api.http.SessionCookies
import com.helio.testsupport.{ConnectorSignInApiHarness, FakeOAuthServers}
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers.{Cookie, Host, Location, `Cache-Control`}
import org.apache.pekko.http.scaladsl.server.Route
import slick.jdbc.PostgresProfile.api._
import spray.json._

import scala.concurrent.Future

/** HEL-2275 D1, D2, D4, D8 to D10 over the assembled routes: the settings, the redirect address, signing in and the attacks on it. */
class ConnectorSignInApiSpec extends ConnectorSignInApiHarness {

  private lazy val routes: Route = newRoutes()

  private val Callback      = "https://api.helio.test/api/connectors/oauth/callback"
  private val Authorization = "https://auth.example.test/authorize?access_type=offline"
  private val Token         = "https://token.example.test/oauth/token"

  private def createBody(config: JsObject, baseUrl: String = "https://api.example.test", credential: String = Secret): JsObject = JsObject(
    "name" -> JsString("provider"), "kind" -> JsString("rest_api"), "baseUrl" -> JsString(baseUrl),
    "config" -> config, "credential" -> JsString(credential))

  private def create(config: JsObject, credential: String = Secret): Reply =
    call(routes, HttpMethods.POST, "/api/connectors", Some(createBody(config, credential = credential)))

  private def sql(query: String): String = await(db.run(sql"#$query".as[String].head))

  private def states(id: String): Int = sql(s"SELECT count(*)::text FROM connector_oauth_states WHERE connector_id = '$id'").toInt
  private def grants(id: String): Int = sql(s"SELECT count(*)::text FROM connector_oauth_grants WHERE connector_id = '$id'").toInt
  /** Token rows of every Connector: a case compares it with what it was before it signed in. */
  private def tokenRows: Int = sql("SELECT count(*)::text FROM connector_credentials WHERE name LIKE 'connector-oauth:%'").toInt

  "a sign-in Connector" should {

    "be created, needing a sign-in, with the secret in no answer" in {
      provider.install()
      val created = create(acConfig(Authorization, Token))
      withClue(created.text)(created.status shouldBe StatusCodes.Created)
      created.field("signIn").asJsObject.fields("state") shouldBe JsString("needs_sign_in")
      created.text should include(Authorization)
      secretForms().foreach(created.text should not include _)
    }

    val refused: Seq[(String, JsObject, String)] = Seq(
      ("an http authorization URL", acConfig("http://auth.example.test/authorize", Token), "authorizationUrl"),
      ("a fragment", acConfig("https://auth.example.test/authorize#x", Token), "authorizationUrl"),
      ("user info", acConfig("https://u@auth.example.test/authorize", Token), "authorizationUrl"),
      ("redirect_uri in the query", acConfig("https://auth.example.test/a?redirect_uri=https://x", Token), "redirect_uri"),
      ("an encoded reserved name", acConfig("https://auth.example.test/a?redirect%5Furi=x", Token), "redirect_uri"),
      ("a reserved name in capitals", acConfig("https://auth.example.test/a?State=x", Token), "State"),
      ("an unknown key", acConfig(Authorization, Token, "clientSecret" -> JsString("x")), "config.authorizationCode.clientSecret"),
      ("no token URL", acConfig(Authorization, ""), "tokenUrl")
    )

    refused.foreach { case (label, config, named) =>
      s"refuse $label" in {
        provider.install()
        val reply = create(config)
        withClue(reply.text)(reply.status shouldBe StatusCodes.BadRequest)
        reply.message should include(named)
      }
    }

    "answer the redirect address from the server's settings, to a session and to an access token" in {
      call(routes, HttpMethods.GET, "/api/connectors/oauth/redirect-address").string("redirectAddress") shouldBe Callback
      asAgent(routes, HttpMethods.GET, "/api/connectors/oauth/redirect-address").string("redirectAddress") shouldBe Callback
    }
  }

  "start" should {

    "build the authorization URL with the stored query, a state, PKCE and the configured redirect address, whatever Host says" in {
      provider.install()
      val id = signInConnector()
      val request = asUser(userA, HttpMethods.POST, s"/api/connectors/$id/oauth/start").addHeader(Host("evil.example"))
      val url = request ~> routes ~> check {
        status shouldBe StatusCodes.OK
        Uri(responseAs[String].parseJson.asJsObject.fields("authorizationUrl").asInstanceOf[JsString].value)
      }
      val query = url.query().toMap
      url.authority.host.address shouldBe "auth.fake.test"
      query("prompt") shouldBe "consent"
      query("response_type") shouldBe "code"
      query("client_id") shouldBe ClientId
      query("redirect_uri") shouldBe Callback
      query("scope") shouldBe "read"
      query("code_challenge_method") shouldBe "S256"
      query("code_challenge") should have length 43
      query("state") should not be empty
    }

    "refuse an access token, another user, another auth type and a pending Connector, and write no state" in {
      provider.install()
      val id     = signInConnector()
      val path   = s"/api/connectors/$id/oauth/start"
      val agent  = asAgent(routes, HttpMethods.POST, path)
      agent.status shouldBe StatusCodes.Forbidden
      agent.string("code") shouldBe "SESSION_REQUIRED"
      call(routes, HttpMethods.POST, path, user = userB).status shouldBe StatusCodes.NotFound
      call(routes, HttpMethods.POST, s"/api/connectors/${fakeConnector()}/oauth/start").status shouldBe StatusCodes.BadRequest
      states(id) shouldBe 0
    }
  }

  "a sign-in" should {

    "not start from a stored authorization URL that is not https" in {
      provider.install()
      val id = signInConnector()
      await(db.run(sqlu"""UPDATE connectors SET config = jsonb_set(config, '{authorizationCode,authorizationUrl}', '"http://auth.fake.test/a"')
                          WHERE id = $id::uuid"""))
      call(routes, HttpMethods.POST, s"/api/connectors/$id/oauth/start").status shouldBe StatusCodes.BadRequest
      states(id) shouldBe 0
    }

    "send the code only to the token URL of the Connector its state names" in {
      provider.install()
      val first = signInConnector()
      val other = signInConnector()
      await(db.run(sqlu"""UPDATE connectors SET config = jsonb_set(config, '{authorizationCode,tokenUrl}',
                          to_jsonb((config #>> '{authorizationCode,tokenUrl}') || '/other')) WHERE id = $other::uuid"""))
      val state     = provider.authorize(startSignIn(routes, first))._2
      val otherCode = provider.authorize(startSignIn(routes, other))._1
      callback(routes, Seq("code" -> otherCode, "state" -> state)) shouldBe "exchange_failed"
      fakes.tokenRequests.map(_.path) shouldBe Vector("/oauth/token")
      grants(other) shouldBe 0
    }
  }

  "the callback" should {

    "store the sign-in once, and answer a reused state with invalid_state" in {
      provider.install()
      val id            = signInConnector()
      val (code, state) = provider.authorize(startSignIn(routes, id))
      callback(routes, Seq("code" -> code, "state" -> state)) shouldBe "signed_in"
      signInOf(routes, id).fields("state") shouldBe JsString("signed_in")
      callback(routes, Seq("code" -> code, "state" -> state)) shouldBe "invalid_state"
      provider.exchanges.get shouldBe 1
    }

    "answer no-store and no-referrer and redirect only to the app" in {
      provider.install()
      val id            = signInConnector()
      val (code, state) = provider.authorize(startSignIn(routes, id))
      val uri           = Uri("/api/connectors/oauth/callback").withQuery(Uri.Query("code" -> code, "state" -> state))
      HttpRequest(HttpMethods.GET, uri).addHeader(Cookie(SessionCookies.Name -> tokenOf(userA))) ~> routes ~> check {
        status shouldBe StatusCodes.Found
        header[Location].get.uri.toString shouldBe "https://app.helio.test/connectors?signIn=signed_in"
        header[`Cache-Control`].map(_.value) shouldBe Some("no-store")
        headers.find(_.lowercaseName == "referrer-policy").map(_.value) shouldBe Some("no-referrer")
      }
    }

    "leave a state alone for another user's browser, and for no session" in {
      provider.install()
      val id            = signInConnector()
      val (code, state) = provider.authorize(startSignIn(routes, id))
      // Login fixation, both ways: a victim follows an attacker's link, and an attacker plays a victim's state.
      callback(routes, Seq("code" -> code, "state" -> state), Some(userB)) shouldBe "invalid_state"
      callback(routes, Seq("code" -> code, "state" -> state), None) shouldBe "signed_out"
      provider.exchanges.get shouldBe 0
      callback(routes, Seq("code" -> code, "state" -> state), Some(userA)) shouldBe "signed_in"
    }

    "refuse an expired state and an unknown one" in {
      provider.install()
      val id            = signInConnector()
      val (code, state) = provider.authorize(startSignIn(routes, id))
      await(db.run(sqlu"UPDATE connector_oauth_states SET expires_at = now() - interval '1 second'"))
      callback(routes, Seq("code" -> code, "state" -> state)) shouldBe "invalid_state"
      callback(routes, Seq("code" -> code, "state" -> "nope")) shouldBe "invalid_state"
      callback(routes, Seq("code" -> code)) shouldBe "invalid_state"
      provider.exchanges.get shouldBe 0
    }

    "answer a declined consent, a provider error and a refused client with fixed statuses" in {
      provider.install()
      val id = signInConnector()
      def state = provider.authorize(startSignIn(routes, id))._2
      callback(routes, Seq("error" -> "access_denied", "state" -> state)) shouldBe "access_denied"
      callback(routes, Seq("error" -> "<script>", "state" -> state)) shouldBe "exchange_failed"
      fakes.tokenReply.set((_, _) => Future.successful(FakeOAuthServers.json("""{"error":"invalid_client"}""", 401)))
      callback(routes, Seq("code" -> "c", "state" -> state)) shouldBe "client_refused"
    }

    "refuse a state whose Connector settings changed since start" in {
      provider.install()
      val id            = signInConnector()
      val (code, state) = provider.authorize(startSignIn(routes, id))
      await(db.run(
        sqlu"""UPDATE connectors SET config = jsonb_set(config, '{authorizationCode,clientId}', '"someone else"') WHERE id = $id::uuid"""))
      callback(routes, Seq("code" -> code, "state" -> state)) shouldBe "invalid_state"
      provider.exchanges.get shouldBe 0
    }
  }

  "a signed-in Connector" should {

    "read with the owner's token, and stop after disconnect with no row left" in {
      provider.install()
      val id = signInConnector()
      val tokensBefore = tokenRows
      signIn(routes, id) shouldBe "signed_in"
      val created = call(routes, HttpMethods.POST, "/api/sources", Some(sourceBody(id)))
      withClue(created.text)(created.json.fields.get("fetchError") shouldBe None)
      fakes.apiRequests.last.authorization shouldBe Some("Bearer access-2")
      call(routes, HttpMethods.DELETE, s"/api/connectors/$id/oauth").status shouldBe StatusCodes.NoContent
      grants(id) shouldBe 0
      states(id) shouldBe 0
      tokenRows shouldBe tokensBefore
      val test = call(routes, HttpMethods.POST, "/api/sources/test", Some(testBody(id)))
      test.string("error") shouldBe "This connector is not signed in. Its owner can sign in on the Connectors page"
    }

    "keep the sign-in for a new secret alone, and lose it with its tokens when the settings change" in {
      provider.install()
      val id = signInConnector()
      val tokensBefore = tokenRows
      signIn(routes, id) shouldBe "signed_in"
      val lenient = newRoutes(signIn = fakeAddressSettings)
      def rekey(more: (String, JsValue)*): Reply = call(lenient, HttpMethods.PUT, s"/api/connectors/$id/credential", Some(JsObject(
        Map[String, JsValue]("credential" -> JsString("another fake secret"), "expectedBaseUrl" -> JsString(fakes.apiBase)) ++ more)))
      val kept = rekey("expectedTokenUrl" -> JsString(fakes.tokenUrl))
      withClue(kept.text)(kept.status shouldBe StatusCodes.OK)
      signInOf(routes, id).fields("state") shouldBe JsString("signed_in")
      val changed = rekey("authorizationCode" ->
        acConfig(provider.authorizationUrl, fakes.tokenUrl, "clientId" -> JsString("another client")).fields("authorizationCode"))
      withClue(changed.text)(changed.status shouldBe StatusCodes.OK)
      signInOf(routes, id).fields("state") shouldBe JsString("needs_sign_in")
      grants(id) shouldBe 0
      tokenRows shouldBe tokensBefore
    }

    "lose the sign-in and its tokens when re-keyed to another base URL" in {
      provider.install()
      val id           = signInConnector()
      val tokensBefore = tokenRows
      signIn(routes, id) shouldBe "signed_in"
      val moved = call(newRoutes(signIn = fakeAddressSettings), HttpMethods.PUT, s"/api/connectors/$id/credential", Some(JsObject(
        "credential" -> JsString("another fake secret"), "baseUrl" -> JsString("http://other.fake.test"),
        "expectedTokenUrl" -> JsString(fakes.tokenUrl))))
      withClue(moved.text)(moved.status shouldBe StatusCodes.OK)
      grants(id) shouldBe 0
      tokenRows shouldBe tokensBefore
    }

    "leave no grant, state or token row when changed to no authentication" in {
      provider.install()
      val id           = signInConnector()
      val tokensBefore = tokenRows
      signIn(routes, id) shouldBe "signed_in"
      startSignIn(routes, id)
      val changed = call(routes, HttpMethods.PATCH, s"/api/connectors/$id",
        Some(JsObject("config" -> JsObject("authType" -> JsString("none")))))
      withClue(changed.text)(changed.status shouldBe StatusCodes.OK)
      grants(id) shouldBe 0
      states(id) shouldBe 0
      tokenRows shouldBe tokensBefore
    }

    "refuse a PATCH that moves an address, and a move by an access token" in {
      provider.install()
      val id = create(acConfig(Authorization, Token)).string("id")
      val moved = acConfig("https://other.example.test/authorize", Token)
      call(routes, HttpMethods.PATCH, s"/api/connectors/$id", Some(JsObject("config" -> moved))).status shouldBe StatusCodes.BadRequest
      val put = JsObject("credential" -> JsString("another fake secret"), "expectedBaseUrl" -> JsString("https://api.example.test"),
        "authorizationCode" -> moved.fields("authorizationCode"))
      asAgent(routes, HttpMethods.PUT, s"/api/connectors/$id/credential", Some(put)).status shouldBe StatusCodes.Forbidden
    }

    "leave no grant, state or token row when deleted" in {
      provider.install()
      val id = signInConnector()
      val tokensBefore = tokenRows
      signIn(routes, id) shouldBe "signed_in"
      startSignIn(routes, id)
      call(routes, HttpMethods.DELETE, s"/api/connectors/$id").status shouldBe StatusCodes.NoContent
      grants(id) shouldBe 0
      states(id) shouldBe 0
      tokenRows shouldBe tokensBefore
    }
  }

  "an agent" should {

    "prepare a sign-in Connector, and the person's lookup shows all three origins and the redirect address" in {
      provider.install()
      val body = JsObject("name" -> JsString("agent made"), "kind" -> JsString("rest_api"), "baseUrl" -> JsString("https://api.example.test"),
        "authType" -> JsString("oauth2_authorization_code"),
        "authorizationCode" -> acConfig(Authorization, Token).fields("authorizationCode"))
      val minted = asAgent(routes, HttpMethods.POST, "/api/connectors/pending", Some(body))
      withClue(minted.text)(minted.status shouldBe StatusCodes.OK)
      val lookup = call(routes, HttpMethods.POST, "/api/connectors/completion/lookup", Some(JsObject("token" -> minted.field("token"))))
      lookup.string("authorizationDestination") shouldBe "https://auth.example.test"
      lookup.string("destination") shouldBe "https://token.example.test"
      lookup.string("apiDestination") shouldBe "https://api.example.test"
      lookup.string("redirectAddress") shouldBe Callback
      lookup.string("clientId") shouldBe ClientId
    }
  }
}
