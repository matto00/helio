package com.helio.services.sources

import com.helio.api.protocols.pipelines.{CreatePipelineTransactionalOutputRequest, PipelineProposal, PipelineProposalSource}
import com.helio.domain.connectors.{ClaimBudget, PrincipalSlots, RowsHold, SchemaUnit, SchemaUnits, WeightedReadPool}
import com.helio.domain.model.{AuthenticatedUser, DataSourceId, DataSourceKind}
import com.helio.services.ServiceError
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._

import java.util.UUID
import scala.concurrent.Await
import scala.concurrent.duration._

/** HEL-2238 task 1.2 scenario (c): an apply with an inline SQL root AND an existing wide root, on a busy pool, is refused once and cleanly. The stored read's claim is
 *  taken last, after the SQL root's own read has handed its bytes back, so the request never holds one claim while waiting on another; and the refusal leaves no
 *  source behind and nothing held. The pool is the one the OPEN unit claims from (`SchemaUnit.sqlRowsClaim`), so it is the only seam a service-level spec can fill. */
class StoredRootHoldAndWaitSpec extends AnyWordSpec with Matchers with SqlDirectClaimFixture {

  private val Mib     = 1024L * 1024L
  private val Columns = 25000

  private def seedWide(user: AuthenticatedUser): DataSourceId = {
    val id = UUID.randomUUID().toString
    await(db.run(sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at, inferred_schema)
        VALUES ($id::uuid, ${s"wide-$id"}, 'dataset', '{"columns":[{"name":"name","type":"string"}],"rows":[["seed"]]}'::jsonb, ${user.id.value}::uuid, now(), now(),
                (SELECT jsonb_agg(jsonb_build_object('name', 'sleeper_f' || lpad(i::text, 7, '0'), 'type', 'integer', 'nullable', false) ORDER BY i)
                   FROM generate_series(1, $Columns) AS g(i)))"""))
    DataSourceId(id)
  }

  "an apply with an inline SQL root and an existing wide root, on a pool without room for the wide read" should {
    "answer one busy refusal, hold nothing while it waits, and leave no source behind" in {
      val user   = newUser()
      val wide   = seedWide(user)
      val pool   = new WeightedReadPool(12 * Mib)
      val unit   = new SchemaUnits(pool, new PrincipalSlots(10)).open(user.id.value)
      await(unit.open()) shouldBe Right(())
      val filler = new RowsHold(pool, ClaimBudget.perClaim(30.seconds))
      require(Await.result(filler.claim(pool.capacity - pool.inUse - 4 * Mib), 5.seconds), "the filler could not take the pool")
      val before   = pool.inUse
      val sources  = sourceCount(user)
      val sqlRoot  = PipelineProposalSource(None, Some(DataSourceKind.Sql), Some("Inline"), None, None, Some(sqlPayload()), None)
      val existing = PipelineProposalSource(Some(wide.value), None, None, None, None, None, None, Some("w"))
      val output   = CreatePipelineTransactionalOutputRequest(None, "table", "Out", None, Some("w"))
      val proposal = PipelineProposal("P", Vector(sqlRoot.copy(clientId = Some("s")), existing), Vector.empty, Vector(output))
      val s        = stack(sqlClaimOf(unit))
      val t0       = System.nanoTime()
      val out      = await(s.proposalService.apply(proposal, user, unit))
      ((System.nanoTime() - t0) / 1e6) should be < 5000.0
      out should matchPattern { case Left(ServiceError.ServiceUnavailable(_, _)) => }
      sourceCount(user) shouldBe sources
      pool.waiting shouldBe 0
      pool.inUse should be <= before
      filler.close()
      unit.close()
      pool.inUse shouldBe 0L
    }
  }

  private def sqlClaimOf(unit: SchemaUnit) = unit.sqlRowsClaim
}
