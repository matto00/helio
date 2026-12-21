package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.{RestApiConfig, RowShape}
import com.helio.testsupport.AllocationProbe
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** Rows past the row limit are not built: a driver read of a long header_row reply, through the same code a run takes. */
class RestRowShapeRowLimitSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private implicit val typedSystem: ActorSystem[Nothing] = ActorSystem(Behaviors.empty, "rest-row-shape-row-limit-spec")
  private implicit val ec: ExecutionContext              = typedSystem.executionContext

  override def afterAll(): Unit = { typedSystem.terminate(); super.afterAll() }

  private val Columns = 10
  private val config  = RestApiConfig(connectorId = "c", endpoint = "/e", rootSelector = Some("values"), rowShape = Some(RowShape.HeaderRow))

  /** One shared cell list for every row, so the reply itself costs almost nothing and what is measured is the shaping. */
  private def reply(rowCount: Int): JsValue = {
    val header = JsArray((1 to Columns).map(i => JsString(s"c$i")).toVector)
    val cells  = JsArray(Vector.fill(Columns)(JsNumber(1)))
    JsObject("values" -> JsArray(header +: Vector.fill(rowCount)(cells)))
  }

  private def driverOver(body: JsValue) = new RestApiConnectorDriver(fetchOverride = Some(_ => Future.successful(Right(body))))

  private def await[T](f: Future[T]): T = Await.result(f, 60.seconds)

  "a run read with a small maxRows" should {
    "build only the rows it keeps, and still report the reply's row count" in {
      val driver      = driverOver(reply(100000))
      val (read, bytes) = AllocationProbe.onAllThreads(await(driver.fetch(config, 5, ConnectorResolveContext.Internal)))
      val outcome     = read.toOption.get
      outcome.rows.size shouldBe 5
      outcome.truncated shouldBe true
      outcome.availableRowCount shouldBe Some(100000L)
      withClue(s"allocated $bytes bytes: ") { bytes should be < 8L * 1024L * 1024L }
    }

    "read 1000 rows of a 100000-row sheet at the default row cap, truncated, with the true count" in {
      val outcome = await(driverOver(reply(100000)).fetch(config, 1000, ConnectorResolveContext.Internal)).toOption.get
      (outcome.rows.size, outcome.truncated, outcome.availableRowCount) shouldBe ((1000, true, Some(100000L)))
    }

    "keep the order of the sheet's columns in every row" in {
      val outcome = await(driverOver(reply(3)).fetch(config, 10, ConnectorResolveContext.Internal)).toOption.get
      outcome.rows.head.asJsObject.fields.keys.toVector shouldBe (1 to Columns).map(i => s"c$i").toVector
    }
  }

  "schema inference of a header_row source" should {
    "build the rows of its row cap and report the reply's row count as observed" in {
      val schema = await(driverOver(reply(100000)).inferSchema(config, ConnectorResolveContext.Internal)).toOption.get
      schema.fields.size shouldBe Columns
      schema.observedRowCount shouldBe Some(100000L)
    }

    "refuse a stored row cap outside the range as a read-limit error, only for a source with a row shape" in {
      val outOfRange = config.copy(rowCap = Some(30000))
      val refused    = await(driverOver(reply(10)).inferSchema(outOfRange, ConnectorResolveContext.Internal))
      SourceReadLimits.isLimitError(refused.left.toOption.get) shouldBe true
      await(driverOver(reply(10)).inferSchema(outOfRange.copy(rowShape = None, rootSelector = Some("values")), ConnectorResolveContext.Internal)).isRight shouldBe true
    }

    "load 900 columns over 500 rows at a row cap of 25000, in a run read and in inference" in {
      val header = JsArray((1 to 900).map(i => JsString(s"c$i")).toVector)
      val body   = JsObject("values" -> JsArray(header +: Vector.fill(500)(JsArray.empty)))
      val driver = driverOver(body)
      val wide   = config.copy(rowCap = Some(25000))
      await(driver.fetch(wide, 25000, ConnectorResolveContext.Internal)).toOption.get.rows.size shouldBe 500
      await(driver.inferSchema(wide, ConnectorResolveContext.Internal)).toOption.get.observedRowCount shouldBe Some(500L)
    }
  }
}
