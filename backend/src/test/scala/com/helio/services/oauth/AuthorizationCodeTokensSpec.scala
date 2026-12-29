package com.helio.services.oauth

import com.helio.domain.connectors.{AuthorizationCodeSettings, ConnectorAuthShape, IssuedToken, OAuthTokenMessages, SignInRefusal}
import com.helio.domain.model.{AuthenticatedUser, Connector, ConnectorId, UserId}
import com.helio.testsupport.{ConnectorSignInApiHarness, FakeOAuthServers}
import org.apache.pekko.http.scaladsl.model.{HttpMethods, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Route
import slick.jdbc.PostgresProfile.api._
import spray.json._

import scala.concurrent.Future
import scala.concurrent.duration._

/** HEL-2275 D3 and D6: the token source over a real database and a fake provider whose refresh tokens work once: renewal, one renewal at a
 *  time across instances, a lost reply, and what an API's 401 leads to. */
class AuthorizationCodeTokensSpec extends ConnectorSignInApiHarness {

  private lazy val routes: Route = newRoutes()
  private lazy val owner         = UserId(userA)

  /** A second instance of the backend: its own token source over the same database. */
  private lazy val other = new AuthorizationCodeTokens(connectors.oauthGrants, connectors, tokenClient)

  private def signedIn(): String = {
    provider.install()
    val id = signInConnector()
    signIn(routes, id) shouldBe "signed_in"
    id
  }

  private def row(id: String): Connector = await(connectors.findByIdOwned(ConnectorId(id), AuthenticatedUser(owner))).get

  private def settingsOf(connector: Connector): AuthorizationCodeSettings = ConnectorAuthShape.parse(connector.config).authorizationCode.get

  private def token(connector: Connector, source: AuthorizationCodeTokens = signInTokensSource): Future[Either[String, IssuedToken]] =
    source.token(connector, settingsOf(connector), () => Future.successful(Right(Secret)))

  private def read(id: String, source: AuthorizationCodeTokens = signInTokensSource): Either[String, IssuedToken] =
    await(token(row(id), source))

  /** One read on each instance, both started before either is awaited. */
  private def together(connector: Connector): Seq[Either[String, IssuedToken]] = {
    val first  = token(connector)
    val second = token(connector, other)
    Seq(await(first), await(second))
  }

  private def set(id: String, assignments: String): Unit = {
    await(db.run(sqlu"UPDATE connector_oauth_grants SET #$assignments WHERE connector_id = $id::uuid"))
    ()
  }

  private def due(id: String): Unit = set(id, "renew_at = now() - interval '1 second'")

  private def column(id: String, expression: String): String =
    await(db.run(sql"SELECT (#$expression)::text FROM connector_oauth_grants WHERE connector_id = $id::uuid".as[String].head))

  private def tokenRows: Int =
    await(db.run(sql"SELECT count(*)::int FROM connector_credentials WHERE name LIKE 'connector-oauth:%'".as[Int].head))

  "a sign-in token" should {

    "be used as stored until it is due, then renewed with the single-use refresh token, old rows deleted" in {
      val id     = signedIn()
      val rows   = tokenRows
      val stored = read(id).toOption.get
      stored.value shouldBe "access-2"
      stored.fromCache shouldBe true
      provider.refreshes.get shouldBe 0
      due(id)
      val renewed = read(id).toOption.get
      renewed.value shouldBe "access-3"
      renewed.fromCache shouldBe false
      provider.refreshes.get shouldBe 1
      tokenRows shouldBe rows
      due(id)
      read(id).toOption.get.value shouldBe "access-4"
    }

    "be due the longest read before it expires, or at half a short life" in {
      AuthorizationCodeTokens.timesOf(Some(1.hour), Duration.Zero).renewInSeconds shouldBe Some(3420.0)
      AuthorizationCodeTokens.timesOf(Some(100.seconds), Duration.Zero).renewInSeconds shouldBe Some(50.0)
      AuthorizationCodeTokens.timesOf(None, Duration.Zero).renewInSeconds shouldBe None
    }

    "be renewed once when two instances find it due together" in {
      val id = signedIn()
      due(id)
      provider.delay.set(600.millis)
      together(row(id)).map(_.toOption.get.value).distinct shouldBe Seq("access-3")
      provider.refreshes.get shouldBe 1
    }

    "fail a waiting read without a second request when the renewal waited on fails" in {
      val id = signedIn()
      due(id)
      provider.refreshOverride.set(Some(FakeOAuthServers.json("{}", 503)))
      provider.onRefresh.set(() => Thread.sleep(700))
      together(row(id)) shouldBe Seq.fill(2)(Left(OAuthTokenMessages.Unavailable))
      provider.refreshes.get shouldBe 1
    }

    "take over a lease whose holder stopped" in {
      val id = signedIn()
      due(id)
      set(id, "refresh_lease_id = gen_random_uuid(), refresh_lease_until = now() + interval '1 second'")
      read(id).toOption.get.value shouldBe "access-3"
      provider.refreshes.get shouldBe 1
    }

    "keep the old refresh token when the reply names none" in {
      val id = signedIn()
      provider.rotatesRefresh.set(false)
      due(id)
      read(id).isRight shouldBe true
      due(id)
      read(id).isRight shouldBe true
      provider.refreshes.get shouldBe 2
    }

    "after a lost reply, ask to sign in again once the provider says the refresh token is used, and ask no more" in {
      val id   = signedIn()
      val rows = tokenRows - 2
      due(id)
      provider.loseReplies.set(1)
      read(id) shouldBe Left(OAuthTokenMessages.Unavailable)
      read(id) shouldBe Left(OAuthTokenMessages.SignInLost)
      read(id) shouldBe Left(OAuthTokenMessages.SignInLost)
      provider.refreshes.get shouldBe 2
      tokenRows shouldBe rows
      signInOf(routes, id).fields("reason").toString shouldBe "\"ended\""
    }

    "keep the sign-in through a refused client, a refused scope and an unavailable token URL" in {
      val id = signedIn()
      due(id)
      Seq(
        FakeOAuthServers.json("""{"error":"invalid_client"}""", 401)     -> OAuthTokenMessages.Refused,
        FakeOAuthServers.json("""{"error":"invalid_scope"}""", 400)      -> OAuthTokenMessages.ScopeRefused,
        FakeOAuthServers.json("""{"error":"unauthorized_client"}""", 400) -> OAuthTokenMessages.ClientNotAllowed,
        FakeOAuthServers.json("{}", 429)                                 -> OAuthTokenMessages.Unavailable
      ).foreach { case (reply, message) =>
        provider.refreshOverride.set(Some(reply))
        read(id) shouldBe Left(message)
      }
      provider.refreshOverride.set(None)
      read(id).toOption.get.value shouldBe "access-3"
    }

    "without a refresh token, be used until it expires and then ask to sign in, calling nobody" in {
      provider.install()
      provider.issuesRefresh.set(false)
      val id = signInConnector()
      signIn(routes, id) shouldBe "signed_in"
      due(id)
      read(id).toOption.get.value shouldBe "access-2"
      set(id, "expires_at = now() - interval '1 second'")
      read(id) shouldBe Left(OAuthTokenMessages.SignInLost)
      signInOf(routes, id).fields("reason").toString shouldBe "\"ended\""
      provider.refreshes.get shouldBe 0
    }

    "with no known lifetime, never be renewed by time" in {
      provider.install()
      provider.lifetime.set(None)
      val id = signInConnector()
      signIn(routes, id) shouldBe "signed_in"
      column(id, "renew_at IS NULL AND expires_at IS NULL") shouldBe "true"
      read(id).isRight shouldBe true
      provider.refreshes.get shouldBe 0
    }

    "send nothing when the Connector's row no longer is what the sign-in was made for" in {
      val id    = signedIn()
      val stale = row(id)
      await(db.run(sqlu"""UPDATE connectors SET config = jsonb_set(config, '{authorizationCode,clientId}', '"moved"') WHERE id = $id::uuid"""))
      // The row in hand predates the change: a re-key happened meanwhile.
      await(token(row(id).copy(config = stale.config.replace("client id:1", "earlier")))) shouldBe Left(OAuthTokenMessages.ChangedWhileRead)
      // The row in hand is the stored one: the grant is from other settings.
      read(id) shouldBe Left(OAuthTokenMessages.SignInLost)
      signInOf(routes, id).fields("state").toString shouldBe "\"needs_sign_in\""
      provider.refreshes.get shouldBe 0
    }
  }

  "a 401 from the API" should {

    def refuse(id: String, held: IssuedToken, repeated: Boolean = false): SignInRefusal =
      await(signInTokensSource.refused(row(id), held, repeated))

    def state(id: String): String = column(id, "concat_ws(',', refused_at IS NOT NULL, refusal_renewed_at IS NOT NULL, renew_at <= now())")

    val again = SignInRefusal(repeat = true, Some(OAuthTokenMessages.RefusedByApi))
    val kept  = SignInRefusal(repeat = false, Some(OAuthTokenMessages.RefusedByApi))

    "keep a token this read renewed, or the repeat's own, and record the refusal" in {
      val id = signedIn()
      refuse(id, read(id).toOption.get.copy(fromCache = false)) shouldBe kept
      state(id) shouldBe "t,f,f"
      set(id, "refused_at = NULL")
      refuse(id, read(id).toOption.get, repeated = true) shouldBe kept
      state(id) shouldBe "t,f,f"
    }

    "repeat without writing when someone renewed the token already, or its renewal is due" in {
      val id  = signedIn()
      val old = read(id).toOption.get
      due(id)
      refuse(id, old) shouldBe again
      state(id) shouldBe "f,f,t"
      read(id).isRight shouldBe true
      refuse(id, old) shouldBe again
      state(id) shouldBe "f,f,f"
    }

    "expire the token once in ten minutes, then keep it and record the refusal" in {
      val id = signedIn()
      refuse(id, read(id).toOption.get) shouldBe again
      state(id) shouldBe "f,t,t"
      val renewed = read(id).toOption.get
      // As a fresh read of the renewed token sees it.
      refuse(id, renewed.copy(fromCache = true)) shouldBe kept
      state(id) shouldBe "t,t,f"
      set(id, "refusal_renewed_at = now() - interval '11 minutes'")
      refuse(id, renewed.copy(fromCache = true)) shouldBe again
    }

    "renew once for two reads refused together on two instances, the second refused while the renewal is still owed" in {
      val id   = signedIn()
      val held = read(id).toOption.get
      refuse(id, held) shouldBe again
      await(other.refused(row(id), held, repeated = false)) shouldBe again
      state(id) shouldBe "f,t,t"
      together(row(id)).map(_.toOption.get.value).distinct shouldBe Seq("access-3")
      provider.refreshes.get shouldBe 1
    }

    "write nothing and name the cause when the sign-in is gone or has ended" in {
      val id   = signedIn()
      val held = read(id).toOption.get
      set(id, "access_credential_id = NULL, refresh_credential_id = NULL")
      refuse(id, held) shouldBe SignInRefusal(repeat = false, Some(OAuthTokenMessages.SignInLost))
      call(routes, HttpMethods.DELETE, s"/api/connectors/$id/oauth")
      refuse(id, held) shouldBe SignInRefusal(repeat = false, Some(OAuthTokenMessages.NotSignedIn))
    }

    "keep a token that cannot be renewed, and clear the record when a read succeeds with it" in {
      provider.install()
      provider.issuesRefresh.set(false)
      val id = signInConnector()
      signIn(routes, id) shouldBe "signed_in"
      refuse(id, read(id).toOption.get) shouldBe kept
      signInOf(routes, id).fields("reason").toString shouldBe "\"refused\""
      val later = read(id).toOption.get
      later.wasRefused shouldBe true
      await(signInTokensSource.succeeded(row(id), later))
      signInOf(routes, id).fields("state").toString shouldBe "\"signed_in\""
    }
  }

  "a renewal that is running" should {

    Seq[(String, String => Unit)](
      "disconnected" -> (id => { call(routes, HttpMethods.DELETE, s"/api/connectors/$id/oauth"); () }),
      "deleted"      -> (id => { call(routes, HttpMethods.DELETE, s"/api/connectors/$id"); () }),
      "re-keyed to another client" -> (id => {
        val block = acConfig(provider.authorizationUrl, fakes.tokenUrl, "clientId" -> JsString("another client")).fields("authorizationCode")
        call(newRoutes(signIn = fakeAddressSettings), HttpMethods.PUT, s"/api/connectors/$id/credential", Some(JsObject(
          "credential" -> JsString(Secret), "expectedBaseUrl" -> JsString(fakes.apiBase), "authorizationCode" -> block)))
          .status shouldBe StatusCodes.OK
        ()
      })
    ).foreach { case (label, end) =>
      s"leave no grant, state or token row when the Connector is $label meanwhile" in {
        val id        = signedIn()
        val connector = row(id)
        val rows      = tokenRows - 2
        due(id)
        provider.onRefresh.set(() => end(id))
        await(token(connector)).isLeft shouldBe true
        tokenRows shouldBe rows
        await(db.run(sql"SELECT count(*)::int FROM connector_oauth_grants WHERE connector_id = $id::uuid".as[Int].head)) shouldBe 0
      }
    }

    Seq[(String, () => Unit)](
      "answered with new tokens"  -> (() => ()),
      "answered that it is spent" -> (() => provider.refreshOverride.set(Some(FakeOAuthServers.json("""{"error":"invalid_grant"}""", 400))))
    ).foreach { case (label, answer) =>
      s"leave a newer sign-in alone when the old renewal is $label" in {
        val id        = signedIn()
        val connector = row(id)
        due(id)
        provider.onRefresh.set { () =>
          provider.onRefresh.set(() => ())
          signIn(routes, id) shouldBe "signed_in"
          answer()
        }
        val answered = await(token(connector)).toOption.get.value
        answered shouldBe read(id).toOption.get.value
        answered shouldBe provider.issuedAccess(1)
        signInOf(routes, id).fields("state").toString shouldBe "\"signed_in\""
      }
    }

    "leave nothing behind when a delete and the renewal's store queue for the grant row together" in {
      val id        = signedIn()
      val connector = row(id)
      val rows      = tokenRows - 2
      due(id)
      def waiting: Int = await(db.run(sql"SELECT count(*)::int FROM pg_locks WHERE NOT granted".as[Int].head))
      def until(n: Int): Unit = {
        val end = 10.seconds.fromNow
        while (waiting < n && end.hasTimeLeft()) Thread.sleep(20)
        waiting should be >= n
      }
      val holder = db.source.createConnection()
      try {
        holder.setAutoCommit(false)
        var renewal: Future[Either[String, IssuedToken]] = null
        var deletion: Future[_]                          = null
        // The holder takes the grant row only once the lease is claimed, so that the store is what queues.
        provider.onRefresh.set { () =>
          val s = holder.createStatement()
          try s.executeQuery(s"SELECT 1 FROM connector_oauth_grants WHERE connector_id = '$id' FOR UPDATE") finally s.close()
          ()
        }
        renewal = token(connector)
        until(1)
        deletion = connectors.delete(ConnectorId(id), AuthenticatedUser(owner))
        until(2)
        holder.commit()
        await(renewal)
        await(deletion)
      } finally holder.close()
      tokenRows shouldBe rows
    }

    "go with the user who is deleted" in {
      provider.install()
      val id = signInConnector(userC)
      signIn(routes, id, userC) shouldBe "signed_in"
      startSignIn(routes, id, userC)
      await(db.run(sqlu"DELETE FROM users WHERE id = $userC::uuid"))
      for (table <- Seq("connector_oauth_grants", "connector_oauth_states", "connector_credentials"))
        await(db.run(sql"SELECT count(*)::int FROM #$table WHERE user_id = $userC::uuid".as[Int].head)) shouldBe 0
    }
  }
}
