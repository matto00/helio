package com.helio.services.sources

import com.helio.api.protocols.sources.UpdateConnectorRequest
import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.{ConnectorCompletionTokenRepository, ConnectorRepositorySupport}
import com.helio.domain.connectors.ConnectorAuthShape
import com.helio.services.ServiceError
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.net.InetAddress
import java.util.UUID
import scala.util.Success

/** HEL-2274, design D3 "Edits in sequence": whatever was edited since the owner read a Connector, a credential is only bound when the
 *  request names the address it is for, or when the address cannot have changed. */
class ConnectorEditSequenceSpec extends AnyWordSpec with Matchers with ConnectorRepositorySupport {

  private val Home = "https://api.example.test"
  private val Away = "https://other.example.test"
  private val Next = "made-up-next-value"

  private def service = new ConnectorEntityService(repo, resolveHost = _ => Success(Array(InetAddress.getByName("93.184.216.34"))))

  private def freshOwner(): AuthenticatedUser = AuthenticatedUser(freshUser())

  private def inSessionAndWithToken(body: (AuthenticatedUser, AuthenticatedUser) => Unit): Unit =
    Seq(false, true).foreach { token =>
      val owner = freshOwner()
      body(owner, if (token) owner.copy(tokenId = Some(ApiTokenId(UUID.randomUUID().toString))) else owner)
    }

  private def create(owner: AuthenticatedUser, authType: String = "bearer", secret: String = "made-up-stored-value"): Connector =
    await(repo.create(owner.id, "conn", DataSourceKind.RestApi, Home, s"""{"authType":"$authType"}""", secret, "cred"))

  private def edit(c: Connector, caller: AuthenticatedUser, baseUrl: Option[String] = None, authType: Option[String] = None): Unit =
    await(service.update(c.id, UpdateConnectorRequest(None, baseUrl, authType.map(t => JsObject("authType" -> JsString(t)))), caller)) match {
      case Right(_)      => ()
      case Left(refusal) => fail(s"the edit was refused: $refusal")
    }

  private def replace(id: ConnectorId, owner: AuthenticatedUser, expected: Option[String] = None, baseUrl: Option[String] = None) =
    await(service.rotateCredential(id, Next, owner, baseUrl, expected))

  private def stored(c: Connector, owner: AuthenticatedUser): Connector = await(repo.findByIdOwned(c.id, owner)).get

  private def secretOf(c: Connector, owner: AuthenticatedUser): Option[String] =
    await(credentialRepo.decryptForUse(stored(c, owner).credentialId.get, owner.id))

  private def shouldNameNoAddress(result: Either[ServiceError, _]) =
    result.left.toOption.get.message should include("expectedBaseUrl")

  "replacing the credential after other edits" should {
    "write only for the address the request names, when the credential was removed with a move and the kind set back" in inSessionAndWithToken {
      (owner, editor) =>
        val c = create(owner)
        edit(c, editor, baseUrl = Some(Away), authType = Some("none"))
        edit(c, editor, authType = Some("bearer"))
        shouldNameNoAddress(replace(c.id, owner))
        replace(c.id, owner, expected = Some(Home)).left.toOption.get shouldBe a[ServiceError.Conflict]
        secretOf(c, owner) shouldBe Some("")
        replace(c.id, owner, expected = Some(Away)).isRight shouldBe true
        secretOf(c, owner) shouldBe Some(Next)
    }

    "need the address when only the sign-in kind changed and changed back" in inSessionAndWithToken { (owner, editor) =>
      val c = create(owner)
      edit(c, editor, authType = Some("none"))
      edit(c, editor, authType = Some("bearer"))
      shouldNameNoAddress(replace(c.id, owner))
      replace(c.id, owner, expected = Some(Home)).isRight shouldBe true
    }

    "write for the address the owner saw, when it was moved and moved back" in inSessionAndWithToken { (owner, editor) =>
      val c = create(owner)
      edit(c, editor, authType = Some("none"))
      edit(c, editor, baseUrl = Some(Away))
      edit(c, editor, baseUrl = Some(Home))
      edit(c, editor, authType = Some("bearer"))
      shouldNameNoAddress(replace(c.id, owner))
      replace(c.id, owner, expected = Some(Home)).isRight shouldBe true
      stored(c, owner).baseUrl shouldBe Home
    }

    "answer not found for a Connector deleted and created again, and need the address on the new one" in inSessionAndWithToken {
      (owner, editor) =>
        val c = create(owner)
        await(service.delete(c.id, editor)) shouldBe Right(())
        val again = create(owner)
        Seq(None, Some(Home)).foreach(expected => replace(c.id, owner, expected).left.toOption.get shouldBe a[ServiceError.NotFound])
        shouldNameNoAddress(replace(again.id, owner))
        replace(again.id, owner, expected = Some(Home)).isRight shouldBe true
    }
  }

  "moving after other edits" should {
    "save the credential for the destination the request names" in inSessionAndWithToken { (owner, editor) =>
      val c = create(owner)
      edit(c, editor, authType = Some("none"))
      edit(c, editor, authType = Some("bearer"))
      replace(c.id, owner, baseUrl = Some(Away)).isRight shouldBe true
      stored(c, owner).baseUrl shouldBe Away
      secretOf(c, owner) shouldBe Some(Next)
    }
  }

  "completing a pending Connector after other edits" should {
    "bind the credential at the origin the link was made for" in inSessionAndWithToken { (owner, editor) =>
      val completion = new ConnectorCompletionService(repo, new ConnectorCompletionTokenRepository(ctx))
      val shape      = ConnectorAuthShape.parse("""{"authType":"bearer"}""")
      val minted     = await(completion.createOrRemintPending("pending", DataSourceKind.RestApi, Home, shape, owner)).toOption.get
      val c          = await(repo.findByIdOwned(minted.connectorId, owner)).get
      edit(c, editor, authType = Some("none"))
      edit(c, editor, baseUrl = Some(s"$Home/v2"), authType = Some("bearer"))
      await(service.update(c.id, UpdateConnectorRequest(None, Some(Away), None), editor)).isLeft shouldBe true
      replace(c.id, owner).left.toOption.get.message should include("pending completion")
      await(completion.complete(minted.rawToken, Next, None)) shouldBe Right(())
      stored(c, owner).baseUrl shouldBe s"$Home/v2"
    }
  }

  "the answers that do not depend on the address" should {
    "stay as they are for an unknown or oauth2 Connector" in {
      val owner = freshOwner()
      replace(ConnectorId(UUID.randomUUID().toString), owner).left.toOption.get shouldBe a[ServiceError.NotFound]
      val sheets = await(repo.create(owner.id, "sheets", DataSourceKind.RestApi, "https://sheets.googleapis.com/v4",
        """{"authType":"oauth2","oauthProvider":"google_sheets"}""", "", "cred"))
      replace(sheets.id, owner).left.toOption.get.message should include("no credential to rotate")
    }
  }
}
