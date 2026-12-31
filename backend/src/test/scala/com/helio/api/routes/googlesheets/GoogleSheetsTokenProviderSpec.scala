package com.helio.api.routes.googlesheets

import com.helio.domain.model.UserId
import com.helio.services.googlesheets.{GoogleSheetsScopes, GoogleSheetsTokenError, GoogleSheetsTokenProvider, GoogleTokenException, GoogleTokenGrant}
import org.scalatest.BeforeAndAfterEach
import org.scalatest.concurrent.Eventually
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.util.concurrent.ConcurrentLinkedQueue
import scala.concurrent.{Future, Promise}
import scala.concurrent.duration.DurationInt
import scala.jdk.CollectionConverters.CollectionHasAsScala

/** HEL-492 task 5.4: the refresh helper, with a controllable clock and a stub Google. */
class GoogleSheetsTokenProviderSpec
    extends AnyWordSpec with Matchers with Eventually with GoogleSheetsGrantFixture with BeforeAndAfterEach {

  implicit override val patienceConfig: PatienceConfig = PatienceConfig(timeout = 10.seconds, interval = 20.millis)

  override def beforeEach(): Unit = cleanDb()

  private lazy val provider = new GoogleSheetsTokenProvider(grantRepo, credentialRepo, stub, clock)(typedSystem.executionContext)
  private val userA         = UserId("00000000-0000-0000-0000-0000000000aa")

  private def grantWithExpiryIn(seconds: Long): Unit =
    await(grantRepo.storeGrant(userA, StubGoogleTokenClient.RefreshToken1, StubGoogleTokenClient.AccessToken1, clock.now().plusSeconds(seconds), GoogleSheetsScopes.Readonly))

  "accessTokenFor" should {

    "report NotConnected when the user has no grant" in {
      await(provider.accessTokenFor(userA)) shouldBe Left(GoogleSheetsTokenError.NotConnected)
      stub.refreshCalls.size shouldBe 0
    }

    "return the stored token without calling Google when it is valid for more than 60 seconds" in {
      grantWithExpiryIn(61)
      await(provider.accessTokenFor(userA)) shouldBe Right(StubGoogleTokenClient.AccessToken1)
      stub.refreshCalls.size shouldBe 0
    }

    "refresh when the stored token expires within the 60 second skew" in {
      grantWithExpiryIn(59)
      await(provider.accessTokenFor(userA)) shouldBe Right(StubGoogleTokenClient.AccessToken2)
      stub.refreshCalls.size shouldBe 1
    }

    "refresh an expired token with the stored refresh token, store the new one and its expiry, and not refresh again" in {
      grantWithExpiryIn(60)
      clock.set(clock.now().plusSeconds(7200))
      await(provider.accessTokenFor(userA)) shouldBe Right(StubGoogleTokenClient.AccessToken2)
      stub.refreshCalls.asScala should contain only StubGoogleTokenClient.RefreshToken1
      val grant = await(grantRepo.find(userA)).get
      grant.accessExpiresAt shouldBe Some(clock.now().plusSeconds(3600))
      await(credentialRepo.decryptForUse(grant.accessCredentialId.get, userA)) shouldBe Some(StubGoogleTokenClient.AccessToken2)
      credentialsCount() shouldBe 2

      await(provider.accessTokenFor(userA)) shouldBe Right(StubGoogleTokenClient.AccessToken2)
      stub.refreshCalls.size shouldBe 1
    }

    "store a rotated refresh token and use it next time" in {
      grantWithExpiryIn(0)
      stub.onRefresh = _ => Future.successful(GoogleTokenGrant("a-new", Some("r-rotated"), 3600L, GoogleSheetsScopes.Readonly))
      await(provider.accessTokenFor(userA)) shouldBe Right("a-new")
      clock.set(clock.now().plusSeconds(7200))
      await(provider.accessTokenFor(userA)).isRight shouldBe true
      stub.refreshCalls.asScala.toSeq shouldBe Seq(StubGoogleTokenClient.RefreshToken1, "r-rotated")
      credentialsCount() shouldBe 2
      sheetsCredentialNames(userIdA) shouldBe Seq("google-sheets:access", "google-sheets:refresh")
    }

    "remove the grant and report ReauthorizationRequired when Google answers invalid_grant" in {
      grantWithExpiryIn(0)
      stub.onRefresh = _ => Future.failed(GoogleTokenException(400, Some("invalid_grant")))
      await(provider.accessTokenFor(userA)) shouldBe Left(GoogleSheetsTokenError.ReauthorizationRequired)
      grantsCount() shouldBe 0
      credentialsCount() shouldBe 0
    }

    "report Unavailable and keep the grant on any other Google failure" in {
      grantWithExpiryIn(0)
      stub.onRefresh = _ => Future.failed(GoogleTokenException(503, None))
      await(provider.accessTokenFor(userA)) shouldBe Left(GoogleSheetsTokenError.Unavailable)
      grantsCount() shouldBe 1
      credentialsCount() shouldBe 2
    }
  }

  "two instances told of the same refused token" should {
    def instance(): GoogleSheetsTokenProvider = new GoogleSheetsTokenProvider(grantRepo, credentialRepo, stub, clock)(typedSystem.executionContext)

    "start one refresh when the first instance's refresh failed" in {
      grantWithExpiryIn(3600)
      ageGrant()
      stub.onRefresh = _ => Future.failed(GoogleTokenException(500, None))
      await(instance().refused(userA, StubGoogleTokenClient.AccessToken1))
      await(instance().refused(userA, StubGoogleTokenClient.AccessToken1))
      stub.refreshCalls.size shouldBe 1
    }

    "start one refresh when both are told while it is still unanswered" in {
      grantWithExpiryIn(3600)
      ageGrant()
      val refresh = Promise[GoogleTokenGrant]()
      stub.onRefresh = _ => refresh.future
      val calls = Seq(instance(), instance()).map(_.refused(userA, StubGoogleTokenClient.AccessToken1))
      // One call ends without refreshing, or both refresh; either way this settles.
      eventually((calls.exists(_.isCompleted) || stub.refreshCalls.size > 1) shouldBe true)
      eventually(stub.refreshCalls.size should be >= 1)
      stub.refreshCalls.size shouldBe 1
      refresh.success(GoogleTokenGrant(StubGoogleTokenClient.AccessToken2, None, 3600L, GoogleSheetsScopes.Readonly))
      calls.foreach(await(_))
    }
  }

  private implicit class QueueOps[A](q: ConcurrentLinkedQueue[A]) {
    def asScala: Seq[A] = CollectionHasAsScala(q).asScala.toSeq
  }
}
