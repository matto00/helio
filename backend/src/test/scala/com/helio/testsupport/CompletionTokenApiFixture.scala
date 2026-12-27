package com.helio.testsupport

import com.helio.api.http.AuthDirectives
import com.helio.domain.model.{Connector, UserId}
import com.helio.infrastructure.crypto.TokenHashing
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.{ConnectorCompletionTokenRepository, ConnectorRepository}
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.services.sources.ConnectorCompletionService
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpMethods, HttpRequest}
import org.apache.pekko.http.scaladsl.model.headers.RawHeader
import slick.jdbc.PostgresProfile.api._

import java.time.Instant
import java.util.UUID

/** HEL-1010: the pending-Connector seeding and request builders shared by the completion-token specs
 *  (`CompletionTokenNoLogSinkSpec`, `ConnectorCompletionLookupApiSpec`), both of which drive the real `ApiRoutes`
 *  tree built by [[OutputInsightApiHarness.startInsightApi]]. */
trait CompletionTokenApiFixture extends OutputInsightApiHarness {

  protected lazy val connectorRepo =
    new ConnectorRepository(ctx, new ConnectorCredentialRepository(ctx, new EncryptedSecretBackend(new EnvMasterKeyProvider()))(harnessEc))(harnessEc)
  protected lazy val tokenRepo = new ConnectorCompletionTokenRepository(ctx)(harnessEc)

  protected val BearerConfig: String = """{"authType":"bearer"}"""

  /** A pending Connector owned by `ownerId`. */
  protected def pendingConnector(ownerId: String, config: String = BearerConfig, baseUrl: String = "http://example.invalid"): Connector =
    awaitDb(connectorRepo.createPending(UserId(ownerId), s"c-${UUID.randomUUID()}", "rest_api", baseUrl, config))

  /** Mints a real raw token for `c` (superseding any prior live one) and returns it. */
  protected def mintToken(c: Connector, expiresAt: Instant = Instant.now().plusSeconds(3600)): String = {
    val raw = ConnectorCompletionService.generateRawToken()
    awaitDb(tokenRepo.mintSupersedingPrior(c.id, c.ownerId, TokenHashing.sha256Hex(raw), expiresAt))
    raw
  }

  /** Marks `c` completed (a credential bound), as a finished handoff leaves it. */
  protected def completeDirectly(c: Connector): Unit = {
    val credId = UUID.randomUUID().toString
    awaitDb(db.run(DBIO.seq(
      sqlu"""INSERT INTO connector_credentials (id, user_id, name, key_id, wrapped_data_key, nonce_dek, ciphertext, nonce_value)
               VALUES ($credId::uuid, ${c.ownerId.value}::uuid, 'c', 'k', decode('00','hex'), decode('00','hex'), decode('00','hex'), decode('00','hex'))""",
      sqlu"""UPDATE connectors SET credential_id = $credId::uuid WHERE id = ${c.id.value}::uuid"""
    )))
  }

  protected def stillPending(c: Connector): Boolean =
    awaitDb(connectorRepo.findByIdUnscoped(c.id)).exists(_.isPending)

  /** An anonymous POST carrying `body` verbatim, with the CSRF header the web client always sends. */
  protected def postRaw(uri: String, body: String): HttpRequest =
    HttpRequest(HttpMethods.POST, uri)
      .withEntity(ContentTypes.`application/json`, body)
      .addHeader(RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue))

  protected def getReq(uri: String): HttpRequest = HttpRequest(HttpMethods.GET, uri)

  protected val LookupPath = "/api/connectors/completion/lookup"
  protected val SubmitPath = "/api/connectors/completion"
}
