package com.helio.services.pipelines

import com.helio.api.protocols.pipelines.PipelineProposal
import com.helio.domain.connectors.LargeReadGate
import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.DataSourceId
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.{OutputRepository, PipelineRepository, PipelineRootRepository, PipelineRunRepository, PipelineStepRepository}
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.ServiceError
import com.helio.services.hooks.HookTriggerService
import com.helio.services.ratelimit.SourceFetchBudget
import com.helio.services.sources.{ContentSourceSupport, DataSourceService, SourceService}
import com.helio.testsupport.PagingRunHarness
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.net.InetAddress
import java.nio.file.Paths
import scala.concurrent.duration.DurationInt
import scala.concurrent.Promise

/** HEL-1964: the proposal analyze, proposal apply and hook trigger routes answer one status per source-read refusal class, curated message in full:
 *  422 for `maxRequests`, a body over the limit and a SQL over-buffer read; 503 with a retry-after when busy. An apply whose existing-`sourceId` root is refused at
 *  run time rolls back and answers the run's error (an inline root keeps its `201` blocked shape, covered elsewhere). */
class ProposalReadLimitStatusSpec extends AnyWordSpec with Matchers with PagingRunHarness {

  private val gate = new LargeReadGate(permits = 1, acquireTimeout = 300.millis)
  override protected def largeReadGate: LargeReadGate = gate

  private val tenMiB  = 10L * 1024L * 1024L
  private val bodyMsg = "The response body is larger than the 8388608-byte limit; raise the source's maxResponseBytes (at most 16777216) or narrow the response"
  private val maxReq  = "Pagination did not finish within maxRequests (2 requests) and the source has more pages; raise maxRequests (at most 100) or narrow the query"
  private val endless = """{"style":"page","pageSizeParam":"size","pageSize":5,"maxRequests":2}"""
  private val sqlMsg  = SourceReadLimits.sqlPostgresFetchMessage(SourceReadLimits.SqlFetchBufferBytes)

  private def wide(n: Int, width: Int): String = (1 to n).map(i => s"""{"id":$i,"pad":"${"x" * width}"}""").mkString("[", ",", "]")
  extraBodies.put("/body9mib", _ => wide(9000, 1000))
  extraBodies.put("/endless", _ => objs(1 to 5))
  extraBodies.put("/rows10", _ => objs(1 to 10))

  private val admitLocalhost: (String, InetAddress) => Boolean =
    (host, addr) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr)

  private lazy val ctx = new DbContext(db, db)
  private lazy val sqlSourceService = new SourceService(dataSourceRepo, driver, connectorRepo = stubConnectorRepo, sqlResolveHost = ContentSourceSupport.defaultResolveHost, sqlIsBlocked = admitLocalhost)
  private lazy val pipelineRepo = new PipelineRepository(ctx, dataSourceRepo)
  private lazy val pipelineService = new PipelineService(
    pipelineRepo, new PipelineStepRepository(ctx), dataSourceRepo, connector = driver, outputRepo = new OutputRepository(ctx),
    pipelineRootRepo = new PipelineRootRepository(ctx), sourceService = sqlSourceService,
    dataSourceService = new DataSourceService(dataSourceRepo, new LocalFileSystem(Paths.get("/")))
  )
  private lazy val proposalService = new PipelineProposalService(
    sourceService, new DataSourceService(dataSourceRepo, new LocalFileSystem(Paths.get("/"))), pipelineService, service, dataSourceRepo,
    new OutputRepository(ctx), SourceFetchBudget.default()
  )

  private def proposalOf(root: String): PipelineProposal =
    s"""{"pipelineName":"limits","roots":[$root],"steps":[],"outputs":[]}""".parseJson.convertTo[PipelineProposal]

  private def restRoot(path: String, extra: String = ""): String =
    s"""{"type":"rest_api","name":"inline-$path","config":{"url":"http://localhost:$port/$path","method":"GET"$extra}}"""

  private def sqlRoot(query: String): String =
    s"""{"type":"sql","name":"inline-sql","config":{"dialect":"postgresql","host":"localhost","port":${embeddedPostgres.getPort},"database":"postgres","user":"postgres","password":"postgres","query":"$query","tlsMode":"insecure"}}"""

  private def existing(id: DataSourceId): String = s"""{"sourceId":"${id.value}"}"""

  private def holding[A](body: => A): A = {
    val held  = Promise[Either[String, Unit]]()
    val gated = gate.withPermit(tenMiB, 8L * 1024L * 1024L)(held.future)
    try body finally { held.success(Right(())); await(gated) }
  }

  "POST /api/pipelines/analyze-proposal" should {
    "answer 422 for a bare-url REST root whose body is over the limit" in {
      await(pipelineService.analyzeProposal(proposalOf(restRoot("body9mib")), dummyUser)) shouldBe Left(ServiceError.UnprocessableEntity(bodyMsg))
    }

    "answer 422 for a connectorId REST root whose body is over the limit" in {
      val root = """{"type":"rest_api","name":"inline-cid","config":{"connectorId":"c-plain","endpoint":"/body9mib","method":"GET"}}"""
      await(pipelineService.analyzeProposal(proposalOf(root), dummyUser)) shouldBe Left(ServiceError.UnprocessableEntity(bodyMsg))
    }

    "answer 422 for a SQL root whose rows are over the fetch limit" in {
      await(pipelineService.analyzeProposal(proposalOf(sqlRoot("select repeat(md5('w3'), 3276800) as t")), dummyUser)) shouldBe Left(ServiceError.UnprocessableEntity(sqlMsg))
    }
  }

  "POST /api/pipelines/apply-proposal and POST /api/proposals/apply" should {
    "answer 422 with the curated maxRequests message for an existing-sourceId root refused at run time" in {
      val (_, ds) = seedWith("/endless", Some(endless), None, "")
      val result  = await(proposalService.apply(proposalOf(existing(ds)), dummyUser))
      result shouldBe Left(ServiceError.UnprocessableEntity(s"""Source "paged-endless": $maxReq"""))
    }

    "answer 503 with the retry-after for an existing-sourceId root that is busy" in {
      val (_, ds) = seedWith("/rows10", None, None, s""","maxResponseBytes":$tenMiB""")
      holding {
        await(proposalService.apply(proposalOf(existing(ds)), dummyUser)) shouldBe
          Left(ServiceError.ServiceUnavailable(s"""Source "paged-rows10": ${LargeReadGate.BusyMessage}""", SourceReadLimits.BusyRetryAfterSeconds))
      }
    }
  }

  "POST /api/hooks/pipelines/:id/trigger" should {
    "answer 422 with the curated maxRequests message" in {
      val (pid, _) = seedWith("/endless", Some(endless), None, "")
      val hook     = new HookTriggerService(service, new PipelineRunRepository(ctx), pipelineRepo)
      await(hook.trigger(pid, dummyUser, None)) shouldBe Left(ServiceError.UnprocessableEntity(s"""Source "paged-endless": $maxReq"""))
    }

    "answer 503 with the retry-after when busy" in {
      val (pid, _) = seedWith("/rows10", None, None, s""","maxResponseBytes":$tenMiB""")
      val hook     = new HookTriggerService(service, new PipelineRunRepository(ctx), pipelineRepo)
      holding {
        await(hook.trigger(pid, dummyUser, None)) shouldBe
          Left(ServiceError.ServiceUnavailable(s"""Source "paged-rows10": ${LargeReadGate.BusyMessage}""", SourceReadLimits.BusyRetryAfterSeconds))
      }
    }
  }
}
