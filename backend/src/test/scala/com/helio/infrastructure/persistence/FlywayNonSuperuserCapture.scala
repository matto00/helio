package com.helio.infrastructure.persistence

import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._

import javax.sql.DataSource

/** The counts and config captured before the migration under test runs (read after it by the assertions). */
private[persistence] final case class FlywayPreMigrationState(
  otherLegacyCountBefore: Int,
  rightLegacyCountBefore: Int,
  refLegacyCountBefore: Int,
  untouchedConfigBefore: String,
  pipelineCountBeforeV98: Int
)

/** Section 4 of `FlywayNonSuperuserMigrationSpec`'s test: fixture sanity and the pre-migration capture. */
private[persistence] object FlywayNonSuperuserCapture extends FlywayNonSuperuserSupport {

  def capture(superDs: DataSource): FlywayPreMigrationState = {
    // Sanity: the seed actually produced non-empty loop inputs for V94's backfills -- if this
    // ever goes to zero (e.g. the fixture file changes shape), the gate above would silently
    // stop testing the DML path again, exactly like round 1. Asserting it here makes that
    // regression visible in THIS spec rather than requiring a second incident to notice.
    // HEL-911 task 2.5/2.6/2.3: captured pre-migration below, asserted against post-migration
    // in the `migratedDb` block after the full chain (including V97) has run.
    var otherLegacyCountBefore = 0
    var rightLegacyCountBefore = 0
    var refLegacyCountBefore   = 0
    var untouchedConfigBefore  = ""
    var pipelineCountBeforeV98 = 0

    val superDbPreV94 = JdbcBackend.Database.forDataSource(superDs, Some(2))
    try {
      val pipelineCount = await(superDbPreV94.run(sql"SELECT count(*) FROM pipelines".as[Int].head))
      pipelineCountBeforeV98 = pipelineCount
      val panelCount    = await(superDbPreV94.run(sql"SELECT count(*) FROM panels".as[Int].head))
      val boundPanelCount = await(
        superDbPreV94.run(
          sql"""SELECT count(*) FROM panels
                WHERE type IN ('metric', 'chart', 'table', 'collection', 'timeline')
                   OR (type IN ('text', 'markdown') AND type_id IS NOT NULL)"""
            .as[Int]
            .head
        )
      )
      val dataTypeRowCount = await(superDbPreV94.run(sql"SELECT count(*) FROM data_type_rows".as[Int].head))
      // HEL-943 round 3: at least one panel with `metric_id` set (an HEL-292 aggregation
      // panel) is what drives section 9's `SELECT ... FROM metrics` -- the statement rounds
      // 1/2 of this gate never reached, because neither an empty database nor round 2's
      // first fixture pass exercised this branch. `metrics` is dropped by V94 itself, so this
      // must be read BEFORE migrating.
      val metricIdPanelCount = await(superDbPreV94.run(sql"SELECT count(*) FROM panels WHERE metric_id IS NOT NULL".as[Int].head))
      val alertRuleCount   = await(superDbPreV94.run(sql"SELECT count(*) FROM alert_rules".as[Int].head))
      val alertEventCount  = await(superDbPreV94.run(sql"SELECT count(*) FROM alert_events".as[Int].head))
      val binaryRefCount   = await(superDbPreV94.run(sql"SELECT count(*) FROM binary_refs".as[Int].head))
      val nonEmptyPatchSetCount = await(
        superDbPreV94.run(sql"SELECT count(*) FROM patch_set_applications WHERE edits <> '[]'::jsonb".as[Int].head)
      )
      withClue("Fixture sanity -- pipelines: ") { pipelineCount should be > 0 }
      withClue("Fixture sanity -- panels: ") { panelCount should be > 0 }
      withClue("Fixture sanity -- panels bound to an Output-producing type (drives the INSERT INTO outputs backfill): ") {
        boundPanelCount should be > 1 // multiple panels per pipeline, per the archived HEL-904 ordering note
      }
      withClue("Fixture sanity -- data_type_rows (drives the INSERT INTO node_snapshots backfill): ") {
        dataTypeRowCount should be > 0
      }
      withClue("Fixture sanity -- panels with metric_id set (drives the SELECT FROM metrics backfill branch): ") {
        metricIdPanelCount should be > 0
      }
      withClue("Fixture sanity -- alert_rules (drives the UPDATE alert_rules backfill): ") { alertRuleCount should be > 0 }
      withClue("Fixture sanity -- alert_events (drives the UPDATE alert_events backfill): ") { alertEventCount should be > 0 }
      withClue("Fixture sanity -- binary_refs (drives the UPDATE binary_refs backfill): ") { binaryRefCount should be > 0 }
      withClue("Fixture sanity -- patch_set_applications with non-empty edits (drives section 15's UPDATE/DELETE): ") {
        nonEmptyPatchSetCount should be > 0
      }

      // HEL-911 task 2.5/2.6: before/after row counts for ALL THREE legacy secondary-input
      // field names, on real dump-shaped data (task 2.7) -- not a mere "V97 was present in the
      // classpath" pass. `otherLegacyCountBefore` is the union field, `rightLegacyCountBefore`
      // the join field (the synthetic seed row above), `refLegacyCountBefore` the lookup field
      // (which alone covers the two known empty-id drafts, hel904-real-dump.sql:10163/:10230).
      otherLegacyCountBefore = await(superDbPreV94.run(sql"SELECT count(*) FROM pipeline_steps WHERE jsonb_exists(config::jsonb, 'otherDataSourceId')".as[Int].head))
      rightLegacyCountBefore = await(superDbPreV94.run(sql"SELECT count(*) FROM pipeline_steps WHERE jsonb_exists(config::jsonb, 'rightDataSourceId')".as[Int].head))
      refLegacyCountBefore   = await(superDbPreV94.run(sql"SELECT count(*) FROM pipeline_steps WHERE jsonb_exists(config::jsonb, 'referenceDataSourceId')".as[Int].head))
      withClue("Fixture sanity -- union rows carrying legacy otherDataSourceId (drives V97's union UPDATE): ") { otherLegacyCountBefore should be > 0 }
      withClue("Fixture sanity -- join rows carrying legacy rightDataSourceId (the seeded row; drives V97's join UPDATE): ") { rightLegacyCountBefore should be > 0 }
      withClue("Fixture sanity -- lookup rows carrying legacy referenceDataSourceId, including the two empty-id drafts (drives V97's lookup UPDATE): ") { refLegacyCountBefore should be > 0 }

      // HEL-911 task 2.3: byte-identical passthrough control -- a config V97 must NEVER touch
      // (a `compute` step, real dump row `bf7d6301-...`, no secondaryInput field at all).
      // Captured here, pre-migration, and compared byte-for-byte post-migration below.
      untouchedConfigBefore = await(
        superDbPreV94.run(sql"SELECT config FROM pipeline_steps WHERE id = 'bf7d6301-c5d1-48ea-8d42-0f83cc07c75a'".as[String].head)
      )
    } finally superDbPreV94.close()
    FlywayPreMigrationState(otherLegacyCountBefore, rightLegacyCountBefore, refLegacyCountBefore, untouchedConfigBefore, pipelineCountBeforeV98)
  }
}
