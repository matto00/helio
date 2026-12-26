package com.helio.services.sources

import com.helio.api.protocols.sources.UpdateConnectorRequest
import com.helio.domain.model._
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.{ConnectorRepository, ConnectorRepositorySupport}
import com.helio.services.ServiceError
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.testsupport.FeatureFlagTestSupport
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.net.InetAddress
import java.util.concurrent.atomic.AtomicInteger
import scala.util.Success

/** HEL-2228: a PATCH that moves a Connector off an auth kind that uses its stored secret (`bearer`, `api_key`) onto one that uses none
 *  (`none`, `oauth2`) deletes that secret in the same transaction. Credentials are identified by id and count; the only secret strings are
 *  throwaway fixtures that are compared in-test and never printed. */
class ConnectorAuthChangeCredentialSpec extends AnyWordSpec with Matchers with ConnectorRepositorySupport {

  private val Sheets = "https://sheets.googleapis.com/v4"
  private val Other  = "https://api.example.test"

  private def service(r: ConnectorRepository = repo) =
    new ConnectorEntityService(r, resolveHost = _ => Success(Array(InetAddress.getByName("93.184.216.34"))), featureGate = FeatureFlagTestSupport.sheetsOnGate)

  private def config(authType: Option[String], extra: (String, JsValue)*): JsValue =
    JsObject(authType.map(t => "authType" -> (JsString(t): JsValue)).toMap ++ extra.toMap)

  private val oauthConfig = config(Some("oauth2"), "oauthProvider" -> JsString("google_sheets"))

  private def create(owner: UserId, authType: String, secret: String, baseUrl: String = Other): Connector = {
    val cfg = authType match {
      case "api_key" => s"""{"authType":"api_key","apiKeyName":"X-Key","apiKeyPlacement":"header"}"""
      case other     => s"""{"authType":"$other"}"""
    }
    await(repo.create(owner, s"$authType conn", DataSourceKind.RestApi, baseUrl, cfg, secret, "cred"))
  }

  private def patch(c: Connector, owner: UserId, baseUrl: Option[String], cfg: Option[JsValue], svc: ConnectorEntityService = service()): Either[ServiceError, Connector] =
    await(svc.update(c.id, UpdateConnectorRequest(None, baseUrl, cfg), AuthenticatedUser(owner))).map(_._1)

  private def credentialIds(owner: UserId): Seq[ConnectorCredentialId] = await(credentialRepo.list(owner)).map(_.id)

  "PATCH /api/connectors/:id retiring the old credential (HEL-2228)" should {
    "delete a bearer secret and rebind an empty credential when the connector becomes oauth2" in {
      val owner = freshUser()
      val c     = create(owner, "bearer", "bearer-secret-fixture")
      val out   = patch(c, owner, Some(Sheets), Some(oauthConfig)).toOption.get
      out.isPending shouldBe false
      out.credentialId should not be c.credentialId
      await(credentialRepo.get(c.credentialId.get, owner)) shouldBe None
      credentialIds(owner) shouldBe Seq(out.credentialId.get)
      await(credentialRepo.decryptForUse(out.credentialId.get, owner)) shouldBe Some("")
      await(repo.findByIdOwned(c.id, AuthenticatedUser(owner))).get.credentialId shouldBe out.credentialId
    }

    "delete a bearer secret when the connector becomes none" in {
      val owner = freshUser()
      val c     = create(owner, "bearer", "bearer-secret-fixture")
      val out   = patch(c, owner, None, Some(config(Some("none")))).toOption.get
      out.isPending shouldBe false
      await(credentialRepo.get(c.credentialId.get, owner)) shouldBe None
      credentialIds(owner) shouldBe Seq(out.credentialId.get)
    }

    "delete an api_key secret when the connector becomes none" in {
      val owner = freshUser()
      val c     = create(owner, "api_key", "api-key-secret-fixture")
      val out   = patch(c, owner, None, Some(config(Some("none")))).toOption.get
      out.isPending shouldBe false
      await(credentialRepo.get(c.credentialId.get, owner)) shouldBe None
      credentialIds(owner) shouldBe Seq(out.credentialId.get)
    }

    "keep the secret when bearer becomes api_key, and when the auth kind does not change" in {
      val owner = freshUser()
      val c     = create(owner, "bearer", "bearer-secret-fixture")
      val toKey = patch(c, owner, None, Some(config(Some("api_key"), "apiKeyName" -> JsString("X-Key"), "apiKeyPlacement" -> JsString("header")))).toOption.get
      toKey.credentialId shouldBe c.credentialId
      val same = patch(c, owner, None, Some(config(Some("api_key"), "apiKeyName" -> JsString("X-Other"), "apiKeyPlacement" -> JsString("header")))).toOption.get
      same.credentialId shouldBe c.credentialId
      val rename = await(service().update(c.id, UpdateConnectorRequest(Some("renamed"), None, None), AuthenticatedUser(owner))).toOption.get._1
      rename.credentialId shouldBe c.credentialId
      await(credentialRepo.decryptForUse(c.credentialId.get, owner)) shouldBe Some("bearer-secret-fixture")
    }

    "keep the secret when the new config names no authType or an unknown one (the retire is irreversible)" in {
      val owner = freshUser()
      val c     = create(owner, "bearer", "bearer-secret-fixture")
      patch(c, owner, None, Some(config(None))).toOption.get.credentialId shouldBe c.credentialId
      patch(c, owner, None, Some(config(Some("Bearer")))).toOption.get.credentialId shouldBe c.credentialId
      patch(c, owner, None, Some(config(Some("none ")))).toOption.get.credentialId shouldBe c.credentialId
      await(credentialRepo.decryptForUse(c.credentialId.get, owner)) shouldBe Some("bearer-secret-fixture")
    }

    "leave the empty credential of a none connector alone when it becomes bearer or stays none" in {
      val owner = freshUser()
      val c     = create(owner, "none", "")
      patch(c, owner, None, Some(config(Some("none")))).toOption.get.credentialId shouldBe c.credentialId
      patch(c, owner, None, Some(config(Some("bearer")))).toOption.get.credentialId shouldBe c.credentialId
      credentialIds(owner) shouldBe Seq(c.credentialId.get)
    }

    // HEL-2228 cycle 2: create allows a NON-EMPTY credential with authType missing, "none" or unknown, so the stored kind does not say
    // whether a real secret is bound. Whatever the stored kind, naming none/oauth2 leaves no secret bound.
    for ((label, stored) <- Seq("a missing authType" -> "{}", "an unknown authType" -> """{"authType":"Bearer"}""", "authType none" -> """{"authType":"none"}""")) {
      def seeded(owner: UserId): Connector =
        await(repo.create(owner, "stored kind", DataSourceKind.RestApi, Other, stored, "hidden-secret-fixture", "cred"))

      s"retire a real secret held by a connector stored with $label, when it becomes oauth2" in {
        val owner = freshUser()
        val c     = seeded(owner)
        val out   = patch(c, owner, Some(Sheets), Some(oauthConfig)).toOption.get
        out.isPending shouldBe false
        await(credentialRepo.get(c.credentialId.get, owner)) shouldBe None
        credentialIds(owner) shouldBe Seq(out.credentialId.get)
        await(credentialRepo.decryptForUse(out.credentialId.get, owner)) shouldBe Some("")
      }

      s"retire a real secret held by a connector stored with $label, when it becomes none" in {
        val owner = freshUser()
        val c     = seeded(owner)
        val out   = patch(c, owner, None, Some(config(Some("none")))).toOption.get
        await(credentialRepo.get(c.credentialId.get, owner)) shouldBe None
        credentialIds(owner) shouldBe Seq(out.credentialId.get)
        await(credentialRepo.decryptForUse(out.credentialId.get, owner)) shouldBe Some("")
      }

      s"keep that secret when the new config of a connector stored with $label names no kind" in {
        val owner = freshUser()
        val c     = seeded(owner)
        patch(c, owner, None, Some(config(None))).toOption.get.credentialId shouldBe c.credentialId
        await(credentialRepo.decryptForUse(c.credentialId.get, owner)) shouldBe Some("hidden-secret-fixture")
      }
    }

    "keep a real secret held under a stored none authType when the PATCH sends no config and keeps the origin" in {
      val owner = freshUser()
      val c     = await(repo.create(owner, "stored none", DataSourceKind.RestApi, Other, """{"authType":"none"}""", "hidden-secret-fixture", "cred"))
      val out   = await(service().update(c.id, UpdateConnectorRequest(Some("renamed"), Some("https://api.example.test/v2"), None), AuthenticatedUser(owner))).toOption.get._1
      out.credentialId shouldBe c.credentialId
      await(credentialRepo.decryptForUse(c.credentialId.get, owner)) shouldBe Some("hidden-secret-fixture")
    }

    "not replace an already-empty credential when an oauth2 or none connector is edited again" in {
      val owner = freshUser()
      val o     = create(owner, "oauth2", "", Sheets)
      patch(o, owner, None, Some(oauthConfig)).toOption.get.credentialId shouldBe o.credentialId
      val n = create(owner, "none", "")
      patch(n, owner, None, Some(config(Some("none"), "defaultHeaders" -> JsObject("X-A" -> JsString("1"))))).toOption.get.credentialId shouldBe n.credentialId
      credentialIds(owner).toSet shouldBe Set(o.credentialId.get, n.credentialId.get)
    }

    "still refuse an oauth2 connector changing its authType, leaving its credential row" in {
      val owner = freshUser()
      val c     = create(owner, "oauth2", "", Sheets)
      val out   = patch(c, owner, None, Some(config(Some("bearer"))))
      out.left.toOption.get shouldBe a[ServiceError.BadRequest]
      credentialIds(owner) shouldBe Seq(c.credentialId.get)
    }

    "never mint a credential for a pending connector" in {
      val owner = freshUser()
      val c     = await(repo.createPending(owner, "pending", DataSourceKind.RestApi, Other, """{"authType":"bearer"}"""))
      val out   = patch(c, owner, None, Some(config(Some("none")))).toOption.get
      out.isPending shouldBe true
      credentialIds(owner) shouldBe Seq.empty
    }

    // D4: the real old-credential delete runs, THEN the transaction fails; everything must roll back.
    "roll the whole PATCH back when it fails after the old credential's delete ran" in {
      val deletesRun = new AtomicInteger(0)
      val failingCredentialRepo = new ConnectorCredentialRepository(ctx, new EncryptedSecretBackend(new EnvMasterKeyProvider(testEnv))) {
        override def deleteAction(id: ConnectorCredentialId): DBIO[Int] =
          super.deleteAction(id).flatMap { n =>
            deletesRun.addAndGet(n)
            DBIO.failed(new RuntimeException("simulated failure after the delete"))
          }
      }
      val failingRepo = new ConnectorRepository(ctx, failingCredentialRepo)

      val owner  = freshUser()
      val c      = create(owner, "bearer", "bearer-secret-fixture")
      val before = await(repo.findByIdOwned(c.id, AuthenticatedUser(owner))).get

      val failure = the[RuntimeException] thrownBy patch(c, owner, Some(Sheets), Some(oauthConfig), service(failingRepo))
      failure.getMessage should include("simulated failure after the delete")
      withClue("the real delete must have run before the failure: ") { deletesRun.get() shouldBe 1 }

      val after = await(repo.findByIdOwned(c.id, AuthenticatedUser(owner))).get
      after.config shouldBe before.config
      after.baseUrl shouldBe before.baseUrl
      after.credentialId shouldBe c.credentialId
      credentialIds(owner) shouldBe Seq(c.credentialId.get)
      await(credentialRepo.decryptForUse(c.credentialId.get, owner)) shouldBe Some("bearer-secret-fixture")
    }
  }
}
