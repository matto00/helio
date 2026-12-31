package com.helio.api.routes.googlesheets

import com.helio.domain.model.UserId
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.googlesheets.{GoogleSheetsGrantRepository, GrantStoreOutcome}
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider, MasterKeyError, MasterKeyProvider, WrappedKey}
import com.helio.services.googlesheets.{GoogleSheetsScopes, GoogleSheetsTokenProvider, GoogleTokenGrant}
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.scalatest.BeforeAndAfterEach
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._

import java.security.SecureRandom
import java.util.Base64
import scala.concurrent.{Future, Promise}

/** HEL-492 task 5.8: whatever interleaving of refreshes, re-grants and disconnects, the only `google-sheets:*` credential rows
 *  a user has are the ones the grant row references, and none after a disconnect. */
class GoogleSheetsGrantConcurrencySpec extends AnyWordSpec with Matchers with GoogleSheetsGrantFixture with BeforeAndAfterEach {

  override def beforeEach(): Unit = cleanDb()

  private lazy val provider = new GoogleSheetsTokenProvider(grantRepo, credentialRepo, stub, clock)(typedSystem.executionContext)
  private val userA         = UserId("00000000-0000-0000-0000-0000000000aa")

  private def seedExpired(): Unit =
    await(grantRepo.storeGrant(userA, "refresh-1", "access-1", clock.now().minusSeconds(10), GoogleSheetsScopes.Readonly))

  /** Every credential row the user owns is referenced by the grant row, and the grant references no other row. */
  private def assertNoOrphans(connected: Boolean): Unit = {
    val referenced = await(ctx.withSystemContext(
      sql"""SELECT c.id::text FROM connector_credentials c
            WHERE c.user_id = ${userIdA}::uuid AND c.name LIKE 'google-sheets:%'
              AND NOT EXISTS (SELECT 1 FROM google_sheets_grants g WHERE g.refresh_credential_id = c.id OR g.access_credential_id = c.id)""".as[String]
    ))
    withClue("orphaned google-sheets credential rows: ") { referenced shouldBe empty }
    if (!connected) { credentialsCount() shouldBe 0; grantsCount() shouldBe 0 }
    else sheetsCredentialNames(userIdA).size should be <= 2
  }

  private def awaitRefreshCalls(n: Int): Unit = {
    val deadline = System.nanoTime() + 10L * 1000000000L
    while (stub.refreshCalls.size < n && System.nanoTime() < deadline) Thread.sleep(10)
    stub.refreshCalls.size shouldBe n
  }

  "Concurrent token replacement" should {

    "leave no orphan when two refreshes store at the same time" in {
      seedExpired()
      val gate = Promise[GoogleTokenGrant]()
      stub.onRefresh = _ => gate.future
      val f1 = provider.accessTokenFor(userA)
      val f2 = provider.accessTokenFor(userA)
      awaitRefreshCalls(2)
      gate.success(GoogleTokenGrant("access-new", Some("refresh-new"), 3600L, GoogleSheetsScopes.Readonly))
      await(f1).isRight shouldBe true
      await(f2).isRight shouldBe true
      assertNoOrphans(connected = true)
      credentialsCount() shouldBe 2
    }

    "write nothing when a re-grant wins against a refresh that started from the old refresh token" in {
      seedExpired()
      val gate = Promise[GoogleTokenGrant]()
      stub.onRefresh = _ => gate.future
      val refreshing = provider.accessTokenFor(userA)
      awaitRefreshCalls(1)
      await(grantRepo.storeGrant(userA, "refresh-regrant", "access-regrant", clock.now().plusSeconds(3600), GoogleSheetsScopes.Readonly))
      gate.success(GoogleTokenGrant("access-from-stale-refresh", None, 3600L, GoogleSheetsScopes.Readonly))
      await(refreshing) shouldBe Right("access-from-stale-refresh")
      assertNoOrphans(connected = true)
      credentialsCount() shouldBe 2
      val g = await(grantRepo.find(userA)).get
      await(credentialRepo.decryptForUse(g.refreshCredentialId, userA)) shouldBe Some("refresh-regrant")
      await(credentialRepo.decryptForUse(g.accessCredentialId.get, userA)) shouldBe Some("access-regrant")
    }

    "write nothing when a disconnect wins against a refresh" in {
      seedExpired()
      val gate = Promise[GoogleTokenGrant]()
      stub.onRefresh = _ => gate.future
      val refreshing = provider.accessTokenFor(userA)
      awaitRefreshCalls(1)
      await(grantRepo.remove(userA)) shouldBe true
      gate.success(GoogleTokenGrant("access-late", Some("refresh-late"), 3600L, GoogleSheetsScopes.Readonly))
      await(refreshing).isRight shouldBe true
      assertNoOrphans(connected = false)
    }

    "let exactly one of two simultaneous first grants win and leave only its rows" in {
      val results = await(Future.sequence(Seq(
        grantRepo.storeGrant(userA, "r-1", "a-1", clock.now().plusSeconds(3600), GoogleSheetsScopes.Readonly),
        grantRepo.storeGrant(userA, "r-2", "a-2", clock.now().plusSeconds(3600), GoogleSheetsScopes.Readonly)
      )))
      // A first grant races on the primary key; whichever loses rolls back whole. If the second saw the first's row it
      // replaced it instead, so both outcomes are legal; the invariant is what matters.
      results.foreach(_ should (be(GrantStoreOutcome.Stored) or be(GrantStoreOutcome.LostRace)))
      assertNoOrphans(connected = true)
      credentialsCount() shouldBe 2
    }

    "survive many unsynchronised refresh and re-grant races" in {
      for (i <- 1 to 8) {
        cleanDb()
        seedExpired()
        val rg = Future(await(grantRepo.storeGrant(userA, s"rr-$i", s"ra-$i", clock.now().plusSeconds(3600), GoogleSheetsScopes.Readonly)))(typedSystem.executionContext)
        val r1 = provider.accessTokenFor(userA)
        val r2 = provider.accessTokenFor(userA)
        await(Future.sequence(Seq(rg, r1, r2)))
        assertNoOrphans(connected = true)
      }
    }

    "leave nothing after disconnect" in {
      seedExpired()
      await(grantRepo.remove(userA)) shouldBe true
      assertNoOrphans(connected = false)
    }
  }

  // HEL-2331: a disconnect reads the grant, decrypts its refresh token and then removes it. A master key that reconnects while it decrypts
  // puts a new grant between the read and the removal.
  private val ownKey = {
    val bytes = new Array[Byte](32)
    new SecureRandom().nextBytes(bytes)
    new EnvMasterKeyProvider(Map("CONNECTOR_MASTER_KEY" -> Base64.getEncoder.encodeToString(bytes), "CONNECTOR_MASTER_KEY_ID" -> "hel2331-key"))
  }
  @volatile private var whileDecrypting: () => Unit = () => ()
  private val reconnectingBackend = new EncryptedSecretBackend(new MasterKeyProvider {
    def wrapDataKey(dataKey: Array[Byte]): Either[MasterKeyError, WrappedKey] = ownKey.wrapDataKey(dataKey)
    def unwrapDataKey(wrapped: WrappedKey): Either[MasterKeyError, Array[Byte]] = { whileDecrypting(); ownKey.unwrapDataKey(wrapped) }
  })
  private lazy val ownGrants = {
    val ec = typedSystem.executionContext
    new GoogleSheetsGrantRepository(ctx, new ConnectorCredentialRepository(ctx, new EncryptedSecretBackend(ownKey))(ec))(ec)
  }

  private def connectAs(refresh: String): Unit = {
    await(ownGrants.storeGrant(userA, refresh, "an-access", clock.now().plusSeconds(3600), GoogleSheetsScopes.Readonly))
    ()
  }

  "A disconnect" should {
    def disconnect() =
      Delete("/api/google-sheets/oauth").addHeader(sessionCookie(sessionA)).addHeader(csrfHeader) ~> buildRoutes(backend = reconnectingBackend)

    "start again when the grant was replaced, and end the access of the grant it removed" in {
      connectAs("refresh-1")
      var reconnects = 1
      whileDecrypting = () => if (reconnects > 0) { reconnects -= 1; connectAs("refresh-2") }
      disconnect() ~> check { status shouldBe StatusCodes.NoContent }
      stub.revokeCalls.toArray.toSeq shouldBe Seq("refresh-2")
      assertNoOrphans(connected = false)
    }

    "remove whatever is there when the grant keeps being replaced, and say that Google did not confirm" in {
      connectAs("refresh-0")
      var next = 0
      whileDecrypting = () => { next += 1; connectAs(s"refresh-$next") }
      disconnect() ~> check {
        status shouldBe StatusCodes.OK
        responseAs[String] should include("\"endedAtGoogle\":false")
      }
      next shouldBe 3
      stub.revokeCalls.size shouldBe 0
      assertNoOrphans(connected = false)
    }
  }
}
