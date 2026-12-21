package com.helio.services.sources

import com.helio.api.protocols.sources.{CreateSourceRequest, RestApiConfigPayload}
import com.helio.domain.connectors.{ConnectorResolveContext, LargeReadGate}
import com.helio.domain.model.{DataSourceKind, RestApiConfig}
import com.helio.testsupport.PagingRunHarness
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import scala.concurrent.duration.DurationInt
import scala.concurrent.{ExecutionContext, Future, Promise}
import scala.jdk.CollectionConverters._

/** HEL-1012 D5/D6: the per-source body limit and the large-read permit on every NON-run read path of a source: preview (`fetchExtract`), create and
 *  infer through a connectorId (`inferSchema`, `inferSchemaForConnector`, the test connection), and the bare-url infer and test (`RestEphemeral`).
 *  The 9 MiB stub body is over the 8 MiB default and under the raised 10 MiB limit, so each path either reads it (opted in) or refuses it (not). */
class RowCapReadPathsSpec extends AnyWordSpec with Matchers with PagingRunHarness {

  private val recordingGate = new LargeReadGate(permits = 1, acquireTimeout = 300.millis) {
    override def withPermit[A](limit: Long, systemDefault: Long)(read: => Future[Either[String, A]])(implicit ec: ExecutionContext): Future[Either[String, A]] =
      super.withPermit(limit, systemDefault) {
        if (limit > systemDefault) log.add("ACQUIRED")
        val f = read
        // RELEASED is logged inside the read future's own chain (as RowCapRunSpec does, HEL-1971), so whoever awaits the gate's future observes it
        // only after RELEASED is in the log; an unawaited `onComplete` raced the test's read of the log.
        if (limit > systemDefault)
          f.transform { done =>
            log.add("RELEASED")
            done
          }
        else f
      }
  }
  override protected def largeReadGate: LargeReadGate = recordingGate

  private val tenMiB    = 10L * 1024L * 1024L
  private val Busy      = "Server busy with other large source reads"
  private def wide(n: Int, width: Int): String = (1 to n).map(i => s"""{"id":$i,"pad":"${"x" * width}"}""").mkString("[", ",", "]")
  extraBodies.put("/body9mib", _ => wide(9000, 1000))

  private def byConnector(raised: Boolean): RestApiConfigPayload =
    RestApiConfigPayload(connectorId = Some("c-plain"), endpoint = Some("/body9mib"), maxResponseBytes = if (raised) Some(JsNumber(tenMiB)) else None)
  private def byUrl(raised: Boolean): RestApiConfigPayload =
    RestApiConfigPayload(url = Some(s"http://localhost:$port/body9mib"), maxResponseBytes = if (raised) Some(JsNumber(tenMiB)) else None)
  private def restConfig(raised: Boolean): RestApiConfig =
    RestApiConfig(connectorId = "c-plain", endpoint = "/body9mib", maxResponseBytes = if (raised) Some(tenMiB) else None)

  private def holding[A](body: => A): A = {
    val held = Promise[Either[String, Unit]]()
    val gated = recordingGate.withPermit(tenMiB, 8L * 1024L * 1024L)(held.future)
    // The permit's RELEASED entry is awaited before the next test clears the log (an unawaited release leaked into it).
    try body finally { held.success(Right(())); await(gated) }
  }

  "preview of a source" should {
    "read a 9 MiB body when opted in and refuse it at the default" in {
      val (_, raised) = seedWith("/body9mib", None, None, s""","maxResponseBytes":$tenMiB""")
      val (_, plain)  = seedWith("/body9mib", None, None, "")
      await(sourceService.preview(raised, dummyUser)).toOption.get.rows should have size 10
      await(sourceService.preview(plain, dummyUser)) shouldBe a[Left[_, _]]
    }

    "fail with the busy error while the only permit is held" in {
      val (_, raised) = seedWith("/body9mib", None, None, s""","maxResponseBytes":$tenMiB""")
      holding(await(sourceService.preview(raised, dummyUser)).left.toOption.get.message should (include(Busy) and include("""Source "paged-body9mib":""")))
    }

    "name the source in a limit error of its preview (HEL-1961)" in {
      val (_, raised) = seedWith("/body9mib", None, None, s""","maxResponseBytes":$tenMiB""")
      holding(await(sourceService.preview(raised, dummyUser)).left.toOption.get.message should startWith("""Source "paged-body9mib": Server busy"""))
    }

    "extract its head of rows inside the permit: ACQUIRED, the request, EXTRACT, then RELEASED" in {
      log.clear()
      await(driver.fetchExtract(restConfig(raised = true), ConnectorResolveContext.Internal) { json =>
        log.add("EXTRACT"); Right(json)
      }).isRight shouldBe true
      val events = log.asScala.toVector
      events.map(_.takeWhile(_ != '?')).filter(e => Set("ACQUIRED", "/body9mib", "EXTRACT", "RELEASED")(e)) shouldBe Vector("ACQUIRED", "/body9mib", "EXTRACT", "RELEASED")
    }
  }

  "create and infer through a connectorId" should {
    "infer a 9 MiB body when opted in and refuse it at the default (inferSchema)" in {
      await(sourceService.inferRest(byConnector(raised = true), dummyUser)).isRight shouldBe true
      await(sourceService.inferRest(byConnector(raised = false), dummyUser)) shouldBe a[Left[_, _]]
    }

    "dry-run the schema of an inline root over a 9 MiB body when opted in (inferSchemaForConnector)" in {
      def dry(raised: Boolean) = await(sourceService.dryRunRestSchema(CreateSourceRequest("n", DataSourceKind.RestApi, byConnector(raised), None), dummyUser, () => Right(()))).toOption.get
      dry(raised = true).fetchError shouldBe None
      dry(raised = false).fetchError shouldBe defined
    }

    "test the connection to a 9 MiB body when opted in" in {
      await(sourceService.testRest(byConnector(raised = true), dummyUser)).toOption.get.ok shouldBe true
      await(sourceService.testRest(byConnector(raised = false), dummyUser)).toOption.get.ok shouldBe false
    }
  }

  "a bare-url infer and test" should {
    "admit a 9 MiB body when opted in and refuse it at the default" in {
      await(sourceService.inferRest(byUrl(raised = true), dummyUser)).isRight shouldBe true
      await(sourceService.inferRest(byUrl(raised = false), dummyUser)) shouldBe a[Left[_, _]]
      await(sourceService.testRest(byUrl(raised = true), dummyUser)).toOption.get.ok shouldBe true
      await(sourceService.testRest(byUrl(raised = false), dummyUser)).toOption.get.ok shouldBe false
    }

    "fail with the busy error while the only permit is held" in {
      holding(await(sourceService.inferRest(byUrl(raised = true), dummyUser)).left.toOption.get.message should include(Busy))
    }
  }
}
