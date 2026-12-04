package com.helio.infrastructure.persistence

import com.helio.testkit.HelioRouteTest

import com.helio.domain.model.{AuditSource, AuthenticatedUser, CsvSource, CsvSourceConfig, DataSourceId, UserId}
import com.helio.services.sources.DataSourceService
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.time.Instant
import java.util.UUID

/** Part of the split of `V100ZeroRootGuardNonSuperuserSpec`: see V100ZeroRootGuardNonSuperuserSpec for the shared setup and rationale. */
class V100ZeroRootGuardPreCheckSpec extends AnyWordSpec with Matchers with HelioRouteTest with V100ZeroRootGuardSupport {

  // ── D9 harness (tasks 3.7b1, 3.7c-3.7f) -- service-level, two genuinely distinct pools ──────

  private def authUser(id: String): AuthenticatedUser = AuthenticatedUser(UserId(id), AuditSource.Ui, None)

  private def seedUserRaw(id: String): Unit = {
    val conn = freshConn()
    try {
      asPrivileged(conn)
      exec(conn, s"INSERT INTO users (id, email, created_at) VALUES ('$id'::uuid, 'v100-d9-$id@test.local', now()) ON CONFLICT (id) DO NOTHING")
    } finally conn.close()
  }

  /** Inserts a real CSV source owned by `sourceOwnerId`, with a real backing file, then binds it
   *  as a root of a pipeline owned by `pipelineOwnerId` (raw SQL, privileged connection -- ACL is
   *  not the thing under test here). When `pipelineOwnerId != sourceOwnerId` the resulting
   *  pipeline is INVISIBLE to `sourceOwnerId`'s own RLS-scoped view of its referencing pipelines,
   *  which is exactly the D9 fixture shape. Returns (dataSourceId, pipelineId, filePath). */
  private def seedRootedSource(sourceOwnerId: String, pipelineOwnerId: String, extraRootDsIds: Vector[String] = Vector.empty): (DataSourceId, String, String) = {
    seedUserRaw(sourceOwnerId)
    seedUserRaw(pipelineOwnerId)

    val filePath = s"v100-d9-${UUID.randomUUID()}.csv"
    await(fileSystem.write(filePath, "a,b\n1,2\n".getBytes))

    val source = CsvSource(
      id = DataSourceId(UUID.randomUUID().toString),
      name = "v100-d9-source",
      ownerId = UserId(sourceOwnerId),
      createdAt = Instant.now(),
      updatedAt = Instant.now(),
      config = CsvSourceConfig(path = filePath)
    )
    await(dataSourceRepo.insert(source, authUser(sourceOwnerId)))

    val pid = UUID.randomUUID().toString
    val conn = freshConn()
    try {
      asPrivileged(conn)
      exec(conn, s"INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ('$pid', 'v100-d9-pipeline', '$pipelineOwnerId'::uuid, now(), now())")
      exec(conn, s"INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ('${UUID.randomUUID()}', '$pid', '${source.id.value}', 0)")
      for ((extraDs, idx) <- extraRootDsIds.zipWithIndex)
        exec(conn, s"INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ('${UUID.randomUUID()}', '$pid', '$extraDs', ${idx + 1})")
    } finally conn.close()

    (source.id, pid, filePath)
  }

  private def seedBareSource(ownerId: String): DataSourceId = {
    seedUserRaw(ownerId)
    val filePath = s"v100-d9-extra-${UUID.randomUUID()}.csv"
    await(fileSystem.write(filePath, "x\n1\n".getBytes))
    val source = CsvSource(
      id = DataSourceId(UUID.randomUUID().toString),
      name = "v100-d9-extra-source",
      ownerId = UserId(ownerId),
      createdAt = Instant.now(),
      updatedAt = Instant.now(),
      config = CsvSourceConfig(path = filePath)
    )
    await(dataSourceRepo.insert(source, authUser(ownerId)))
    source.id
  }

  "the D9 privileged, count-only pre-check in DataSourceService.delete" should {

    "3.7c divergence gate: a sole-root pipeline invisible to the caller's own RLS-scoped check is still refused, and the file survives" in {
      val callerId   = UUID.randomUUID().toString
      val strangerId = UUID.randomUUID().toString
      val (dsId, _, filePath) = seedRootedSource(sourceOwnerId = callerId, pipelineOwnerId = strangerId)

      // Fixture liveness (mandatory, design D10): without this, a fixture that drifts back into
      // visibility would silently downgrade this gate into a re-test of the visible path.
      val refs = await(dataSourceRepo.findReferences(dsId, authUser(callerId)))
      withClue("fixture liveness -- the caller must be able to SEE nothing yet the pipeline must be counted: ") {
        refs.pipelines shouldBe empty
        refs.hiddenPipelineCount shouldBe 1
      }

      val result = await(service.delete(dsId, authUser(callerId)))
      result.isLeft shouldBe true
      result.left.toOption.get.conflict shouldBe defined

      await(fileSystem.exists(filePath)) shouldBe true
    }

    "3.7d non-disclosure gate: the invisible-pipeline 409 names no pipeline id or name" in {
      val callerId   = UUID.randomUUID().toString
      val strangerId = UUID.randomUUID().toString
      val (dsId, pid, _) = seedRootedSource(sourceOwnerId = callerId, pipelineOwnerId = strangerId)

      val refs = await(dataSourceRepo.findReferences(dsId, authUser(callerId)))
      refs.pipelines shouldBe empty // fixture liveness, mandatory
      refs.hiddenPipelineCount shouldBe 1

      val result = await(service.delete(dsId, authUser(callerId)))
      val conflict = result.left.toOption.get.conflict.get

      conflict.reason should not include pid
      conflict.resourceId should not be pid
      conflict.resourceName should not include "v100-d9-pipeline"
      result.left.toOption.get.err.message should not include pid

      // No log line is emitted on this specific branch (unlike the race-path recover, which
      // does `log.warn`) -- stated plainly rather than asserted against silence, per task 3.7d.
    }

    "3.7e regression gate: a VISIBLE blocking pipeline still produces the named 409" in {
      val ownerId = UUID.randomUUID().toString
      val (dsId, pid, _) = seedRootedSource(sourceOwnerId = ownerId, pipelineOwnerId = ownerId)

      val result = await(service.delete(dsId, authUser(ownerId)))
      val conflict = result.left.toOption.get.conflict.get

      conflict.reason should include(pid)
      conflict.reason should include("v100-d9-pipeline")
      conflict.resourceKind shouldBe "data_source"
      conflict.resourceId shouldBe dsId.value
    }

    "3.7f HEL-989 any-reference: a source that is one of SEVERAL roots of an INVISIBLE pipeline is refused with no identity leaked, file survives" in {
      val callerId   = UUID.randomUUID().toString
      val strangerId = UUID.randomUUID().toString
      val secondRootDs = seedBareSource(strangerId)
      val (dsId, pid, filePath) = seedRootedSource(sourceOwnerId = callerId, pipelineOwnerId = strangerId, extraRootDsIds = Vector(secondRootDs.value))

      val refs = await(dataSourceRepo.findReferences(dsId, authUser(callerId)))
      refs.pipelines shouldBe empty // fixture liveness
      refs.hiddenPipelineCount shouldBe 1

      val result = await(service.delete(dsId, authUser(callerId)))
      val conflict = result.left.toOption.get.conflict.get
      conflict.pipelines shouldBe empty
      conflict.reason should not include pid
      conflict.reason should not include "v100-d9-pipeline"

      await(fileSystem.exists(filePath)) shouldBe true
    }
  }
}
