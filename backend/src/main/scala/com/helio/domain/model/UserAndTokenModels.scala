package com.helio.domain.model

import java.time.Instant
import spray.json._

// HEL-1983: ids, users, sessions, API/share/connector-credential tokens and the auth-provider and resource-type enums,
// moved verbatim from `model.scala` (same package: no import-site change).

final case class DashboardId(value: String) extends AnyVal
final case class PanelId(value: String) extends AnyVal
final case class DataSourceId(value: String) extends AnyVal
final case class UserId(value: String) extends AnyVal with java.io.Serializable
final case class PipelineId(value: String) extends AnyVal
final case class AlertRuleId(value: String) extends AnyVal
final case class PipelineScheduleId(value: String) extends AnyVal

final case class User(
    id: UserId,
    email: String,
    displayName: Option[String],
    createdAt: Instant,
    googleId: Option[String] = None,
    avatarUrl: Option[String] = None,
    tier: UserTier = UserTier.Free,
    // HEL-1715: when the address was verified; the default (unverified) is the safe side.
    emailVerifiedAt: Option[Instant] = None
)

final case class UserSession(
    token: String,
    userId: UserId,
    createdAt: Instant,
    expiresAt: Instant
)

final case class AuthenticatedUser(
    id: UserId,
    source: AuditSource = AuditSource.Ui,
    tokenId: Option[ApiTokenId] = None
)

final case class ApiTokenId(value: String) extends AnyVal

/** A refresh-token family of the helio-mcp connector (HEL-1713); the value is a UUID. */
final case class McpRefreshFamilyId(value: String) extends AnyVal

/** Durable Personal Access Token (HEL-148 agent-native layer, Phase 1).
 *  `tokenHash` is the SHA-256 hex of the raw `helio_pat_<random>` credential;
 *  the raw token is returned once at creation and never stored.
 *
 *  `scopedPipelineIds` (HEL-369): `None` is today's unscoped token (full
 *  account access on every authenticated route, unchanged). `Some(ids)` --
 *  even a single-element set -- confines the token to `POST /api/hooks/run`
 *  for those pipeline ids only; see [[TokenScope]] and
 *  `AuthDirectives.confineScopedToken` (design.md Decision 1/2). */
final case class ApiToken(
    id: ApiTokenId,
    userId: UserId,
    tokenHash: String,
    name: String,
    createdAt: Instant,
    lastUsedAt: Option[Instant],
    expiresAt: Option[Instant],
    scopedPipelineIds: Option[Set[String]] = None
)

/** The confinement facts `AuthDirectives.confineScopedToken` extracts for a
 *  positively-resolved scoped token (HEL-369 design.md Decision 2). Carried
 *  through `ApiRoutes`'s `authenticate` branch into `HookTriggerService` so a
 *  scoped token's pipeline allow-list can be enforced at the one route that
 *  is allowed to consume it. */
final case class TokenScope(tokenId: ApiTokenId, allowedPipelineIds: Set[String])

final case class ShareTokenId(value: String) extends AnyVal

/** A revocable share-link token (HEL-590) authorizing anonymous public read of a dashboard's
 *  panels/rows as a fallback when grant-based resolution denies (`AclDirective`, design.md D5).
 *  `tokenHash` is the SHA-256 hex of the raw CSPRNG token; the raw value is returned once at
 *  creation and never persisted -- this type carries no plaintext field by construction. */
final case class ShareToken(
    id: ShareTokenId,
    dashboardId: DashboardId,
    userId: UserId,
    tokenHash: String,
    expiresAt: Option[Instant],
    revokedAt: Option[Instant],
    createdAt: Instant
) {
  def isActive(now: Instant): Boolean =
    revokedAt.isEmpty && expiresAt.forall(_.isAfter(now))
}

final case class ConnectorCredentialId(value: String) extends AnyVal

/** Owner-scoped, envelope-encrypted third-party connector credential (HEL-536, the storage
 *  substrate v1.9 connectors build on -- see openspec/changes/connector-credential-encryption).
 *  `name` is a caller-chosen label (e.g. "Stripe API key"), never the secret value itself.
 *
 *  This type carries no plaintext or ciphertext field by construction --
 *  [[ConnectorCredentialRepository.get]]/`list` return exactly this shape, so there is nothing for
 *  a `JsonProtocols` formatter to accidentally serialize a decrypted value from later (HEL-536
 *  task 4.4 / skeptic CR5). The only path that ever returns plaintext is
 *  `ConnectorCredentialRepository.decryptForUse`, which returns a plain `String`, not this type. */
final case class ConnectorCredentialMeta(
    id: ConnectorCredentialId,
    userId: UserId,
    name: String,
    keyId: String,
    createdAt: Instant,
    updatedAt: Instant
)

sealed trait AuthProvider
object AuthProvider {
  case object Google extends AuthProvider
  case object Local  extends AuthProvider
}

sealed trait ResourceType
object ResourceType {
  case object Dashboard extends ResourceType
  case object Panel     extends ResourceType
}
