package com.helio.domain.connectors

import com.helio.domain.model.DataFieldType
import com.helio.testsupport.InferenceResults._
import com.helio.domain.connectors.{ConnectorDriver, ConnectorMetadata}
import com.helio.domain.engine.SchemaInferenceEngine
import com.helio.domain.model.InferredSchema
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import scala.concurrent.duration.DurationInt
import java.net.InetAddress
import scala.util.Try
import com.helio.services.sources.ContentSourceSupport
import scala.concurrent.{Await, ExecutionContext, Future}

/** Config for [[RowSupplyingConnector]] — a fixture distinct from `ConnectorSpec`'s
 *  `FixtureConnector`, built specifically to prove HEL-473's documented contract
 *  (`ConnectorDriver.scala`'s `'''Schema inference'''` doc block, spec.md Scenario "A test connector
 *  supplying arbitrary rows infers correctly"): a new connector only needs to supply
 *  `Vector[JsValue]` rows; correct schema inference comes for free from
 *  `SchemaInferenceEngine.inferSchemaFromRows`, with no connector-specific inference logic. */
final case class RowSupplyingConfig(rows: Vector[JsValue])

/** A `ConnectorDriver[Config]` implementation whose `inferSchema` does nothing but fetch its configured
 *  rows and hand them to `SchemaInferenceEngine.inferSchemaFromRows` — exactly the pattern
 *  `ConnectorDriver.scala`'s trait doc comment describes for any new connector. */
object RowSupplyingConnector extends ConnectorDriver[RowSupplyingConfig] {

  val metadata: ConnectorMetadata = ConnectorMetadata(
    kind = "row-supplying-fixture",
    displayName = "Row-Supplying Fixture Connector",
    supportsIncremental = false,
    authKind = "none",
    transport = ConnectorTransport.Manual,
    billedPerRead = false
  )

  def testConnection(
      config: RowSupplyingConfig,
      resolveContext: ConnectorResolveContext,
      resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr)
  )(implicit ec: ExecutionContext): Future[Either[String, Unit]] =
    Future.successful(Right(()))

  def fetch(
      config: RowSupplyingConfig,
      maxRows: Int,
      resolveContext: ConnectorResolveContext,
      resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr),
      syncMarker: Option[SyncMarker] = None
  )(implicit ec: ExecutionContext)
      : Future[Either[String, FetchOutcome]] =
    Future.successful(
      Right(FetchOutcome(config.rows.take(maxRows), truncated = config.rows.size > maxRows, availableRowCount = Some(config.rows.size.toLong)))
    )

  def inferSchema(
      config: RowSupplyingConfig,
      resolveContext: ConnectorResolveContext,
      resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr)
  )(implicit ec: ExecutionContext): Future[Either[String, InferredSchema]] =
    fetch(config, maxRows = 100, ConnectorResolveContext.Internal).map(_.map(outcome => SchemaInferenceEngine.inferSchemaFromRows(outcome.rows)))
}

class NewConnectorInferenceSpec extends AnyWordSpec with Matchers {

  private implicit val ec: ExecutionContext = ExecutionContext.global
  private def await[T](f: Future[T]): T = Await.result(f, 5.seconds)

  "A new ConnectorDriver[Config] implementation supplying arbitrary rows" should {

    "produce an InferredSchema with correct field names, types, and nullability via inferSchemaFromRows" in {
      val rows: Vector[JsValue] = Vector(
        JsObject("sku" -> JsString("A1"), "qty" -> JsNumber(5), "note" -> JsNull),
        JsObject("sku" -> JsString("A2"), "qty" -> JsNumber(7), "note" -> JsString("low stock"))
      )
      val config = RowSupplyingConfig(rows)

      val schema = await(RowSupplyingConnector.inferSchema(config, ConnectorResolveContext.Internal)).getOrElse(fail("expected Right"))
      val byName = schema.fields.map(f => f.name -> f).toMap

      byName.keySet shouldBe Set("sku", "qty", "note")
      byName("sku").dataType  shouldBe DataFieldType.StringType
      byName("sku").nullable  shouldBe false
      byName("qty").dataType  shouldBe DataFieldType.IntegerType
      byName("qty").nullable  shouldBe false
      byName("note").dataType shouldBe DataFieldType.StringType
      byName("note").nullable shouldBe true
    }

    "reflect exactly the fields present in the supplied rows — no fabricated extras" in {
      val rows: Vector[JsValue] = Vector(JsObject("only_field" -> JsBoolean(true)))
      val result = await(RowSupplyingConnector.inferSchema(RowSupplyingConfig(rows), ConnectorResolveContext.Internal))
      result.map(_.fields.map(_.name)) shouldBe Right(Seq("only_field"))
    }
  }
}
