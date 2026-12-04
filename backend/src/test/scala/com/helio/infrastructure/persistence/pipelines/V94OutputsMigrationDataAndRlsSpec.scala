package com.helio.infrastructure.persistence.pipelines

import com.helio.domain._
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

/** Part of the split of `V94OutputsMigrationSpec`: see V94OutputsMigrationSpec for the shared setup and rationale. */
class V94OutputsMigrationDataAndRlsSpec extends AnyWordSpec with Matchers with V94OutputsMigrationFixture {

  "V94 data migration step 2.9(a) (companion types -> inferred_schema)" should {
    "fold a real single-companion source's fields into data_sources.inferred_schema, in {name, type} shape, order preserved" in {
      val expected = companionFieldsBeforeCapture.parseJson.asInstanceOf[JsArray].elements.map { elem =>
        val o = elem.asJsObject
        JsObject("name" -> o.fields("name"), "type" -> o.fields("dataType"))
      }
      val schema = await(superDb.run(
        sql"SELECT inferred_schema::text FROM data_sources WHERE id = $singleCompanionSourceId".as[String].head
      ))
      schema.parseJson shouldBe JsArray(expected)
    }
  }

  "V94 data migration step 2.9(g) (computed_fields -> compute pipeline steps)" should {
    "create exactly one compute step per computed field, in order, config-mapped, attached as a trunk-extending sibling chain off the original trunk-last step" in {
      computedFieldsBeforeCapture should not be empty

      computedFieldsBeforeCapture.foreach { case (dataTypeId, pipelineId, fieldsJson) =>
        withClue(s"data type $dataTypeId (pipeline $pipelineId): ") {
          val fields = fieldsJson.parseJson.asInstanceOf[JsArray].elements
          val originalTrunkLast = trunkLastByPipelineCapture.getOrElse(pipelineId, None)

          var expectedParent = originalTrunkLast
          fields.zipWithIndex.foreach { case (elem, seq) =>
            val o = elem.asJsObject
            val stepId = s"hel904-compute-$dataTypeId-$seq"
            val row = await(superDb.run(
              sql"SELECT op, config::text, parent_step_id, position FROM pipeline_steps WHERE id = $stepId"
                .as[(String, String, Option[String], Int)].headOption
            ))
            row shouldBe defined
            val (op, config, parentStepId, position) = row.get
            op shouldBe "compute"
            parentStepId shouldBe expectedParent
            // HEL-904 binding ruling (2026-08-31): the FIRST compute step
            // (seq = 0) attaches directly to the pipeline's ORIGINAL
            // trunk-last step, which has no genuine trunk continuation --
            // exactly the same "no existing children" trap section 9's
            // aggregate tail guards against -- so it must land at
            // position >= 1 (in practice exactly 1, since it is the sole
            // child), never 0, or PipelineStepRepository.trunkOf would
            // wrongly walk into it. Every LATER hop in the chain (seq > 0)
            // attaches to a step this SAME migration just created, which is
            // never reachable from trunkOf regardless of its own position,
            // so it stays at position 0 (the sole child of its own
            // dedicated parent).
            if (seq == 0) position should be >= 1 else position shouldBe 0

            val expectedConfig = JsObject(
              "column" -> o.fields("name"),
              "expression" -> o.fields("expression"),
              "type" -> o.fields("dataType")
            )
            config.parseJson shouldBe expectedConfig

            expectedParent = Some(stepId)
          }
        }
      }
    }
  }

  "V94 data migration step 2.9(d)/(f) (orphan pipeline-output types -> table Output; alert rules -> target_output_id)" should {
    "create exactly one table Output for the real orphan type, and resolve the seeded alert rule to it" in {
      val outputId = s"hel904-orphan-output-$orphanTypeId"
      val kind = await(superDb.run(sql"SELECT kind FROM outputs WHERE id = $outputId".as[String].head))
      kind shouldBe "table"

      val targetOutputId = await(superDb.run(
        sql"SELECT target_output_id FROM alert_rules WHERE id = 'hel904-rule-real-orphan'".as[Option[String]].head
      ))
      targetOutputId shouldBe Some(outputId)
    }

    "resolve the seeded real-bound alert rule to the lowest-position Output on its pipeline's node" in {
      val trunkLast = trunkLastByPipelineCapture.getOrElse(alertPipelineId, None)
      val expectedOutputId = await(superDb.run(
        trunkLast match {
          case Some(nodeId) =>
            sql"""SELECT id FROM outputs WHERE pipeline_id = $alertPipelineId AND node_step_id = $nodeId
                  ORDER BY position ASC, id ASC LIMIT 1""".as[String].head
          case None =>
            sql"""SELECT id FROM outputs WHERE pipeline_id = $alertPipelineId AND node_step_id IS NULL
                  ORDER BY position ASC, id ASC LIMIT 1""".as[String].head
        }
      ))
      val targetOutputId = await(superDb.run(
        sql"SELECT target_output_id FROM alert_rules WHERE id = 'hel904-rule-real-bound'".as[Option[String]].head
      ))
      targetOutputId shouldBe Some(expectedOutputId)
    }
  }

  "V94 data migration step 2.9(e) (data_type_rows -> node_snapshots)" should {
    "preserve row-for-row equality for EVERY pipeline that had data_type_rows, onto its ORIGINAL last-trunk-step" in {
      // Only data_type_rows whose data_type_id was STILL some live pipeline's
      // output_data_type_id at migration time get carried forward -- the
      // migration's own INSERT ... SELECT (section 11) is an INNER JOIN
      // against `pipelines`, so a dangling data_type_rows entry (e.g. left
      // behind by a since-deleted pipeline) is correctly, silently dropped,
      // not an error. Real dev data has exactly this shape -- confirmed
      // empirically this cycle (37 live groups out of 44 raw data_type_id
      // groups before filtering).
      val byDataType = dataTypeRowsBeforeCapture.groupBy(_._1).filter { case (dtId, _) => pipelineOutputTypeIdsCapture.contains(dtId) }
      byDataType.nonEmpty shouldBe true

      val actualByPipelineNode = await(superDb.run(
        sql"SELECT pipeline_id, node_step_id, row_index, data::text FROM node_snapshots"
          .as[(String, Option[String], Int, String)]
      )).groupBy { case (pid, node, _, _) => (pid, node) }
        .view.mapValues(_.map { case (_, _, idx, data) => (idx, data.parseJson) }.sortBy(_._1)).toMap

      // Resolve each data_type_id's OWNING pipeline directly (captured
      // before the migration dropped `pipelines.output_data_type_id`), then
      // assert its rows landed, row-for-row, under exactly
      // (pipeline_id, that pipeline's ORIGINAL trunk-last step) -- for
      // EVERY live pipeline that had data_type_rows, not just a hand-picked
      // one or two.
      byDataType.foreach { case (dataTypeId, rows) =>
        val pipelineId = pipelineByOutputTypeIdCapture(dataTypeId)
        val expectedNode = trunkLastByPipelineCapture.getOrElse(pipelineId, None)
        withClue(s"data_type_id=$dataTypeId pipeline_id=$pipelineId node=$expectedNode: ") {
          val actualRows = actualByPipelineNode.getOrElse((pipelineId, expectedNode), Vector.empty)
          val expectedRows = rows.map { case (_, idx, data) => (idx, data.parseJson) }.sortBy(_._1)
          actualRows shouldBe expectedRows
        }
      }
    }
  }


  "V94 outputs/node_snapshots RLS (task 2.13)" should {
    def liveCtx: DbContext = new DbContext(appDb, privilegedDb)

    "deny a non-owner from seeing another owner's Output (fails closed by default), and allow the real owner" in {
      // `manyStepsPipelineId`'s owner, resolved post-migration (owner_id is
      // never dropped from `pipelines`).
      val ownerId = await(superDb.run(sql"SELECT owner_id::text FROM pipelines WHERE id = $manyStepsPipelineId".as[String].head))

      await(privilegedDb.run(
        sqlu"""INSERT INTO outputs (id, pipeline_id, node_step_id, owner_id, name, kind, root_id)
               VALUES ('hel904-rls-output-1', $manyStepsPipelineId, NULL, $ownerId::uuid, 'Table', 'table', $manyStepsPipelineId)"""
      ))

      val asOwner = await(liveCtx.withUserContext(ownerId)(
        sql"SELECT id FROM outputs WHERE id = 'hel904-rls-output-1'".as[String]
      ))
      asOwner shouldBe Vector("hel904-rls-output-1")

      val asOther = await(liveCtx.withUserContext(unrelatedUserId)(
        sql"SELECT id FROM outputs WHERE id = 'hel904-rls-output-1'".as[String]
      ))
      asOther shouldBe empty
    }

    "prove itself red: dropping the outputs_select policy exposes no rows even to the owner, restoring it restores access" in {
      val ownerId = await(superDb.run(sql"SELECT owner_id::text FROM pipelines WHERE id = $manyStepsPipelineId".as[String].head))
      await(superDb.run(sqlu"DROP POLICY outputs_select ON outputs"))
      val asOwnerNoPolicy = await(liveCtx.withUserContext(ownerId)(
        sql"SELECT id FROM outputs WHERE id = 'hel904-rls-output-1'".as[String]
      ))
      asOwnerNoPolicy shouldBe empty

      await(superDb.run(sqlu"""
        CREATE POLICY outputs_select ON outputs
          FOR SELECT
          USING (helio_can_access_pipeline(pipeline_id))
      """))
      val asOwnerRestored = await(liveCtx.withUserContext(ownerId)(
        sql"SELECT id FROM outputs WHERE id = 'hel904-rls-output-1'".as[String]
      ))
      asOwnerRestored shouldBe Vector("hel904-rls-output-1")
    }

    "deny a non-owner from seeing another owner's node_snapshots rows, allow the owner" in {
      val ownerId = await(superDb.run(sql"SELECT owner_id::text FROM pipelines WHERE id = $alertPipelineId".as[String].head))
      val asOwner = await(liveCtx.withUserContext(ownerId)(
        sql"SELECT 1 FROM node_snapshots WHERE pipeline_id = $alertPipelineId".as[Int]
      ))
      val asOther = await(liveCtx.withUserContext(unrelatedUserId)(
        sql"SELECT 1 FROM node_snapshots WHERE pipeline_id = $alertPipelineId".as[Int]
      ))
      asOther shouldBe empty
      // `alertPipelineId` genuinely has >= 1 node_snapshots row post-migration
      // (verified against the real fixture) -- assert the owner-read side is
      // non-vacuous too, not just "denial happened".
      asOwner should not be empty
    }

    "prove itself red for node_snapshots too: dropping the node_snapshots_select policy exposes no rows even to the owner, restoring it restores access" in {
      val ownerId = await(superDb.run(sql"SELECT owner_id::text FROM pipelines WHERE id = $alertPipelineId".as[String].head))
      await(superDb.run(sqlu"DROP POLICY node_snapshots_select ON node_snapshots"))
      val asOwnerNoPolicy = await(liveCtx.withUserContext(ownerId)(
        sql"SELECT 1 FROM node_snapshots WHERE pipeline_id = $alertPipelineId".as[Int]
      ))
      asOwnerNoPolicy shouldBe empty

      await(superDb.run(sqlu"""
        CREATE POLICY node_snapshots_select ON node_snapshots
          FOR SELECT
          USING (helio_can_access_pipeline(pipeline_id))
      """))
      val asOwnerRestored = await(liveCtx.withUserContext(ownerId)(
        sql"SELECT 1 FROM node_snapshots WHERE pipeline_id = $alertPipelineId".as[Int]
      ))
      asOwnerRestored should not be empty
    }

    "allow a granted (non-owner) user to read node_snapshots via the sharing branch, deny before the grant exists" in {
      val beforeGrant = await(liveCtx.withUserContext(granteeId)(
        sql"SELECT 1 FROM node_snapshots WHERE pipeline_id = $alertPipelineId".as[Int]
      ))
      beforeGrant shouldBe empty

      await(privilegedDb.run(
        sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
               VALUES ('pipeline', $alertPipelineId, $granteeId::uuid, 'viewer', now())"""
      ))

      val afterGrant = await(liveCtx.withUserContext(granteeId)(
        sql"SELECT 1 FROM node_snapshots WHERE pipeline_id = $alertPipelineId".as[Int]
      ))
      afterGrant should not be empty
    }

    "allow a granted (non-owner) user to read outputs via the sharing branch, deny before the grant exists" in {
      val beforeGrant = await(liveCtx.withUserContext(granteeId)(
        sql"SELECT id FROM outputs WHERE id = 'hel904-rls-output-1'".as[String]
      ))
      beforeGrant shouldBe empty

      await(privilegedDb.run(
        sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
               VALUES ('pipeline', $manyStepsPipelineId, $granteeId::uuid, 'viewer', now())"""
      ))

      val afterGrant = await(liveCtx.withUserContext(granteeId)(
        sql"SELECT id FROM outputs WHERE id = 'hel904-rls-output-1'".as[String]
      ))
      afterGrant shouldBe Vector("hel904-rls-output-1")
    }
  }
}
