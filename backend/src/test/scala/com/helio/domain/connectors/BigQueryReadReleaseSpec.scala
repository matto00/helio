package com.helio.domain.connectors

import com.helio.domain.engine.{InProcessPipelineEngine, SourceReadLimitException, SourceReadLimits}
import com.helio.domain.model.{BigQuerySource, BigQuerySourceConfig, DataSourceId}
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.{SourceReadRefusal, ServiceError}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.nio.file.Paths
import java.time.Instant
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext}

/** HEL-2211: every ending of a BigQuery read gives back the slots, the body and parse reservations and the rows pool; preview and inference are
 *  limited and counted like a run; a run over a BigQuery root reports the named limit. */
class BigQueryReadReleaseSpec extends AnyWordSpec with Matchers with BigQueryReadSupport {

  private val Big = 50000 // characters of a large cell: about 100 KB estimated

  private def query(pages: Int, perPage: Int, chars: Int, onPage: Seen => Unit = _ => ()) =
    queryScript(pages, onPage)(n => (textSchema, pageRows(n, perPage, chars)))

  /** Runs one read to its end on `pools` and returns the result, then checks that everything was given back. */
  private def endsClean(pools: Pools, d: BigQueryConnectorDriver, config: BigQuerySourceConfig = cfg(), maxRows: Int = 100): Either[String, FetchOutcome] = {
    val result = fetch(d, config, maxRows)
    awaitIdle(pools)
    withClue(s"pools after the read (body, parse, rows, principals, slots) = ${pools.inUse}: ")(pools.idle shouldBe true)
    result
  }

  "a standalone read" should {
    "give everything back after success" in {
      val pools = new Pools()
      reset(query(2, 3, 5))
      endsClean(pools, new PooledDriver(pools)).isRight shouldBe true
    }

    "give everything back after the total limit, in query and table mode" in {
      for (config <- Seq(cfg(), tableConfig)) {
        val pools = new Pools()
        reset(if (config == tableConfig) tableScript(5)(n => pageRows(n, 3, Big)) else query(5, 3, Big))
        endsClean(pools, new PooledDriver(pools, budget = 300000L), config) shouldBe Left(SourceReadLimits.BigQueryTotalMessage)
      }
    }

    "give everything back when the rows pool is full" in {
      val pools = new Pools(rows = new WeightedReadPool(250000L))
      reset(query(5, 3, Big))
      endsClean(pools, new PooledDriver(pools)) shouldBe Left(SourceReadLimits.SourceRowsBusyMessage)
    }

    "give everything back after an API error on a later page" in {
      val pools = new Pools()
      reset(s => if (s.method == "GET") jsonStatus(500, """{"error":{"message":"boom"}}""") else query(3, 3, 5)(s))
      val result = endsClean(pools, new PooledDriver(pools))
      result.left.toOption.get should startWith("BigQuery request failed: HTTP 500")
    }

    "give everything back after a page over the page limit, with advice that fits BigQuery" in {
      val pools = new Pools()
      reset(queryScript(1)(_ => (textSchema, rowsOf(textRow(1, 9 * 1024 * 1024)))))
      val result = endsClean(pools, new PooledDriver(pools)).left.toOption.get
      result shouldBe SourceReadLimits.BigQueryPageMessage
      SourceReadLimits.isLimitError(result) shouldBe true
      result should not include "maxResponseBytes"
    }

    "give everything back after a page too dense to parse" in {
      val pools  = new Pools(budgetBytes = 1000L)
      reset(query(1, 3, 5))
      endsClean(pools, new PooledDriver(pools)).left.toOption.get should startWith("The response is too dense to read safely")
    }

    "give everything back at the deadline, even while a request is still in flight" in {
      val pools = new Pools()
      reset(query(3, 3, 5, onPage = s => if (pageNumber(s) == 2) Thread.sleep(3500)))
      endsClean(pools, new PooledDriver(pools, total = 2.seconds)) shouldBe Left("BigQuery query did not finish within 2 s")
    }
  }

  "a read that reaches its deadline" should {
    "drop the rows it holds while a request is still in flight" in {
      val pools = new Pools()
      @volatile var held: BigQueryHeldRows = null
      @volatile var heldAtPageTwo = -1
      reset(query(3, 3, 5, onPage = s => if (pageNumber(s) == 2) { heldAtPageTwo = held.size; Thread.sleep(3500) }))
      val result = fetch(new PooledDriver(pools, total = 2.seconds, onHeld = h => held = h), cfg())
      result shouldBe Left("BigQuery query did not finish within 2 s")
      heldAtPageTwo shouldBe 3 // page one's rows were held while page two was awaited
      held.size shouldBe 0     // and dropped at the deadline, before the stalled request ended
      awaitIdle(pools); pools.idle shouldBe true
    }
  }

  "a preview and a schema inference" should {
    "be limited by the total and charged to the rows pool before the next page, like a run" in {
      val pools = new Pools()
      @volatile var atPageTwo = 0L
      reset(query(5, 3, Big, onPage = s => if (pageNumber(s) == 2 && atPageTwo == 0L) atPageTwo = pools.rows.inUse))
      val preview = endsClean(pools, new PooledDriver(pools, budget = 500000L), maxRows = 10)
      preview shouldBe Left(SourceReadLimits.BigQueryTotalMessage)
      atPageTwo should be > SourceReadLimits.bigQueryClaimBytes(11) // page one's rows, counted before page two was asked for

      atPageTwo = 0L
      val infer = Await.result(new PooledDriver(pools, budget = 500000L).inferSchemaFor(cfg(), caller.id), 30.seconds)
      infer shouldBe Left(SourceReadLimits.BigQueryTotalMessage)
      atPageTwo should be > 0L
      awaitIdle(pools); pools.idle shouldBe true
    }

    "answer 422 for the total limit and 503 when the pool is busy" in {
      SourceReadRefusal.connectorFailure(SourceReadLimits.BigQueryTotalMessage) shouldBe ServiceError.UnprocessableEntity(SourceReadLimits.BigQueryTotalMessage)
      SourceReadRefusal.connectorFailure(SourceReadLimits.BigQueryPageMessage) shouldBe ServiceError.UnprocessableEntity(SourceReadLimits.BigQueryPageMessage)
      SourceReadRefusal.connectorFailure(SourceReadLimits.SourceRowsBusyMessage) shouldBe a[ServiceError.ServiceUnavailable]
      SourceReadRefusal.connectorFailure(SourceReadLimits.PerPrincipalBusyMessage) shouldBe a[ServiceError.ServiceUnavailable]
    }
  }

  "a run over a BigQuery root" should {
    val source = BigQuerySource(DataSourceId("bq-1"), "My BQ", caller.id, Instant.now(), Instant.now(), cfg())

    "report the named limit message when the rows pass the total" in {
      val pools  = new Pools()
      reset(query(5, 3, Big))
      val engine = new InProcessPipelineEngine(new LocalFileSystem(Paths.get("/")), bigQuery = new PooledDriver(pools, budget = 300000L))(ExecutionContext.global)
      val err    = Await.ready(engine.loadRowsWithStats(source, null), 30.seconds).value.get.failed.get
      err shouldBe a[SourceReadLimitException]
      err.getMessage shouldBe s"""Source "My BQ": ${SourceReadLimits.BigQueryTotalMessage}"""
      awaitIdle(pools); pools.idle shouldBe true
    }

    "claim for the group exactly what the driver claims for itself" in {
      val engine = new InProcessPipelineEngine(new LocalFileSystem(Paths.get("/")))(ExecutionContext.global)
      val capped = source.copy(config = cfg(rowCap = Some(25000)))
      engine.rootClaim(source, None) shouldBe SourceReadLimits.bigQueryClaimBytes(SourceReadLimits.DefaultRowCap + 1)
      engine.rootClaim(capped, None) shouldBe SourceReadLimits.bigQueryClaimBytes(25001)
      engine.rootClaim(capped, None) shouldBe SourceReadLimits.BigQueryReadBudgetBytes // a 25,000-row read claims no more than its own limit
      // The driver's own claim, seen from the rows pool when its first request arrives (nothing is charged yet), at the same cap.
      for (s <- Seq(source, capped)) {
        val pools = new Pools()
        @volatile var claimed = -1L
        reset(sc => { if (claimed < 0) claimed = pools.rows.inUse; query(1, 1, 5)(sc) })
        val cap = SourceReadLimits.rowCap(s).toOption.get
        fetch(new PooledDriver(pools), s.config, cap)
        claimed shouldBe engine.rootClaim(s, None)
      }
    }
  }
}
