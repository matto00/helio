package com.helio.testkit

import com.helio.testkit.EmptyClusterGuard.Entry

/** HEL-2301: the files that start an EMPTY cluster (`startEmpty`) and why. Everything else gets a copy of the
 *  prepared, fully migrated one. A class may use the copy only if the first thing done to its cluster is a
 *  complete migration of database `postgres` by user `postgres`, in one go. */
object EmptyClusterList {

  private val TestsAMigration     = "tests a migration: stops at a chosen version first"
  private val OtherRoleOrDatabase = "migrates as another role or into another database"
  private val NoHelioSchema       = "needs a server without Helio's schema"

  private def persistence(name: String) = s"com/helio/infrastructure/persistence/$name.scala"
  private def connectors(name: String)  = s"com/helio/domain/connectors/$name.scala"

  val files: Map[String, Entry] = Map(
    "com/helio/api/routes/pipelines/PipelineRunCrossInstanceSpec.scala" -> Entry(NoHelioSchema),
    connectors("PgAnswerHeapSpec") -> Entry(NoHelioSchema),
    connectors("PgAnswerRoomSpec") -> Entry(NoHelioSchema),
    connectors("PgAnswerRunSpec") -> Entry(NoHelioSchema),
    connectors("PgScramServer") -> Entry(NoHelioSchema),
    connectors("PgStatementSplitSpec") -> Entry(NoHelioSchema),
    connectors("SourceRowsSqlSpec") -> Entry(NoHelioSchema),
    connectors("SqlConnectDeadlineOpenConnectionSpec") -> Entry(NoHelioSchema),
    connectors("SqlConnectionPoolSpec") -> Entry(NoHelioSchema),
    connectors("SqlConnectorDriverSpec") -> Entry(NoHelioSchema),
    connectors("SqlConnectorEgressGuardSpec") -> Entry(NoHelioSchema),
    connectors("SqlConnectorGuardSpec") -> Entry(NoHelioSchema),
    connectors("SqlConnectorRebindingSpec") -> Entry(NoHelioSchema),
    connectors("SqlConnectorTlsSpec") -> Entry(NoHelioSchema),
    connectors("SqlDriverErrorCancelSpec") -> Entry(NoHelioSchema),
    connectors("SqlDriverErrorGuardSpec") -> Entry(NoHelioSchema),
    connectors("SqlHostSeamCancelSpec") -> Entry(NoHelioSchema),
    connectors("SqlNonFiniteNumberSpec") -> Entry(NoHelioSchema),
    connectors("SqlReadHeapSpec") -> Entry(NoHelioSchema),
    connectors("SqlReadLimitSpec") -> Entry(NoHelioSchema),
    connectors("SqlReadShapesSpec") -> Entry(NoHelioSchema),
    connectors("SqlStepLimitTlsSpec") -> Entry(NoHelioSchema),
    connectors("SqlStepSpecSupport") -> Entry(NoHelioSchema),
    connectors("SqlSyncCursorTypeSpec") -> Entry(NoHelioSchema),
    connectors("SqlTlsPostgresSpec") -> Entry(NoHelioSchema),
    connectors("SyncMarkerRunPathSpec") -> Entry(NoHelioSchema),
    "com/helio/domain/engine/InProcessPipelineEngineConnectorsSpec.scala" -> Entry(NoHelioSchema),
    "com/helio/domain/engine/SourceRowsAfterHeapSpec.scala" -> Entry(NoHelioSchema),
    "com/helio/domain/engine/SourceRowsConcurrentHeapSpec.scala" -> Entry(NoHelioSchema),
    "com/helio/domain/engine/SourceRowsWorkloadSpec.scala" -> Entry(NoHelioSchema),
    "com/helio/domain/engine/SqlSourceReadLimitEngineSpec.scala" -> Entry(NoHelioSchema),
    "com/helio/domain/engine/SqlSourceRowCapSpec.scala" -> Entry(NoHelioSchema),
    "com/helio/domain/model/StorableJsonRoundTripSpec.scala" -> Entry(NoHelioSchema),
    persistence("PipelineStepsOpCheckOwnershipRequiredSpec") -> Entry(NoHelioSchema),
    "com/helio/services/pipelines/LegacyOutputConfigKeysParitySpec.scala" -> Entry(NoHelioSchema),
    "com/helio/services/pipelines/LegacyOutputFormatParitySpec.scala" -> Entry(NoHelioSchema),
    "com/helio/services/pipelines/OutputHistoryRetentionInFlightSpec.scala" -> Entry(NoHelioSchema),
    "com/helio/services/sources/SourceRowsSampleBusySpec.scala" -> Entry(NoHelioSchema),
    "com/helio/services/sources/SourceSampleServiceSpec.scala" -> Entry(NoHelioSchema),
    "com/helio/testkit/VerifiedEmbeddedPostgresSpec.scala" -> Entry(NoHelioSchema),
    persistence("FlywayNonSuperuserMigrationSpec") -> Entry(OtherRoleOrDatabase),
    persistence("FormAndConversationObjectDeletionsMigrationSpec") -> Entry(OtherRoleOrDatabase),
    persistence("StoredObjectDeletionsMigrationSpec") -> Entry(OtherRoleOrDatabase),
    persistence("V100ZeroRootGuardSupport") -> Entry(OtherRoleOrDatabase),
    persistence("V119MigrationHarness") -> Entry(OtherRoleOrDatabase),
    persistence("V133RateWindowCascadeMigrationSpec") -> Entry(OtherRoleOrDatabase),
    persistence("V137LockPipelinesMigrationSpec") -> Entry(OtherRoleOrDatabase),
    persistence("V150DashboardWriteAccessMigrationSpec") -> Entry(OtherRoleOrDatabase),
    persistence("V170WebhookIngestNonSuperuserSpec") -> Entry(OtherRoleOrDatabase),
    persistence("V171TwitchGrantNonSuperuserSpec") -> Entry(OtherRoleOrDatabase),
    persistence("V176WebhookRowKeysNonSuperuserSpec") -> Entry(OtherRoleOrDatabase),
    persistence("V180SqlSyncStateNonSuperuserSpec") -> Entry(OtherRoleOrDatabase),
    persistence("V181AlertInboxNonSuperuserSpec") -> Entry(OtherRoleOrDatabase),
    persistence("V172IncrementalSyncNonSuperuserSpec") -> Entry(OtherRoleOrDatabase),
    persistence("V173SigningSecretsNonSuperuserSpec") -> Entry(OtherRoleOrDatabase),
    persistence("V177ConnectorSignInNonSuperuserSpec") -> Entry(OtherRoleOrDatabase),
    "com/helio/testsupport/AccountDeletionHarness.scala" -> Entry(OtherRoleOrDatabase),
    persistence("auth/EmailLinkTokensRlsSpec") -> Entry(OtherRoleOrDatabase),
    persistence("auth/LoginAttemptsGrantsSpec") -> Entry(OtherRoleOrDatabase),
    persistence("auth/PasswordResetGrantsSpec") -> Entry(OtherRoleOrDatabase),
    persistence("panels/LayoutStripDbSupport") -> Entry(OtherRoleOrDatabase),
    persistence("sources/DataSourceReferenceGuardSupport") -> Entry(OtherRoleOrDatabase),
    persistence("telemetry/ProductUsageRepositoryRoleSpec") -> Entry(OtherRoleOrDatabase),
    "com/helio/services/pipelines/Hel1503EditorRunGapsSpec.scala" -> Entry(OtherRoleOrDatabase),
    "com/helio/services/pipelines/Hel1516GranteeDriftPreviewSpec.scala" -> Entry(OtherRoleOrDatabase),
    "com/helio/services/pipelines/PipelineRunEditorPersistenceSupport.scala" -> Entry(OtherRoleOrDatabase),
    "com/helio/testsupport/ProductTelemetryDbHarness.scala" -> Entry(OtherRoleOrDatabase),
    "com/helio/domain/engine/SchemaFieldRealDumpInvariantSpec.scala" -> Entry(TestsAMigration),
    persistence("PipelineStepsOpCheckSeededRowsSpec") -> Entry(TestsAMigration),
    persistence("ResourceTagMigrationSpec") -> Entry(TestsAMigration),
    persistence("TriggerSourceMigrationSpec") -> Entry(TestsAMigration),
    persistence("UserTierMigrationSpec") -> Entry(TestsAMigration),
    persistence("auth/EmailVerificationMigrationSpec") -> Entry(TestsAMigration),
    persistence("pipelines/V94OutputsMigrationFixture") -> Entry(TestsAMigration),
    "com/helio/testkit/PreparedClusterEqualitySpec.scala" -> Entry(
      "needs a database migrated from empty to compare a copy with",
      alsoCopies = Some("the other side of that comparison is the copy")
    )
  )

  /** Support files that stage a migration on a database another file starts. */
  val startedBy: Map[String, Seq[String]] = Map(
    persistence("FlywayNonSuperuserSetup") -> Seq(persistence("FlywayNonSuperuserMigrationSpec"))
  )
}
