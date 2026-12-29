package com.helio.domain.connectors

import com.helio.domain.model.{Connector, ConnectorId, DataSourceKind, RestApiConfig}
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.ConnectorRepository

import scala.concurrent.{ExecutionContext, Future}
import scala.util.control.NonFatal

/** The Connector lookup and credential decryption of [[RestApiConnectorDriver]], moved out of the driver unchanged (HEL-1961). */
private[connectors] final class RestConnectorResolver(
    connectorRepoOpt: Option[ConnectorRepository],
    credentialRepoOpt: Option[ConnectorCredentialRepository],
    tokenSource: Option[ConnectorTokenSource] = None,
    sheetsBaseUrl: String = GoogleSheetsApi.BaseUrl,
    clientCredentials: Option[ClientCredentialsTokenSource] = None,
    authorizationCode: Option[AuthorizationCodeTokenSource] = None
)(implicit ec: ExecutionContext) {

  /** Resolves `config.connectorId` per `resolveContext` (design.md Decision 11): `Owned`
   *  scopes to the caller (`findByIdOwned`), `Internal` bypasses ownership
   *  (`findByIdInternal`) — used only by the pipeline-execution path. A missing
   *  `connectorRepoOpt` (test fixtures that never wire one) or an unresolved id both
   *  produce the same curated `Left`, never a raw exception (task 2.3). */
  def resolveConnector(connectorId: String, resolveContext: ConnectorResolveContext): Future[Either[String, Connector]] =
    connectorRepoOpt match {
      case None => Future.successful(Left("Connector not found"))
      case Some(repo) =>
        val found = resolveContext match {
          case ConnectorResolveContext.Owned(user) => repo.findByIdOwned(ConnectorId(connectorId), user)
          case ConnectorResolveContext.Internal     => repo.findByIdInternal(ConnectorId(connectorId))
        }
        found.map {
          // HEL-845 design.md Decision 2b: rejected here, before any URI composition or
          // credential decryption downstream in buildResolvedRequest -- the only guard reachable
          // for a mismatched row that already exists (create-time checks in SourceService cannot
          // reach a row created before this change, or via a caller that bypasses it). Curated:
          // names neither the Connector's id, baseUrl, nor credential material.
          case Some(c) if c.kind != DataSourceKind.RestApi =>
            Left(s"Connector ${c.name} is a '${c.kind}' Connector; a REST source requires a '${DataSourceKind.RestApi}' Connector")
          // HEL-955 design.md D4: the authoritative pending guard -- beside the existing kind
          // guard, before URI composition and before any `decryptForUse` call, on BOTH the
          // Owned and Internal branches (this method is the single funnel for both). Curated:
          // names neither the completion token nor any credential material.
          case Some(c) if c.isPending =>
            Left(s"Connector ${c.name} is pending completion; a human must supply its credential before it can be used")
          case Some(c) => Right(c)
          // HEL-311: curated, never leaks the raw id or an internal message (task 2.3).
          case None    => Left("Connector not found")
        }
    }

  /** The credential a read of `connector` sends (`Left` when absent): the decrypted stored value, or a token. Shared by the driver's
   *  request building and the HEL-1638 dry run's owned-connector path. */
  def credentialFor(connector: Connector, config: RestApiConfig): Future[Either[String, ResolvedCredential]] = {
    val shape = ConnectorAuthShape.parse(connector.config)
    if (shape.authType == "oauth2") oauthToken(connector, config).map(_.map(ResolvedCredential(_)))
    else if (shape.authType == ClientCredentialsRules.AuthType) clientCredentialsToken(connector, shape)
    else if (shape.authType == AuthorizationCodeRules.AuthType) ownersToken(connector, shape)
    else storedCredentialFor(connector).map(_.map(ResolvedCredential(_)))
  }

  /** HEL-2275 D6: the access token of the Connector OWNER's sign-in, whoever runs the read. */
  private def ownersToken(connector: Connector, shape: ConnectorAuthShape): Future[Either[String, ResolvedCredential]] =
    (shape.authorizationCode, authorizationCode) match {
      case (None, _)    => Future.successful(Left(OAuthTokenMessages.Incomplete))
      case (_, None)    => Future.successful(Left(OAuthTokenMessages.SignInNotConfigured))
      case (Some(settings), Some(source)) =>
        source.token(connector, settings, () => storedCredentialFor(connector))
          .map(_.map(issued => ResolvedCredential(issued.value, Some(issued), ownersSignIn = true)))
          .recover { case NonFatal(_) => Left(OAuthTokenMessages.Unavailable) }
    }

  /** HEL-595 D4: the access token of the Connector's current settings and credential. The secret is decrypted only if one has to be fetched. */
  private def clientCredentialsToken(connector: Connector, shape: ConnectorAuthShape): Future[Either[String, ResolvedCredential]] =
    (shape.clientCredentials, clientCredentials) match {
      case (None, _)    => Future.successful(Left(OAuthTokenMessages.Incomplete))
      case (_, None)    => Future.successful(Left("OAuth client credentials reads are not configured on this server"))
      case (Some(settings), Some(source)) =>
        source.token(connector, settings, () => storedCredentialFor(connector))
          .map(_.map(issued => ResolvedCredential(issued.value, Some(issued))))
          .recover { case NonFatal(_) => Left(OAuthTokenMessages.Unavailable) }
    }

  /** HEL-504 D5/D7: an `oauth2` Connector's credential is the OWNER's access token from the token source, never a stored one. The guard runs
   *  first, so a refused config (another method, a body, paging, another base URL, an unsupported provider) never reads or refreshes a token.
   *  The owner, not the caller: a run (`Internal`) and a viewer of a shared source read with the tenant who configured the upstream. */
  private def oauthToken(connector: Connector, config: RestApiConfig): Future[Either[String, String]] =
    GoogleSheetsRequestGuard.check(connector, config, sheetsBaseUrl) match {
      case Left(err) => Future.successful(Left(err))
      case Right(()) =>
        tokenSource match {
          case None => Future.successful(Left(GoogleSheetsMessages.NotConfigured))
          case Some(source) =>
            source.accessTokenFor(connector.ownerId, GoogleSheetsApi.Provider).recover {
              case NonFatal(_) => Left(GoogleSheetsMessages.Unavailable)
            }
        }
    }

  private def storedCredentialFor(connector: Connector): Future[Either[String, String]] =
    (credentialRepoOpt, connector.credentialId) match {
      case (_, None) =>
        // HEL-955: unreachable in practice -- resolveConnector above already rejects a
        // pending Connector -- but kept as a defensive, curated fail-closed branch rather
        // than a `.get` that could throw, so a future refactor of resolveConnector cannot
        // silently reopen a decrypt-of-nothing path.
        Future.successful(Left("Connector credential not found"): Either[String, String])
      case (None, Some(_)) => Future.successful(Right(""): Either[String, String])
      case (Some(credRepo), Some(credentialId)) =>
        credRepo.decryptForUse(credentialId, connector.ownerId).map {
          case Some(plaintext) => Right(plaintext)
          case None            => Left("Connector credential not found")
        }
    }
}
