# Who approved removing which test class

All of this reached the lane through the driver. The lane recorded no owner answer itself. The decisions are also in the
Linear ticket's comments.

**All 16 classes.** Owner, by form, 2026-12-27: "Drop finished migrations (Recommended)". The driver quotes the option as
"Remove 16 test classes for migrations production has already passed ... Each is read before it's removed".

**Four classes, asked by name.** Owner, by form, 2026-12-27: "Remove all four (Recommended)". Condition: the four checks on
live database constraints in the V98 class move first.
V98PipelineRootsGuardSpec, V119OwnerFkGuardSpec, V119OwnerFkCleanupSpec, SqlSourcesTlsModeGrandfatherMigrationSpec.

**Eight classes, asked by name.** Owner, by form, 2026-12-27: "Remove all eight (Recommended)". Condition: live checks move
first and are shown failing without their protection.
V98PipelineRootsMigrationSpec, V148UsersEmailLowerUniqueMigrationSpec, V106DatasetRowsMigrationSpec,
DatasetRowsReaderBehaviorPreservingSpec, V123StripExistingGhostLayoutItemsSpec, V117DeadOutputConfigKeysMigrationSpec,
V118LegacyMetricFormatMigrationSpec, V94OutputsMigrationSpec.

**Four classes, not asked by name.** The driver's reading, told to the owner: the approval of the 16 covers them, because
they are not about sign-in, permissions, row-level security, secrets, billing or data loss.
SoftenAppearancePresetsMigrationSpec, V96CanonicalizeInferredSchemaTypeMigrationSpec, V114BackfillSignupEventsSpec,
PipelineOnlyPanelBindingMigrationSpec.
